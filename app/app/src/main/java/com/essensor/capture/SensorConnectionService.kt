package com.essensor.capture

import com.essensor.capture.sensor.LinkState
import com.essensor.capture.sensor.SensorLink
import com.essensor.capture.sensor.SensorPrefs
import com.essensor.capture.sensor.descriptorForAdvertisedName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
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
class SensorConnectionService : Service(), BleCaptureListener {

    companion object {
        private const val CHANNEL_ID = "sensor_connection"
        private const val NOTIFICATION_ID = 1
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
    }

    private val binder = LocalBinder()
    private val reconnectPolicy = ReconnectPolicy()
    private lateinit var sessionKeeper: SessionKeeper
    private val frameParser = RawFrameParser()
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
    private var coreHandle: Long = 0L
    private lateinit var stageScheduler: StageScheduler
    private var statusText: String = "Idle"
    private var lastReading: CoreReading = CoreReading.EMPTY
    private var lastFrameAtMs: Long = 0L
    private lateinit var readingRecorder: ReadingRecorder
    private lateinit var epochRecorder: EpochRecorder

    private fun checkLiveness() {
        if (silenceWatchdog.isSilent(System.currentTimeMillis())) {
            updateStatus("Sensor silent, disconnected")
            // Outside the monitoring job this tick belongs to, which the stop cancels.
            scope.launch { stopConnection() }
        }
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

    private val _link = MutableStateFlow(SensorLink.NONE)

    /** The sensor and the state of the link, for the UI (Notte, Impostazioni, onboarding). */
    val link: StateFlow<SensorLink> = _link.asStateFlow()
    private var lastLinkSaveMs = 0L

    private fun setLinkState(state: LinkState) {
        _link.value = _link.value.copy(state = state)
    }

    /** Saves the sensor with its last data time, at most every [LINK_SAVE_INTERVAL_MS] unless [force]. */
    private fun saveLink(nowMs: Long, force: Boolean = false) {
        val current = _link.value
        val sensor = current.sensor ?: return
        if (!force && nowMs - lastLinkSaveMs < LINK_SAVE_INTERVAL_MS) return
        lastLinkSaveMs = nowMs
        SensorPrefs.save(this, sensor, current.lastDataMs)
    }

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
                    setLinkState(LinkState.STOPPED)
                    updateStatus("Bluetooth is off")
                }
                BluetoothAdapter.STATE_ON -> {
                    reconnectPolicy.onBluetoothOn()
                    // Monitoring is wanted (no explicit stop) and nothing is
                    // running: scan, whether or not a drop was seen first.
                    if (isMonitoring() && !client.isBusy) {
                        reconnectPolicy.retryConsumed()
                        updateStatus("Bluetooth back on, reconnecting...")
                        client.startScan()
                    } else if (reconnectPolicy.shouldRetryNow()) {
                        reconnectPolicy.retryConsumed()
                        updateStatus("Bluetooth back on, reconnecting...")
                        client.startScan()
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
        SensorPrefs.lastKnown(applicationContext)?.let { _link.value = it }
        store = SleepStore.get(applicationContext)
        coreHandle = EssensorCoreBridge.create()
        // Null when the model's assets cannot be loaded: recording goes on
        // without stages rather than taking the service down.
        val stageEngine = try {
            StageEngine(
                store,
                loadStageModelSpec(assets),
            ) { LiteRtStageClassifier.fromAssets(assets) }
        } catch (e: Exception) {
            Log.e(TAG, "sleep stage model unavailable, stages disabled", e)
            null
        }
        stageScheduler = StageScheduler(stageEngine, store, finalScope, System::currentTimeMillis) { what, e -> Log.e(TAG, what, e) }
        sessionKeeper = SessionKeeper(store, scope, stageScheduler::trackFinal, stageScheduler::recomputeFinal)
        readingRecorder = ReadingRecorder(store, scope, System::currentTimeMillis, ::currentReading, sessionKeeper::onReading)
        epochRecorder = EpochRecorder(store, scope, System::currentTimeMillis, ::currentReading) { endMs ->
            if (coreHandle != 0L) EssensorCoreBridge.computeHrv(coreHandle, endMs) else HrvFeatures.UNAVAILABLE
        }
        // Closed sessions without current stages: recorded before this model,
        // or whose final recompute was lost to a service teardown. Orphans a
        // dead process left open are closed first, so the backfill stages them.
        scope.launch {
            sessionKeeper.recoverOrphans(serviceStartMs)
            stageScheduler.backfill()
        }
        createNotificationChannel()
        registerReceiver(bluetoothStateReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        ensureReadings()
        // A sensor gone quiet without a disconnect: the UI's reading empties.
        scope.launchTicker(READING_FRESHNESS_CHECK_MS, TAG) { _reading.value = currentReading(System.currentTimeMillis()) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification())
        startConnection()
        return START_STICKY
    }

    override fun onDestroy() {
        (application as SleepMasterApp).let { if (it.runningService === this) it.runningService = null }
        scope.cancel()
        // After the final work already launched (a closed session's last recompute).
        stageScheduler.close()
        unregisterReceiver(bluetoothStateReceiver)
        client.disconnect()
        if (coreHandle != 0L) {
            EssensorCoreBridge.destroy(coreHandle)
            coreHandle = 0L
        }
        super.onDestroy()
    }

    /**
     * Starts trying to connect. Safe to call repeatedly: every Home screen
     * that comes up asks again, and a request while already connected or
     * already trying changes nothing (no second scan beside a live link, no
     * silence watchdog re-armed by the UI).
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
        updateStatus("Scanning...")
        client.startScan()
    }

    /**
     * The user's Stop: ends the ongoing session now, keeps monitoring. The
     * button only shows during a session and nothing in the UI starts
     * monitoring again, so Stop means "I'm up", not "stop listening"; the
     * detector starts from IDLE, so the next session needs a fresh start.
     */
    fun endSession() {
        sessionKeeper.endNow(System.currentTimeMillis())
    }

    /**
     * Drops the link and the periodic tasks, closing the ongoing session:
     * called by the silence watchdog. No auto-reconnect follows from here;
     * the Home screen starts monitoring again while it is open and sees
     * [isMonitoring] false.
     */
    fun stopConnection() {
        reconnectPolicy.onExplicitDisconnectRequested()
        client.disconnect()
        updateStatus("Disconnected")
        // Preserve whatever's accumulated in the current (possibly
        // partial) epoch instead of silently dropping it -- onDestroy()
        // (triggered asynchronously by stopSelf() below) only cancels
        // the ticks, it doesn't flush them.
        monitoringJob?.cancel()
        monitoringJob = null
        _monitoring.value = false
        setLinkState(LinkState.STOPPED)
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
     * Before the database moves: stops like the silence watchdog does
     * (session closed, last stages queued, partial epoch written) and stops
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

    fun currentStatus(): String = statusText

    private fun isMonitoring(): Boolean = monitoringJob?.isActive == true

    private fun scheduleRetryCheck() {
        val delayMs = reconnectPolicy.nextRetryDelayMs()
        scope.launch {
            delay(delayMs)
            if (reconnectPolicy.shouldRetryNow()) {
                reconnectPolicy.retryConsumed()
                if (client.isBusy) return@launch
                updateStatus("Reconnecting...")
                client.startScan()
            }
        }
    }

    // --- BleCaptureListener ---

    override fun onStatus(text: String) {
        updateStatus(text)
    }

    override fun onScanStarted() {
        setLinkState(LinkState.SEARCHING)
    }

    override fun onDeviceFound(name: String, address: String) {
        val found = descriptorForAdvertisedName(name, address) ?: return
        val previous = _link.value.sensor
        // Same device: keep the firmware already read.
        val sensor = if (previous?.address == address) found.copy(firmware = previous.firmware) else found
        _link.value = SensorLink(LinkState.FOUND, sensor, _link.value.lastDataMs)
        saveLink(System.currentTimeMillis(), force = true)
    }

    override fun onFirmware(version: String) {
        val sensor = _link.value.sensor ?: return
        _link.value = _link.value.copy(sensor = sensor.copy(firmware = version))
        saveLink(System.currentTimeMillis(), force = true)
    }

    override fun onFrame(timestampMs: Long, data: ByteArray) {
        val frames = frameParser.feed(data)
        for (frame in frames) {
            if (!frame.checksumOk) continue
            EssensorCoreBridge.feed(coreHandle, frame.payload, timestampMs)
        }
        if (frames.isNotEmpty()) {
            lastReading = EssensorCoreBridge.getReading(coreHandle)
            lastFrameAtMs = timestampMs
            silenceWatchdog.onFrameReceived(timestampMs)
            // At most one StateFlow update a second: frames come many times a second.
            val previous = _link.value
            if (previous.state != LinkState.CONNECTED || timestampMs - (previous.lastDataMs ?: 0L) >= 1_000L) {
                _link.value = previous.copy(state = LinkState.CONNECTED, lastDataMs = timestampMs)
                _reading.value = lastReading
                saveLink(timestampMs)
            }
        }
    }

    override fun onDisconnected(status: Int) {
        updateStatus("Disconnected (status=$status)")
        // Without this, lastReading keeps the final pre-disconnect
        // CoreReading (including heartRateReliable=true) frozen for as
        // long as the sensor stays offline: the reading and epoch ticks
        // would silently keep appending that stale reading as if it were
        // live, and the Home UI would keep showing a "reliable" bpm from
        // before the drop.
        lastReading = CoreReading.EMPTY
        _reading.value = CoreReading.EMPTY
        setLinkState(LinkState.STOPPED)
        saveLink(System.currentTimeMillis(), force = true)
        reconnectPolicy.onUnexpectedDisconnect()
        scheduleRetryCheck()
    }

    // --- Notification ---

    private fun updateStatus(text: String) {
        statusText = text
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): android.app.Notification {
        val reading = currentReading(System.currentTimeMillis())
        val hrText = if (reading.heartRateReliable) {
            getString(R.string.notification_hr_suffix, reading.heartRateBpm.toInt())
        } else {
            ""
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(statusText + hrText)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }
}
