package com.essensor.capture.sensor.driver.es

import com.essensor.capture.sensor.driver.SignalFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

/** Pins the ES-Sensor protocol values byte for byte: they were in BleGattClient before the driver existed. */
class EsSensorDriverTest {
    private fun uuid(s: String) = UUID.fromString(s)

    @Test
    fun `gatt profile is the one the sensor speaks`() {
        val g = EsSensorDriver.gatt
        assertEquals(uuid("0000fff0-0000-1000-8000-00805f9b34fb"), g.data.service)
        assertEquals(uuid("0000fff6-0000-1000-8000-00805f9b34fb"), g.data.characteristic)
        assertEquals(uuid("0000180a-0000-1000-8000-00805f9b34fb"), g.firmware!!.service)
        assertEquals(uuid("00002a28-0000-1000-8000-00805f9b34fb"), g.firmware!!.characteristic)
        val k = g.keepAlive!!
        assertEquals(uuid("0000fff0-0000-1000-8000-00805f9b34fb"), k.char.service)
        assertEquals(uuid("0000fff3-0000-1000-8000-00805f9b34fb"), k.char.characteristic)
        assertArrayEquals(byteArrayOf(0x3C), k.value)
        assertEquals(10_000L, k.minPeriodMs)
    }

    @Test
    fun `keep-alive value cannot be changed from outside`() {
        EsSensorDriver.gatt.keepAlive!!.value[0] = 0
        assertArrayEquals(byteArrayOf(0x3C), EsSensorDriver.gatt.keepAlive!!.value)
    }

    @Test
    fun `each decoder is independent and payloads are in the core's format`() {
        assertEquals(SignalFormat.ES_PIEZO_90, EsSensorDriver.signalFormat)
        val a = EsSensorDriver.newDecoder()
        val b = EsSensorDriver.newDecoder()
        assert(a !== b)
    }
}
