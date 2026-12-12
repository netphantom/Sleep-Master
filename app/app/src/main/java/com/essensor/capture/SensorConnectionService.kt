package com.essensor.capture

import com.essensor.capture.settings.RawSignalPrefs
import com.essensor.capture.sensor.LinkState
import com.essensor.capture.sensor.LinkTracker
import com.essensor.capture.sensor.SensorLink
import com.essensor.capture.sensor.SensorPrefs
import com.essensor.capture.sensor.driver.CORE_SIGNAL_FORMATS
import com.essensor.capture.sensor.driver.FrameDecoder
import com.essensor.capture.sensor.driver.Recognised
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Binder
import android.os.IBinder
import android.util.Log
import com.essensor.capture.staging.LiteRtStageClassifier
import com.essensor.capture.staging.StageEngine
import com.essensor.capture.staging.loadStageModelSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import com.essensor.capture.recording.EpochRecorder
import com.essensor.capture.recording.ReadingRecorder
import com.essensor.capture.recording.SessionKeeper
import com.essensor.capture.recording.StageScheduler
import com.essensor.capture.recording.launchTicker
import com.essensor.capture.recording.loggingHandler
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service owning the BLE connection and the DSP core for as
 * long as the user hasn't explicitly disconnected -- survives
 * MainActivity being destroyed or the app being swiped away from
 * Recents (standard Android behavior for a foreground service with an
 * active notification).
 */
class SensorConnectionService : Service(), BleCaptureListener, com.essensor.capture.staging.Restager {

    companion object {
        private const val PERSIST_INTERVAL_MS = 60_000L
        private const val EPOCH_POLL_INTERVAL_MS = 5_000L
        private const val EPOCH_FLUSH_INTERVAL_MS = 30_000L
        private const val SILENCE_TIMEOUT_MS = 15 * 60_000L
        private const val LIVENESS_CHECK_INTERVAL_MS = 60_000L
        private const val STAGE_RECOMPUTE_INTERVAL_MS = 20 * 60_000L
        private const val LINK_SAVE_INTERVAL_MS = 10_000L
        // The core recomputes every 5 s while frames flow; a reading older
        // than this is from a sensor that went quiet without a disconnect.
        private const val READING_STALE_MS = 15_000L
        private const val READING_FRESHNESS_CHECK_MS = 5_000L
        private const val TAG = "SensorConnectionService"

        /** Action: forget the saved sensor and pair the first one found (see [pairNewSensor]). */
        const val ACTION_PAIR_NEW = "com.essensor.capture.PAIR_NEW"
    }

    /** Restages the stale closed sessions (e.g. the pets note changed); the connection is left as it is. */
    override fun restage() {
        scope.launch { stageScheduler.backfill() }
    }

    private val binder = LocalBinder()
    private val reconnectPolicy = ReconnectPolicy()
    private lateinit var sessionKeeper: SessionKeeper
    // One decoder per driver, kept across reconnections like the parser
    // before drivers existed; replaced only if a different driver connects.
    private var decoder: FrameDecoder? = null
    private var decoderDriverId: String? = null
    // Every field below is touched on the main thread only: BLE callbacks,
    // the broadcast receiver and this scope all run there. Room's suspend
    // calls do their I/O on their own threads.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + loggingHandler(TAG))
    // Never cancelled (SleepMasterApp): the final work outlives onDestroy().
    private val finalScope: CoroutineScope get() = (application as SleepMasterApp).finalScope
    // The ticks that run only while a connection is wanted; null or
    // cancelled when monitoring is off.
    private var monitoringJob: Job? = null
    // The 60 s readings, for the whole life of the service.
    private var readingsJob: Job? = null
    private val silenceWatchdog = SilenceWatchdog(SILENCE_TIMEOUT_MS)

