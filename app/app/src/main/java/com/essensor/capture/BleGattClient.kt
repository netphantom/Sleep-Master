package com.essensor.capture

import com.essensor.capture.sensor.descriptorForAdvertisedName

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
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.UUID

private val SERVICE_UUID: UUID = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
private val CHAR_DATA_UUID: UUID = UUID.fromString("0000fff6-0000-1000-8000-00805f9b34fb")
private val CHAR_KEEPALIVE_UUID: UUID = UUID.fromString("0000fff3-0000-1000-8000-00805f9b34fb")
private val VERSION_SERVICE_UUID: UUID = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
private val VERSION_CHAR_UUID: UUID = UUID.fromString("00002a28-0000-1000-8000-00805f9b34fb")
private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

private const val KEEP_ALIVE_VALUE: Byte = 0x3C
private const val KEEP_ALIVE_MIN_PERIOD_MS = 10_000L

interface BleCaptureListener {
    fun onStatus(text: String)
    fun onFrame(timestampMs: Long, data: ByteArray)
    fun onDisconnected(status: Int)

    /** A scan really started (Bluetooth on, scanner available). */
    fun onScanStarted() {}

    /** A supported sensor answered the scan; connecting to it next. */
    fun onDeviceFound(name: String, address: String) {}

    /** The firmware version string read from the device. */
    fun onFirmware(version: String) {}
}

/**
 * Reproduces the init sequence of BLEGattWorker.java (see PROTOCOL.md):
 * scan by name prefix -> connect -> discoverServices -> read version
 * (2a28) -> enable notify on fff6 -> keep-alive (0x3C) on fff3, then
 * resent on every data notification with a 10s throttle. GATT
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
    private var lastKeepAliveSentAt = -1L
    private var scanning = false

    private val opQueue = ArrayDeque<() -> Unit>()
    private var opInFlight = false

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.device.name ?: return
            if (descriptorForAdvertisedName(name, result.device.address) != null) {
                stopScan()
                listener.onDeviceFound(name, result.device.address)
                listener.onStatus("Found $name (${result.device.address}), connecting...")
                connect(result.device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            // Not scanning any more: a later request must be able to start again.
            scanning = false
            listener.onStatus("Scan failed, code $errorCode")
        }
    }

    /** Connected, connecting, or scanning: a new connection request would duplicate it. */
    val isBusy: Boolean get() = scanning || gatt != null

    fun startScan() {
        if (scanning) return
        // Null while Bluetooth is off: then nothing scans, and `scanning` must
        // not claim otherwise (isBusy would block every later request).
        val scanner = adapter.bluetoothLeScanner ?: return
        listener.onStatus("Scanning...")
        scanning = true
        scanner.startScan(scanCallback)
        listener.onScanStarted()
    }

    fun stopScan() {
        if (!scanning) return
        scanning = false
        adapter.bluetoothLeScanner?.stopScan(scanCallback)
    }

    /**
     * Bluetooth went off: the scan and the link are gone with it, whether or
     * not the stack delivers their callbacks. Forget both so the next request
     * after Bluetooth comes back starts afresh.
     */
    fun onBluetoothOff() {
        scanning = false
        clearOpQueue()
        gatt?.close()
        gatt = null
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
        if (!force && lastKeepAliveSentAt >= 0 && now - lastKeepAliveSentAt < KEEP_ALIVE_MIN_PERIOD_MS) {
            return
        }
        val g = gatt ?: return
        val char = g.getService(SERVICE_UUID)?.getCharacteristic(CHAR_KEEPALIVE_UUID) ?: return
        lastKeepAliveSentAt = now
        enqueue {
            char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            @Suppress("DEPRECATION")
            char.value = byteArrayOf(KEEP_ALIVE_VALUE)
            @Suppress("DEPRECATION")
            val ok = g.writeCharacteristic(char)
            listener.onStatus("keep-alive written (queued=$ok)")
            if (!ok) opDone()
        }
    }

    /**
     * A link that came up without its data notifications would stay connected
     * and silent until the 15-minute watchdog stopped everything. Tear it
     * down and report it like any drop, so the normal retry path runs. A
     * closed client gets no STATE_DISCONNECTED callback, hence the direct call.
     */
    private fun dropConnection(g: BluetoothGatt, reason: String, status: Int) {
        listener.onStatus("$reason (status=$status), reconnecting")
        clearOpQueue()
        g.disconnect()
        g.close()
        if (gatt === g) gatt = null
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
                val versionChar = g.getService(VERSION_SERVICE_UUID)?.getCharacteristic(VERSION_CHAR_UUID)
                val dataChar = g.getService(SERVICE_UUID)?.getCharacteristic(CHAR_DATA_UUID)
                if (dataChar == null) {
                    dropConnection(g, "Data characteristic (fff6) not found", status)
                    return@post
                }
                if (versionChar != null) {
                    enqueue { if (!g.readCharacteristic(versionChar)) opDone() }
                }
                enqueue {
                    g.setCharacteristicNotification(dataChar, true)
                    val descriptor = dataChar.getDescriptor(CCCD_UUID)
                    if (descriptor == null) {
                        dropConnection(g, "Notification descriptor of fff6 not found", BluetoothGatt.GATT_FAILURE)
                        return@enqueue
                    }
                    @Suppress("DEPRECATION")
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    if (!g.writeDescriptor(descriptor)) {
                        dropConnection(g, "Could not enable notifications on fff6", BluetoothGatt.GATT_FAILURE)
                    }
                }
            }
        }

        override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            mainHandler.post {
                if (characteristic.uuid == VERSION_CHAR_UUID) {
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
                    dropConnection(g, "Enabling notifications on fff6 failed", status)
                    return@post
                }
                if (descriptor.uuid == CCCD_UUID) {
                    listener.onStatus("Notifications enabled, sending initial keep-alive")
                    sendKeepAlive(force = true)
                }
                opDone()
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            mainHandler.post { opDone() }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val data = characteristic.value ?: return
            val ts = System.currentTimeMillis()
            mainHandler.post {
                listener.onFrame(ts, data)
                sendKeepAlive()
            }
        }
    }
}
