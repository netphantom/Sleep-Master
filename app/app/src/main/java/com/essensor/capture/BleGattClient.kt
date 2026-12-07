package com.essensor.capture

import com.essensor.capture.sensor.driver.Advertisement
import com.essensor.capture.sensor.driver.GattChar
import com.essensor.capture.sensor.driver.GattProfile
import com.essensor.capture.sensor.driver.GattWrite
import com.essensor.capture.sensor.driver.Recognised
import com.essensor.capture.sensor.driver.SensorDrivers

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import java.util.UUID

/** Client Characteristic Configuration descriptor: standard BLE, the same for every sensor. */
private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

interface BleCaptureListener {
    fun onStatus(text: String)
    fun onFrame(timestampMs: Long, data: ByteArray)
    fun onDisconnected(status: Int)

    /** A scan really started (Bluetooth on, scanner available). */
    fun onScanStarted() {}

    /** A supported sensor answered the scan; connecting to it next. */
    fun onDeviceFound(found: Recognised) {}

    /** The firmware version string read from the device. */
    fun onFirmware(version: String) {}
}

/**
 * Connects to the first device a registered driver recognises and runs
 * its GATT profile: scan -> connect -> discoverServices -> read the
 * firmware version (if the profile has one) -> enable notifications on
 * the data characteristic -> start commands (if any) -> keep-alive (if
 * any), resent on data with the driver's throttle. Nothing here is
 * specific to a sensor. GATT
 * operations are explicitly queued: Android does not guarantee correct
 * results if more than one is started at a time without waiting for the
 * previous one's callback.
 */
@SuppressLint("MissingPermission")
class BleGattClient(private val context: Context, private val listener: BleCaptureListener) {

    private val adapter: BluetoothAdapter =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val mainHandler = Handler(Looper.getMainLooper())

    private var gatt: BluetoothGatt? = null

    /** The GATT profile of the device being connected; set when a scan finds it. */
    private var profile: GattProfile? = null

    /** Address and name of the last sensor found, kept for reconnect scans. */
    private var lastFound: Pair<String, String?>? = null
    private var lastKeepAliveSentAt = -1L
    private var scanning = false

    /** The running scan looks only for [lastFound]. */
    private var scanningForKnown = false

    private val opQueue = ArrayDeque<() -> Unit>()
    private var opInFlight = false

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val found = SensorDrivers.recognise(advertisement(result))
            if (found != null) {
                stopScan()
                profile = found.driver.gatt
                lastFound = result.device.address to found.descriptor.displayName
                listener.onDeviceFound(found)
                listener.onStatus("Found ${found.descriptor.displayName} (${result.device.address}), connecting...")
                connect(result.device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            // Not scanning any more: a later request must be able to start again.
            scanning = false
            listener.onStatus("Scan failed, code $errorCode")
        }
    }

    /** Seeds the sensor reconnect scans look for, e.g. the saved one after a reboot; a sensor found later replaces it. */
    fun rememberSensor(address: String, name: String?) {
        if (lastFound == null) lastFound = address to name
    }

    /** Forgets the sensor reconnect scans look for, so the next scan may find any sensor. */
    fun forgetSensor() {
        lastFound = null
    }

    /** Connected, connecting, or scanning: a new connection request would duplicate it. */
    val isBusy: Boolean get() = scanning || gatt != null

    /**
     * Scans for a sensor. A [reconnect] scan looks only for the sensor found
     * last, by address or by exact name: Android pauses unfiltered scans
     * while the screen is off (8.1+), which would leave a night-time
     * reconnect waiting for the user to wake the phone. A first scan stays
     * as filtered as the drivers allow, so a new sensor can still be found.
     */
    fun startScan(reconnect: Boolean = false) {
        if (scanning) return
        // Null while Bluetooth is off: then nothing scans, and `scanning` must
        // not claim otherwise (isBusy would block every later request).
        val scanner = adapter.bluetoothLeScanner ?: return
        listener.onStatus("Scanning...")
        scanning = true
        val filters = scanFilters(reconnect)
        scanningForKnown = reconnect && lastFound != null
        if (filters == null) {
            scanner.startScan(scanCallback)
        } else {
            scanner.startScan(filters, ScanSettings.Builder().build(), scanCallback)
        }
        listener.onScanStarted()
    }

    /** Filters for the next scan, or null for an unfiltered one. Filters in the list are alternatives. */
    private fun scanFilters(reconnect: Boolean): List<ScanFilter>? {
        val known = lastFound
        if (reconnect && known != null) {
            val (address, name) = known
            return listOfNotNull(
                ScanFilter.Builder().setDeviceAddress(address).build(),
                name?.let { ScanFilter.Builder().setDeviceName(it).build() },
            )
        }
        return SensorDrivers.scanMatches()?.map { m ->
            ScanFilter.Builder().apply {
                m.serviceUuid?.let { setServiceUuid(ParcelUuid(it)) }
                m.manufacturerId?.let { setManufacturerData(it, ByteArray(0)) }
            }.build()
        }
    }

