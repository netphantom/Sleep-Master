package com.essensor.capture.sensor.driver

import com.essensor.capture.sensor.SensorDescriptor
import java.util.UUID

/**
 * One kind of sensor: how to recognise it in a scan, which GATT
 * characteristics to use and how to turn its notifications into frames.
 * Everything specific to a device lives in its driver; the BLE client and
 * the service only talk to this interface. Register a new driver in
 * [SensorDrivers].
 */
interface SensorDriver {
    /** Stable identifier, never shown to the user. */
    val id: String

    /** The descriptor of a scanned device, or null if this driver does not handle it. */
    fun recognise(advertisedName: String, address: String): SensorDescriptor?

    val gatt: GattProfile

    /** A new decoder: it keeps the bytes of a frame split across notifications. */
    fun newDecoder(): FrameDecoder

    /** What the frames' payload is; the core has to support it. */
    val signalFormat: SignalFormat
}

data class GattChar(val service: UUID, val characteristic: UUID)

/** A value written to [char] when the link comes up, then again at most every [minPeriodMs] while data flows. */
class KeepAlive(val char: GattChar, value: ByteArray, val minPeriodMs: Long) {
    private val bytes = value.copyOf()
    val value: ByteArray get() = bytes.copyOf()
}

/** The characteristics of a sensor: data notifications, optional firmware version, optional keep-alive. */
data class GattProfile(
    val data: GattChar,
    val firmware: GattChar? = null,
    val keepAlive: KeepAlive? = null,
)

/** Reassembles the notification byte stream into frames. */
interface FrameDecoder {
    fun feed(chunk: ByteArray): List<SensorFrame>
}

/** One frame of a sensor; [payload] is in the driver's [SignalFormat]. */
data class SensorFrame(val counter: Int, val payload: ByteArray, val checksumOk: Boolean)

/**
 * Signal formats the DSP core accepts. A sensor with another format needs
 * its own entry point in the core first.
 */
enum class SignalFormat {
    /** 90 bytes of piezo samples per frame, as the ES-Sensor sends them. */
    ES_PIEZO_90,
}

/** The formats EssensorCoreBridge.feed can take today. */
val CORE_SIGNAL_FORMATS: Set<SignalFormat> = setOf(SignalFormat.ES_PIEZO_90)
