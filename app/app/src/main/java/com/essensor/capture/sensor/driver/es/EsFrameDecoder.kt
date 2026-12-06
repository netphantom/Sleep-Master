package com.essensor.capture.sensor.driver.es

import com.essensor.capture.sensor.driver.FrameDecoder
import com.essensor.capture.sensor.driver.SensorFrame

private const val FRAME_HEADER = 0xAA
private const val FRAME_SIZE_BYTE = 0x64
private const val FRAME_FOOTER = 0xCC
private const val FRAME_BODY_LEN = 97
private const val FRAME_PAYLOAD_LEN = 90
private const val FRAME_LEN = 1 + 1 + FRAME_BODY_LEN + 2 + 1 // 102

/**
 * Kotlin port of a reference Python (Bleak) RawFrameParser, validated
 * against real hardware captures (>99% checksum success across several
 * multi-minute sessions). Reassembles the continuous raw BLE
 * notification byte stream (arriving in ~20-byte chunks, since MTU is
 * never negotiated) into 102-byte frames and extracts the validated
 * 90-byte piezo payload the DSP core expects.
 */
class EsFrameDecoder : FrameDecoder {
    // Bytes not consumed yet: buf[start until end]. Compacted when a chunk
    // arrives, and doubled when the chunk still does not fit; it never shrinks.
    private var buf = ByteArray(2 * FRAME_LEN)
    private var start = 0
    private var end = 0

    private val size get() = end - start

    /** Unsigned value of the i-th unconsumed byte. */
    private fun at(i: Int): Int = buf[start + i].toInt() and 0xFF

    override fun feed(chunk: ByteArray): List<SensorFrame> {
        append(chunk)
        val frames = mutableListOf<SensorFrame>()
        while (true) {
            val (frame, consumed) = tryExtractOne()
            if (consumed == 0) break
            start += consumed
            if (frame != null) frames.add(frame)
        }
        return frames
    }

    private fun append(chunk: ByteArray) {
        if (start > 0) {
            buf.copyInto(buf, 0, start, end)
            end -= start
            start = 0
        }
        if (end + chunk.size > buf.size) buf = buf.copyOf(maxOf(2 * buf.size, end + chunk.size))
        chunk.copyInto(buf, end)
        end += chunk.size
    }

    private fun indexOfHeader(): Int {
        for (i in 0 until size) if (at(i) == FRAME_HEADER) return i
        return -1
    }

    private fun tryExtractOne(): Pair<SensorFrame?, Int> {
        val idx = indexOfHeader()
        if (idx == -1) {
            // No header in the buffer: keep it short so it doesn't grow forever.
            return null to maxOf(0, size - 1)
        }
        if (idx > 0) {
            return null to idx // discard the junk bytes before the header
        }
        if (size < 2) return null to 0
        if (at(1) != FRAME_SIZE_BYTE) {
            // Discard header + failed size byte together, matching the
            // real SensorDataWriter state machine: it never re-examines
            // this byte as a new header, even if it happens to equal
            // 0xAA by coincidence.
            return null to 2
        }

        if (size < FRAME_LEN) return null to 0 // wait for more bytes

        val footer = at(2 + FRAME_BODY_LEN + 2)
        if (footer != FRAME_FOOTER) {
            // Malformed frame: discard only the header and retry scanning.
            return null to 1
        }

        var checksumAcc = 0
        for (i in 0 until FRAME_BODY_LEN) checksumAcc += at(2 + i)
        // Two bytes, high first: the 16-bit sum of the body plus 270. Checked
        // in full; the low byte alone let through one corrupted frame in the
        // July 2026 captures.
        val calc = (checksumAcc + 270) and 0xFFFF
        val received = (at(2 + FRAME_BODY_LEN) shl 8) or at(2 + FRAME_BODY_LEN + 1)

        val counter = at(2 + 3) // body index 4 (1-based)
        // Body indices 5..94 (1-based).
        val payload = buf.copyOfRange(start + 2 + 4, start + 2 + 4 + FRAME_PAYLOAD_LEN)

        return SensorFrame(counter, payload, received == calc) to FRAME_LEN
    }
}
