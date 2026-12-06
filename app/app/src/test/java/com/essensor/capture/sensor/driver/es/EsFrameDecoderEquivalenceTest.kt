package com.essensor.capture.sensor.driver.es

import com.essensor.capture.sensor.driver.SensorFrame

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

/** The byte-buffer parser gives exactly the frames the old ArrayDeque one gave. */
class EsFrameDecoderEquivalenceTest {
    private fun frame(rnd: Random, corrupt: Boolean): ByteArray {
        val body = ByteArray(97) { rnd.nextInt(256).toByte() }
        val sum = (body.sumOf { it.toInt() and 0xFF } + 270 + if (corrupt) 1 else 0) and 0xFFFF
        val footer = if (rnd.nextInt(20) == 0) 0x00 else 0xCC
        return byteArrayOf(0xAA.toByte(), 0x64) + body + byteArrayOf((sum shr 8).toByte(), sum.toByte(), footer.toByte())
    }

    private fun stream(rnd: Random): ByteArray {
        var stream = ByteArray(0)
        repeat(30) {
            stream += when (rnd.nextInt(4)) {
                0 -> ByteArray(rnd.nextInt(1, 8)) { rnd.nextInt(256).toByte() } // junk
                1 -> frame(rnd, corrupt = true)
                else -> frame(rnd, corrupt = false)
            }
        }
        return stream
    }

    private fun List<SensorFrame>.comparable() = map { Triple(it.counter, it.payload.toList(), it.checksumOk) }

    /** One feed() with many frames at once: the buffer has to grow past its starting size. */
    @Test
    fun sameFramesWhenTheWholeStreamComesInOneChunk() {
        repeat(50) { seed ->
            val stream = stream(Random(seed))
            assertEquals("seed $seed", ReferenceParser().feed(stream).comparable(), EsFrameDecoder().feed(stream).comparable())
        }
    }

    @Test
    fun sameFramesOnRandomStreams() {
        repeat(200) { seed ->
            val rnd = Random(seed)
            val stream = stream(rnd)
            val reference = ReferenceParser()
            val parser = EsFrameDecoder()
            var i = 0
            while (i < stream.size) {
                val n = minOf(rnd.nextInt(1, 40), stream.size - i)
                val chunk = stream.copyOfRange(i, i + n)
                val expected = reference.feed(chunk)
                val actual = parser.feed(chunk)
                assertEquals("seed $seed", expected.comparable(), actual.comparable())
                i += n
            }
        }
    }
}

/** The ArrayDeque implementation before the byte-buffer rewrite, kept as the reference. */
private class ReferenceParser {
    // Unsigned byte values (0..255) held as Int for simplicity.
    private val buf = ArrayDeque<Int>()

    fun feed(chunk: ByteArray): List<SensorFrame> {
        for (b in chunk) buf.addLast(b.toInt() and 0xFF)
        val frames = mutableListOf<SensorFrame>()
        while (true) {
            val (frame, consumed) = tryExtractOne()
            if (consumed == 0) break
            repeat(consumed) { buf.removeFirst() }
            if (frame != null) frames.add(frame)
        }
        return frames
    }

    private fun tryExtractOne(): Pair<SensorFrame?, Int> {
        val idx = buf.indexOf(0xAA)
        if (idx == -1) {
            // No header in the buffer: keep it short so it doesn't grow forever.
            return null to maxOf(0, buf.size - 1)
        }
        if (idx > 0) {
            return null to idx // discard the junk bytes before the header
        }
        if (buf.size < 2) return null to 0
        if (buf[1] != 0x64) {
            // Discard header + failed size byte together, matching the
            // real SensorDataWriter state machine: it never re-examines
            // this byte as a new header, even if it happens to equal
            // 0xAA by coincidence.
            return null to 2
        }

        val totalLen = 1 + 1 + 97 + 2 + 1 // 102
        if (buf.size < totalLen) return null to 0 // wait for more bytes

        val body = IntArray(97) { buf[2 + it] }
        val ck1 = buf[2 + 97]
        val ck2 = buf[2 + 97 + 1]
        val footer = buf[2 + 97 + 2]

        var checksumAcc = 0
        for (v in body) checksumAcc += v
        // Two bytes, high first: the 16-bit sum of the body plus 270. Checked
        // in full; the low byte alone let through one corrupted frame in the
        // July 2026 captures.
        val calc = (checksumAcc + 270) and 0xFFFF
        val received = (ck1 shl 8) or ck2
        val checksumOk = received == calc

        val counter = body[3] // index 4 (1-based) = body[3] (0-based)
        val payload = ByteArray(90) { body[4 + it].toByte() } // indices 5..94 (1-based)

        if (footer != 0xCC) {
            // Malformed frame: discard only the header and retry scanning.
            return null to 1
        }

        return SensorFrame(counter, payload, checksumOk) to totalLen
    }
}