    private lateinit var client: BleGattClient
    private lateinit var store: SleepStore
    private lateinit var rawDir: java.io.File
    private lateinit var rawRecorder: com.essensor.capture.recording.RawRecorder
    private var rawListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    private lateinit var core: CoreWorker
    private val coreThread = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "essensor-core") }
    private lateinit var stageScheduler: StageScheduler
    private val notification by lazy { ConnectionNotification(this) { currentReading(System.currentTimeMillis()) } }
    private val linkTracker by lazy { LinkTracker(this, LINK_SAVE_INTERVAL_MS) }
    private var lastReading: CoreReading = CoreReading.EMPTY
    private var lastFrameAtMs: Long = 0L
    private lateinit var readingRecorder: ReadingRecorder
    private lateinit var epochRecorder: EpochRecorder

    private fun checkLiveness() {
        val nowMs = System.currentTimeMillis()
        // Bluetooth off: silence is expected, and the receiver scans when it
        // comes back on. Stopping here would leave nothing to restart monitoring.
        if (!isBluetoothOn()) {
            silenceWatchdog.reset(nowMs)
            return
        }
        if (silenceWatchdog.isSilent(nowMs)) searchAgainAfterSilence(nowMs)
    }

    /**
     * The sensor sent nothing for [SILENCE_TIMEOUT_MS]: drops whatever link or
     * scan there is and searches again for the saved sensor, keeping
     * monitoring on. Stopping here lost a whole night (9-10 Dec 2026): the
     * sensor came back hours later and nothing was listening. Restarting the
     * scan every timeout also keeps a long one from being downgraded.
     */
    private fun searchAgainAfterSilence(nowMs: Long) {
        silenceWatchdog.reset(nowMs)
        client.disconnect()
        core.discardPending()
        lastReading = CoreReading.EMPTY
        _reading.value = CoreReading.EMPTY
        linkTracker.dropped(nowMs)
        notification.update("Sensor silent, searching again...")
        client.startScan(reconnect = true)
    }

    // Everything that runs only while a connection is wanted. Started in
    // startConnection(), not onCreate(): the service stays alive across
    // stopConnection() while the UI is bound, and a second start must bring
    // epoch recording and stage recomputes back. Polls the core's latest
    // reading every ~5s (the core's own recompute cadence) into the epoch
    // buffer, aggregated every 30s; separate from the 60s sleep_readings.
    private fun startMonitoring(): Boolean {
        if (monitoringJob?.isActive == true) return false
        monitoringJob = scope.launch {
            launchTicker(EPOCH_POLL_INTERVAL_MS, TAG) { epochRecorder.sample() }
            launchTicker(EPOCH_FLUSH_INTERVAL_MS, TAG) { epochRecorder.flush() }
            launchTicker(LIVENESS_CHECK_INTERVAL_MS, TAG) { checkLiveness() }
            launchTicker(STAGE_RECOMPUTE_INTERVAL_MS, TAG) { stageScheduler.recomputeOngoing() }
        }
        _monitoring.value = true
        return true
    }

    private val _monitoring = MutableStateFlow(false)

    /** Whether monitoring is on: false before the first start and after stopConnection(). */
    val monitoring: StateFlow<Boolean> = _monitoring.asStateFlow()

    private val _reading = MutableStateFlow(CoreReading.EMPTY)

    /**
     * Heart rate, breathing and movement for the UI: from the frames, at most
     * once a second; empty once older than [READING_STALE_MS] or on a drop.
     */
    val reading: StateFlow<CoreReading> = _reading.asStateFlow()

    /** The sensor and the state of the link, for the UI (Notte, Impostazioni, onboarding). */
    val link: StateFlow<SensorLink> get() = linkTracker.link

    inner class LocalBinder : Binder() {
        fun getService(): SensorConnectionService = this@SensorConnectionService
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> {
                    reconnectPolicy.onBluetoothOff()
                    client.onBluetoothOff()
                    linkTracker.setState(LinkState.STOPPED)
                    notification.update("Bluetooth is off")
                }
                BluetoothAdapter.STATE_ON -> {
                    reconnectPolicy.onBluetoothOn()
                    // Monitoring is wanted (no explicit stop) and nothing is
                    // running: scan, whether or not a drop was seen first.
                    if (isMonitoring() && !client.isBusy) {
                        reconnectPolicy.retryConsumed()
                        notification.update("Bluetooth back on, reconnecting...")
                        client.startScan(reconnect = true)
                    } else if (reconnectPolicy.shouldRetryNow()) {
                        reconnectPolicy.retryConsumed()
                        notification.update("Bluetooth back on, reconnecting...")
                        client.startScan(reconnect = true)
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val serviceStartMs = System.currentTimeMillis()
        (application as SleepMasterApp).runningService = this
        client = BleGattClient(applicationContext, this)
        SensorPrefs.lastKnown(applicationContext)?.sensor?.let { known ->
            known.address?.let { client.rememberSensor(it, known.displayName) }
        }
        store = SleepStore.get(applicationContext)
        // The raw signal, for offline analysis: only with the switch in
        // Settings on (off by default, it takes about 3 MB an hour).
        rawDir = RawSignalPrefs.dir(this)
        rawRecorder = com.essensor.capture.recording.RawRecorder(rawDir)
        rawRecorder.setEnabled(RawSignalPrefs.isEnabled(this))
        rawListener = RawSignalPrefs.listen(this) { on ->
            try {
                rawRecorder.setEnabled(on)
            } catch (e: java.io.IOException) {
                Log.e(TAG, "raw recording close failed", e)
            }
        }
        core = CoreWorker(NativeCore.Jni, coreThread, { scope.launch { it.run() } }, ::onCoreReading)
        // Null when the model's assets cannot be loaded: recording goes on
        // without stages rather than taking the service down.
        val stageEngine = try {
            StageEngine(
                store,
                loadStageModelSpec(assets),
                petsOnNight = { startMs ->
                    val night = nightOf(startMs, java.time.ZoneId.systemDefault()).toEpochDay()
                    store.use { preSleepNoteDao().getByDay(night) }?.pets == true
                },
            ) { LiteRtStageClassifier.ensembleFromAssets(assets) }
        } catch (e: Exception) {
            Log.e(TAG, "sleep stage model unavailable, stages disabled", e)
            null
        }
        stageScheduler = StageScheduler(stageEngine, store, finalScope, System::currentTimeMillis) { what, e -> Log.e(TAG, what, e) }
        sessionKeeper = SessionKeeper(
            store, scope, stageScheduler::trackFinal,
            stopMemory = com.essensor.capture.recording.PrefsStopMemory(this),
            onClosed = stageScheduler::recomputeFinal,
        )
        readingRecorder = ReadingRecorder(store, scope, System::currentTimeMillis, ::currentReading, sessionKeeper::onReading)
        epochRecorder = EpochRecorder(store, scope, System::currentTimeMillis, ::currentReading) { endMs ->
            core.computeHrv(endMs)
        }
        // Closed sessions without current stages: recorded before this model,
        // or whose final recompute was lost to a service teardown. Orphans a
        // dead process left open are closed first, so the backfill stages them.
        scope.launch {
            sessionKeeper.recoverOrphans(serviceStartMs)
            stageScheduler.backfill()
        }
        scope.launch { pruneRaw() }
        scope.launchTicker(com.essensor.capture.recording.RawRetention.HOUR_MS, TAG) { pruneRaw() }
        notification.createChannel()
        registerReceiver(bluetoothStateReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        ensureReadings()
        // A sensor gone quiet without a disconnect: the UI's reading empties.
        scope.launchTicker(READING_FRESHNESS_CHECK_MS, TAG) { _reading.value = currentReading(System.currentTimeMillis()) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(ConnectionNotification.ID, notification.build())
        if (intent?.action == ACTION_PAIR_NEW) {
            pairNewSensor()
        } else {
            startConnection()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        (application as SleepMasterApp).let { if (it.runningService === this) it.runningService = null }
        scope.cancel()
        // After the final work already launched (a closed session's last recompute).
        stageScheduler.close()
        unregisterReceiver(bluetoothStateReceiver)
        client.disconnect()
        core.close()
        coreThread.shutdown()
        rawListener?.let { RawSignalPrefs.unlisten(this, it) }
        closeRaw()
        super.onDestroy()
    }

    /**
     * Starts trying to connect. Safe to call repeatedly: every Home screen
     * that comes up asks again, and a request while already connected or
     * already trying changes nothing (no second scan beside a live link, no
     * silence watchdog re-armed by the UI). With a saved sensor the scan
     * looks only for it, which Android keeps delivering with the screen off:
     * an unfiltered scan started from Notte at bedtime stayed paused once the
     * screen went off and lost a night. Only Search and pair, which forgets
     * the saved sensor first, scans wide.
     */
    fun startConnection() {
        // Back after a failed storage move, which stopped them.
        ensureReadings()
        if (startMonitoring()) {
            silenceWatchdog.reset(System.currentTimeMillis())
            epochRecorder.open()
        }
        reconnectPolicy.onExplicitConnectRequested()
        if (client.isBusy) return
        notification.update("Scanning...")
        client.startScan(reconnect = true)
    }

    /**
     * The user asked for a new sensor: drops the link, forgets the saved
     * sensor and searches wide; the first sensor a driver recognises is
     * connected and saved. The old one stays forgotten even if the search
     * then finds nothing, since the person asked to replace it.
     */
    fun pairNewSensor() {
        client.disconnect()
        client.forgetSensor()
        linkTracker.forget()
        // The old sensor's silence must not count against the new search:
        // with monitoring already on, startConnection leaves the watchdog alone.
        silenceWatchdog.reset(System.currentTimeMillis())
        startConnection()
    }

    /**
     * The user's Stop: ends the ongoing session now, keeps monitoring. The
     * button only shows during a session and nothing in the UI starts
     * monitoring again, so Stop means "I'm up", not "stop listening"; the
     * detector starts from IDLE, so the next session needs a fresh start.
     */
    fun endSession() {
        sessionKeeper.endNow(System.currentTimeMillis(), userStop = true)
    }

    /**
     * Drops the link and the periodic tasks, closing the ongoing session:
     * only before a storage move. No auto-reconnect follows from here; the
     * Home screen starts monitoring again while it is open and sees
     * [isMonitoring] false.
     */
    fun stopConnection() {
        reconnectPolicy.onExplicitDisconnectRequested()
        client.disconnect()
        notification.update("Disconnected")
        // Preserve whatever's accumulated in the current (possibly
        // partial) epoch instead of silently dropping it -- onDestroy()
        // (triggered asynchronously by stopSelf() below) only cancels
        // the ticks, it doesn't flush them.
        monitoringJob?.cancel()
        monitoringJob = null
        _monitoring.value = false
        linkTracker.setState(LinkState.STOPPED)
        // In the final scope: onDestroy's cancel cannot drop it, and it is
        // written before the session close and the last recompute below.
        epochRecorder.flush(finalScope)
        // Closes the ongoing session too: the detector's own debounce only
        // closes on implausible readings, which stop arriving here. The close
        // and the last stage recompute are final work, so the service's
        // teardown cannot cut them; the detector starts again from idle.
        sessionKeeper.endNow(System.currentTimeMillis())
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * Before the database moves: stops monitoring (session closed, last
     * stages queued, partial epoch written) and stops
     * the readings too, so nothing writes until the process restarts.
     */
    fun shutdownForStorageMove() {
        readingsJob?.cancel()
        readingsJob = null
        stopConnection()
    }

    private fun ensureReadings() {
        if (readingsJob?.isActive == true) return
        readingsJob = scope.launchTicker(PERSIST_INTERVAL_MS, TAG) { readingRecorder.record() }
    }

    private fun currentReading(nowMs: Long): CoreReading =
        ReadingFreshness.freshOrEmpty(lastReading, lastFrameAtMs, nowMs, READING_STALE_MS)

    fun currentStatus(): String = notification.status

    private fun isMonitoring(): Boolean = monitoringJob?.isActive == true

    private fun scheduleRetryCheck() {
        val delayMs = reconnectPolicy.nextRetryDelayMs()
        scope.launch {
            delay(delayMs)
            if (reconnectPolicy.shouldRetryNow()) {
                reconnectPolicy.retryConsumed()
                if (client.isBusy) return@launch
                notification.update("Reconnecting...")
                client.startScan(reconnect = true)
            }
        }
    }

    // --- BleCaptureListener ---

    override fun onStatus(text: String) {
        notification.update(text)
    }

    override fun onScanStarted() {
        linkTracker.setState(LinkState.SEARCHING)
    }

    override fun onDeviceFound(found: Recognised) {
        if (found.driver.signalFormat !in CORE_SIGNAL_FORMATS) {
            // Its frames would be fed to the core as if they were ES-Sensor ones.
            decoder = null
            decoderDriverId = null
            notification.update("Unsupported signal format ${found.driver.signalFormat} (${found.descriptor.model})")
        } else if (found.driver.id != decoderDriverId) {
            decoder = found.driver.newDecoder()
            decoderDriverId = found.driver.id
        }
        linkTracker.found(found.descriptor, System.currentTimeMillis())
        // A search that took long (the sensor just plugged in, or the screen
        // off) must not be judged silent while the new link is coming up.
        silenceWatchdog.reset(System.currentTimeMillis())
    }

    override fun onFirmware(version: String) {
        linkTracker.firmware(version, System.currentTimeMillis())
    }

    private fun closeRaw() {
        try {
            rawRecorder.close()
        } catch (e: java.io.IOException) {
            Log.e(TAG, "raw recording close failed", e)
        }
    }

    override fun onFrame(timestampMs: Long, data: ByteArray) {
        try {
            rawRecorder.write(timestampMs, data)
        } catch (e: java.io.IOException) {
            Log.e(TAG, "raw recording failed", e)
        }
        val frames = decoder?.feed(data) ?: return
        // On the core's thread; the reading comes back in onCoreReading.
        val good = frames.filter { it.checksumOk }.map { it.payload }
        core.feed(good, timestampMs)
        // Only good frames count as the sensor being alive: one that sends
        // nothing but corrupt frames is dropped and reconnected like a silent one.
        if (good.isNotEmpty()) silenceWatchdog.onFrameReceived(timestampMs)
    }

    /** Deletes the raw-signal hours that belong to no recent night. */
    private suspend fun pruneRaw() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val sessions = store.use { sleepSessionDao().getAll() }.map { it.startMs to it.endMs }
        val hours = com.essensor.capture.recording.RawRecorder.hoursIn(rawDir)
        com.essensor.capture.recording.RawRecorder.delete(
            rawDir,
            com.essensor.capture.recording.RawRetention.toDelete(hours, sessions, System.currentTimeMillis()),
        )
    }

    private fun onCoreReading(reading: CoreReading, frameTimestampMs: Long) {
        lastReading = reading
        lastFrameAtMs = frameTimestampMs
        // At most one StateFlow update a second: frames come many times a second.
        if (linkTracker.data(frameTimestampMs)) _reading.value = lastReading
    }

    override fun onDisconnected(status: Int) {
        notification.update("Disconnected (status=$status)")
        // Without this, lastReading keeps the final pre-disconnect
        // CoreReading (including heartRateReliable=true) frozen for as
        // long as the sensor stays offline: the reading and epoch ticks
        // would silently keep appending that stale reading as if it were
        // live, and the Home UI would keep showing a "reliable" bpm from
        // before the drop.
        core.discardPending()
        lastReading = CoreReading.EMPTY
        _reading.value = CoreReading.EMPTY
        linkTracker.dropped(System.currentTimeMillis())
        reconnectPolicy.onUnexpectedDisconnect()
        scheduleRetryCheck()
    }
}