    fun stopScan() {
        if (!scanning) return
        scanning = false
        scanningForKnown = false
        adapter.bluetoothLeScanner?.stopScan(scanCallback)
    }

    /**
     * Widens a scan that looks only for the saved sensor into the drivers'
     * scan, e.g. when a screen asks for a connection: the saved sensor may
     * have been replaced. Nothing changes while connected or not scanning.
     */
    fun widenScan() {
        if (!scanning || !scanningForKnown || gatt != null) return
        stopScan()
        startScan(reconnect = false)
    }

    /**
     * Bluetooth went off: the scan and the link are gone with it, whether or
     * not the stack delivers their callbacks. Forget both so the next request
     * after Bluetooth comes back starts afresh.
     */
    fun onBluetoothOff() {
        scanning = false
        scanningForKnown = false
        clearOpQueue()
        gatt?.close()
        gatt = null
        profile = null
        lastKeepAliveSentAt = -1L
    }

    private fun connect(device: BluetoothDevice) {
        gatt = device.connectGatt(context, false, gattCallback)
    }

    fun disconnect() {
        stopScan()
        clearOpQueue()
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        profile = null
        lastKeepAliveSentAt = -1L
    }

    private fun clearOpQueue() {
        watchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        watchdogRunnable = null
        opGeneration++
        opQueue.clear()
        opInFlight = false
    }

    private var opGeneration = 0
    private var watchdogRunnable: Runnable? = null

    private fun enqueue(op: () -> Unit) {
        opQueue.addLast(op)
        runNextIfIdle()
    }

    private fun runNextIfIdle() {
        if (opInFlight) return
        val next = opQueue.removeFirstOrNull() ?: return
        opInFlight = true
        opGeneration++
        val myGeneration = opGeneration
        // Some Bluetooth stacks (e.g. MIUI) don't always call back
        // onCharacteristicWrite for WRITE_TYPE_NO_RESPONSE writes:
        // without this watchdog the queue would stay stuck forever and
        // no further keep-alive would ever actually reach the sensor.
        val watchdog = Runnable {
            if (opInFlight && opGeneration == myGeneration) {
                listener.onStatus("watchdog: no GATT response within 3s, unblocking the queue")
                opInFlight = false
                runNextIfIdle()
            }
        }
        watchdogRunnable = watchdog
        mainHandler.postDelayed(watchdog, 3000)
        next()
    }

    private fun opDone() {
        watchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        watchdogRunnable = null
        opInFlight = false
        runNextIfIdle()
    }

    private fun sendKeepAlive(force: Boolean = false) {
        val now = System.currentTimeMillis()
        val keepAlive = profile?.keepAlive ?: return
        if (!force && lastKeepAliveSentAt >= 0 && now - lastKeepAliveSentAt < keepAlive.minPeriodMs) {
            return
        }
        val g = gatt ?: return
        if (enqueueWrite(g, keepAlive.write, "keep-alive")) lastKeepAliveSentAt = now
    }

    /** Queues [write]; false (nothing queued) if the device lacks the characteristic. */
    private fun enqueueWrite(g: BluetoothGatt, write: GattWrite, label: String): Boolean {
        val char = g.getService(write.char.service)?.getCharacteristic(write.char.characteristic) ?: return false
        enqueue {
            char.writeType = if (write.withResponse) {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            }
            @Suppress("DEPRECATION")
            char.value = write.value
            @Suppress("DEPRECATION")
            val ok = g.writeCharacteristic(char)
            listener.onStatus("$label written (queued=$ok)")
            if (!ok) opDone()
        }
        return true
    }

