package com.essensor.capture.sensor.driver.es

import com.essensor.capture.sensor.driver.SignalFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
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
        assertTrue(g.startCommands.isEmpty())
        val k = g.keepAlive!!
        assertEquals(uuid("0000fff0-0000-1000-8000-00805f9b34fb"), k.write.char.service)
        assertEquals(uuid("0000fff3-0000-1000-8000-00805f9b34fb"), k.write.char.characteristic)
        assertArrayEquals(byteArrayOf(0x3C), k.write.value)
        assertFalse(k.write.withResponse)
        assertEquals(10_000L, k.minPeriodMs)
    }

    @Test
    fun `keep-alive value cannot be changed from outside`() {
        EsSensorDriver.gatt.keepAlive!!.write.value[0] = 0
        assertArrayEquals(byteArrayOf(0x3C), EsSensorDriver.gatt.keepAlive!!.write.value)
    }

    @Test
    fun `each decoder is independent and payloads are in the core's format`() {
        assertEquals(SignalFormat.ES_PIEZO_90, EsSensorDriver.signalFormat)
        val a = EsSensorDriver.newDecoder()
        val b = EsSensorDriver.newDecoder()
        assertNotSame(a, b)
        // Half a frame fed to one decoder must not complete a frame in the other.
        val frame = validFrame()
        assertTrue(a.feed(frame.copyOfRange(0, 51)).isEmpty())
        assertTrue(b.feed(frame.copyOfRange(51, frame.size)).isEmpty())
        assertEquals(1, a.feed(frame.copyOfRange(51, frame.size)).size)
    }

    private fun validFrame(): ByteArray {
        val body = ByteArray(97) { it.toByte() }
        val sum = (body.sumOf { it.toInt() and 0xFF } + 0xAA + 0x64) and 0xFFFF
        return byteArrayOf(0xAA.toByte(), 0x64) + body + byteArrayOf((sum shr 8).toByte(), sum.toByte(), 0xCC.toByte())
    }
}
