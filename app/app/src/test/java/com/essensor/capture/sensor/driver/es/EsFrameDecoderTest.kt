package com.essensor.capture.sensor.driver.es

import com.essensor.capture.sensor.driver.SensorFrame

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Same test vectors used to validate the reference Python RawFrameParser.
 * Kept in sync intentionally: this class is a line-by-line Kotlin port
 * of that already-hardware-validated parser.
 */
class EsFrameDecoderTest {

    private fun buildFrame(counter: Int, payload: ByteArray): ByteArray {
        val body = IntArray(97)
        body[0] = 0x01; body[1] = 0x02; body[2] = 0x03
        body[3] = counter
        for (i in 0 until 90) body[4 + i] = payload[i].toInt() and 0xFF
        body[94] = 0x07; body[95] = 0x08; body[96] = 0x09

        var checksum = 0
        for (v in body) checksum += v
        // 16-bit sum of the body plus 270, high byte first: both bytes match
        // on every frame of the July 2026 captures that passes the low byte.
        checksum = (checksum + 270) and 0xFFFF

        val frame = mutableListOf<Int>()
        frame.add(0xAA)
        frame.add(0x64)
        frame.addAll(body.toList())
        frame.add(checksum shr 8)    // checksum byte 1 (high)
        frame.add(checksum and 0xFF) // checksum byte 2 (low)
        frame.add(0xCC)
        return ByteArray(frame.size) { frame[it].toByte() }
    }

    @Test
    fun `clean single frame is parsed correctly`() {
        val payload = ByteArray(90) { it.toByte() }
        val parser = EsFrameDecoder()
        val frames = parser.feed(buildFrame(5, payload))

        assertEquals(1, frames.size)
        assertEquals(5, frames[0].counter)
        assertTrue(frames[0].checksumOk)
        assertTrue(payload.contentEquals(frames[0].payload))
    }

    @Test
    fun `recovers after a trap 0xAA right after a real header`() {
        val payload = ByteArray(90) { 1 }
        val trap = byteArrayOf(0xAA.toByte(), 0xAA.toByte()) + buildFrame(9, payload)
        val parser = EsFrameDecoder()
        val frames = parser.feed(trap)

        assertEquals(1, frames.size)
        assertEquals(9, frames[0].counter)
    }

    @Test
    fun `frame split across multiple BLE notifications reassembles correctly`() {
        val payload = ByteArray(90) { 2 }
        val full = buildFrame(42, payload)
        val parser = EsFrameDecoder()
        val results = mutableListOf<SensorFrame>()
        var i = 0
        while (i < full.size) {
            val end = minOf(i + 20, full.size)
            results += parser.feed(full.copyOfRange(i, end))
            i = end
        }

        assertEquals(1, results.size)
        assertEquals(42, results[0].counter)
    }

    @Test
    fun `corrupted checksum is detected`() {
        val payload = ByteArray(90)
        val frame = buildFrame(1, payload)
        frame[frame.size - 2] = (frame[frame.size - 2].toInt() xor 0xFF).toByte() // break checksum byte 2
        val parser = EsFrameDecoder()
        val frames = parser.feed(frame)

        assertEquals(1, frames.size)
        assertFalse(frames[0].checksumOk)
    }

    @Test
    fun `a wrong high checksum byte is detected too`() {
        val frame = buildFrame(1, ByteArray(90) { 0x7F })
        frame[frame.size - 3] = (frame[frame.size - 3].toInt() xor 0x01).toByte()
        val frames = EsFrameDecoder().feed(frame)

        assertEquals(1, frames.size)
        assertFalse(frames[0].checksumOk)
    }
}