    /**
     * A link that came up without its data notifications would stay connected
     * and silent until the 15-minute watchdog stopped everything. Tear it
     * down and report it like any drop, so the normal retry path runs. A
     * closed client gets no STATE_DISCONNECTED callback, hence the direct call.
     */
    private fun dropConnection(g: BluetoothGatt, reason: String, status: Int) {
        if (gatt !== g) {
            // A late callback of a link already dropped (e.g. a sensor just
            // forgotten): close it, but leave the current link, its queue and
            // the reconnect logic alone.
            g.close()
            return
        }
        listener.onStatus("$reason (status=$status), reconnecting")
        clearOpQueue()
        g.disconnect()
        g.close()
        gatt = null
        lastKeepAliveSentAt = -1L
        listener.onDisconnected(status)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            mainHandler.post {
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        listener.onStatus("Connected, discovering services...")
                        g.discoverServices()
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        // Each connectGatt() registers a client; Android allows
                        // ~32 per process, then connections fail with status 133.
                        // Close before onDisconnected(), whose retry may already
                        // put a new client in `gatt`.
                        g.close()
                        // A late callback from a client already dropped or
                        // replaced: reporting it would start a retry scan
                        // beside the live link.
                        if (gatt !== g) return@post
                        gatt = null
                        listener.onDisconnected(status)
                        listener.onStatus("Disconnected (status=$status)")
                        clearOpQueue()
                    }
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            mainHandler.post {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    dropConnection(g, "Service discovery failed", status)
                    return@post
                }
                val p = profile
                if (p == null) {
                    dropConnection(g, "No sensor profile", BluetoothGatt.GATT_FAILURE)
                    return@post
                }
                val versionChar = p.firmware?.let { g.getService(it.service)?.getCharacteristic(it.characteristic) }
                val dataChar = g.getService(p.data.service)?.getCharacteristic(p.data.characteristic)
                if (dataChar == null) {
                    dropConnection(g, "Data characteristic (${p.data.characteristic}) not found", status)
                    return@post
                }
                if (versionChar != null) {
                    enqueue { if (!g.readCharacteristic(versionChar)) opDone() }
                }
                enqueue {
                    g.setCharacteristicNotification(dataChar, true)
                    val descriptor = dataChar.getDescriptor(CCCD_UUID)
                    if (descriptor == null) {
                        dropConnection(g, "Notification descriptor of the data characteristic not found", BluetoothGatt.GATT_FAILURE)
                        return@enqueue
                    }
                    @Suppress("DEPRECATION")
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    if (!g.writeDescriptor(descriptor)) {
                        dropConnection(g, "Could not enable notifications on the data characteristic", BluetoothGatt.GATT_FAILURE)
                    }
                }
            }
        }

        override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            mainHandler.post {
                if (characteristic.uuid == profile?.firmware?.characteristic) {
                    @Suppress("DEPRECATION")
                    val value = characteristic.value ?: ByteArray(0)
                    listener.onStatus("Firmware version: ${String(value)}")
                    listener.onFirmware(String(value).trim())
                }
                opDone()
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            mainHandler.post {
                if (descriptor.uuid == CCCD_UUID && status != BluetoothGatt.GATT_SUCCESS) {
                    dropConnection(g, "Enabling notifications on the data characteristic failed", status)
                    return@post
                }
                if (descriptor.uuid == CCCD_UUID) {
                    listener.onStatus("Notifications enabled, sending initial keep-alive")
                    val commands = profile?.startCommands.orEmpty()
                    val missing = commands.indexOfFirst { g.getService(it.char.service)?.getCharacteristic(it.char.characteristic) == null }
                    if (missing >= 0) {
                        dropConnection(g, "Start command ${missing + 1}: characteristic not found", BluetoothGatt.GATT_FAILURE)
                        return@post
                    }
                    commands.forEachIndexed { i, command -> enqueueWrite(g, command, "start command ${i + 1}") }
                    sendKeepAlive(force = true)
                }
                opDone()
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            // Only writes with a response report a real outcome; the
            // keep-alive without one is not judged by its callback.
            @Suppress("DEPRECATION")
            val acknowledged = characteristic.writeType == BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            mainHandler.post {
                if (acknowledged && status != BluetoothGatt.GATT_SUCCESS) {
                    dropConnection(g, "Write to ${characteristic.uuid} failed", status)
                    return@post
                }
                opDone()
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val data = characteristic.value ?: return
            val ts = System.currentTimeMillis()
            val from = GattChar(characteristic.service.uuid, characteristic.uuid)
            mainHandler.post {
                // Only the data characteristic feeds the decoder: another
                // notifying characteristic would corrupt the frame stream.
                if (from != profile?.data) return@post
                listener.onFrame(ts, data)
                sendKeepAlive()
            }
        }
    }
}

/** What the scan saw: name (from the device or the scan record), services, manufacturer data. */
@SuppressLint("MissingPermission")
private fun advertisement(result: ScanResult): Advertisement {
    val record = result.scanRecord
    val manufacturer = buildMap {
        val data = record?.manufacturerSpecificData ?: return@buildMap
        for (i in 0 until data.size()) put(data.keyAt(i), data.valueAt(i))
    }
    return Advertisement(
        name = result.device.name ?: record?.deviceName,
        address = result.device.address,
        serviceUuids = record?.serviceUuids?.map { it.uuid }.orEmpty(),
        manufacturerData = manufacturer,
    )
}
