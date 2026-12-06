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
    /** Stable identifier, saved with the last sensor seen; never shown to the user. */
    val id: String

    /** The descriptor of a scanned device, or null if this driver does not handle it. */
    fun recognise(advert: Advertisement): SensorDescriptor?

    /**
     * What the radio can match this sensor by, so the scan can be filtered
     * (Android pauses unfiltered scans while the screen is off). Null when
     * the sensor can only be told apart by something a scan filter cannot
     * express, such as a name prefix: then the scan stays unfiltered.
     */
    val scanMatch: ScanMatch? get() = null

    val gatt: GattProfile

    /** A new decoder: it keeps the bytes of a frame split across notifications. */
    fun newDecoder(): FrameDecoder

    /** What the frames' payload is; the core has to support it. */
    val signalFormat: SignalFormat
}

/** What a scan saw of a device. */
class Advertisement(
    val name: String?,
    val address: String,
    val serviceUuids: List<UUID> = emptyList(),
    manufacturerData: Map<Int, ByteArray> = emptyMap(),
) {
    private val manufacturer = manufacturerData.mapValues { it.value.copyOf() }

    /** The manufacturer-specific data for [companyId], or null if not advertised. */
    fun manufacturerData(companyId: Int): ByteArray? = manufacturer[companyId]?.copyOf()
}

/** A scan filter a driver can ask for: an advertised service and/or a manufacturer id. */
data class ScanMatch(val serviceUuid: UUID? = null, val manufacturerId: Int? = null) {
    init {
        require(serviceUuid != null || manufacturerId != null) { "a ScanMatch needs a service UUID or a manufacturer id" }
    }
}

data class GattChar(val service: UUID, val characteristic: UUID)

/** One write to a characteristic; [withResponse] picks the GATT write type. */
class GattWrite(val char: GattChar, value: ByteArray, val withResponse: Boolean) {
    private val bytes = value.copyOf()
    val value: ByteArray get() = bytes.copyOf()
}

/** A write sent when the link comes up, then again at most every [minPeriodMs] while data flows. */
class KeepAlive(val write: GattWrite, val minPeriodMs: Long)

/**
 * The characteristics of a sensor. Once notifications on [data] are on, the
 * client sends [startCommands] in order, then the first [keepAlive]. Only
 * notifications from [data] reach the decoder.
 */
data class GattProfile(
    val data: GattChar,
    val firmware: GattChar? = null,
    val startCommands: List<GattWrite> = emptyList(),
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
