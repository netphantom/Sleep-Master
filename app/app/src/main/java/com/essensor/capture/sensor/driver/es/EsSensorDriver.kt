package com.essensor.capture.sensor.driver.es

import com.essensor.capture.R
import com.essensor.capture.sensor.SensorDescriptor
import com.essensor.capture.sensor.driver.FrameDecoder
import com.essensor.capture.sensor.driver.GattChar
import com.essensor.capture.sensor.driver.GattProfile
import com.essensor.capture.sensor.driver.KeepAlive
import com.essensor.capture.sensor.driver.SensorDriver
import com.essensor.capture.sensor.driver.SignalFormat
import java.util.UUID

private fun uuid16(short: String): UUID = UUID.fromString("0000$short-0000-1000-8000-00805f9b34fb")

/**
 * The EarlySense ES-Sensor (Beurer SleepExpert). Init sequence, from
 * BLEGattWorker.java (see PROTOCOL.md): scan by name prefix, connect,
 * discover services, read the version (2a28), enable notifications on
 * fff6, write the keep-alive 0x3C on fff3, then again on data with a 10 s
 * throttle.
 */
object EsSensorDriver : SensorDriver {
    /** The advertised-name prefix: the one place in the code that knows it. */
    const val NAME_PREFIX = "ES-Sensor"

    override val id = "es-sensor"

    override fun recognise(advertisedName: String, address: String): SensorDescriptor? =
        if (advertisedName.startsWith(NAME_PREFIX)) {
            SensorDescriptor(
                displayName = advertisedName,
                model = NAME_PREFIX,
                address = address,
                firmware = null,
                placementRes = R.string.sensor_placement_es,
            )
        } else {
            null
        }

    override val gatt = GattProfile(
        data = GattChar(uuid16("fff0"), uuid16("fff6")),
        firmware = GattChar(uuid16("180a"), uuid16("2a28")),
        keepAlive = KeepAlive(GattChar(uuid16("fff0"), uuid16("fff3")), byteArrayOf(0x3C), minPeriodMs = 10_000L),
    )

    override fun newDecoder(): FrameDecoder = EsFrameDecoder()

    override val signalFormat = SignalFormat.ES_PIEZO_90
}
