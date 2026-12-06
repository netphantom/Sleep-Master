package com.essensor.capture

private const val FRAME_HEADER = 0xAA
private const val FRAME_SIZE_BYTE = 0x64
private const val FRAME_FOOTER = 0xCC
private const val FRAME_BODY_LEN = 97
private const val FRAME_PAYLOAD_LEN = 90

data class ParsedFrame(val counter: Int, val payload: ByteArray, val checksumOk: Boolean)

/**
 * Kotlin port of a reference Python (Bleak) RawFrameParser, validated
 * against real hardware captures (>99% checksum success across several
 * multi-minute sessions). Reassembles the continuous raw BLE
 * notification byte stream (arriving in ~20-byte chunks, since MTU is
 * never negotiated) into 102-byte frames and extracts the validated
 * 90-byte piezo payload the DSP core expects.
 */
class RawFrameParser {
    // Unsigned byte values (0..255) held as Int for simplicity.
    private val buf = ArrayDeque<Int>()

    fun feed(chunk: ByteArray): List<ParsedFrame> {
        for (b in chunk) buf.addLast(b.toInt() and 0xFF)
        val frames = mutableListOf<ParsedFrame>()
        while (true) {
            val (frame, consumed) = tryExtractOne()
            if (consumed == 0) break
            repeat(consumed) { buf.removeFirst() }
            if (frame != null) frames.add(frame)
        }
        return frames
    }

    private fun tryExtractOne(): Pair<ParsedFrame?, Int> {
        val idx = buf.indexOf(FRAME_HEADER)
        if (idx == -1) {
            // No header in the buffer: keep it short so it doesn't grow forever.
            return null to maxOf(0, buf.size - 1)
        }
        if (idx > 0) {
            return null to idx // discard the junk bytes before the header
        }
        if (buf.size < 2) return null to 0
        if (buf[1] != FRAME_SIZE_BYTE) {
            // Discard header + failed size byte together, matching the
            // real SensorDataWriter state machine: it never re-examines
            // this byte as a new header, even if it happens to equal
            // 0xAA by coincidence.
            return null to 2
        }

        val totalLen = 1 + 1 + FRAME_BODY_LEN + 2 + 1 // 102
        if (buf.size < totalLen) return null to 0 // wait for more bytes

        val body = IntArray(FRAME_BODY_LEN) { buf[2 + it] }
        val ck1 = buf[2 + FRAME_BODY_LEN]
        val ck2 = buf[2 + FRAME_BODY_LEN + 1]
        val footer = buf[2 + FRAME_BODY_LEN + 2]

        var checksumAcc = 0
        for (v in body) checksumAcc += v
        // Two bytes, high first: the 16-bit sum of the body plus 270. Checked
        // in full; the low byte alone let through one corrupted frame in the
        // July 2026 captures.
        val calc = (checksumAcc + 270) and 0xFFFF
        val received = (ck1 shl 8) or ck2
        val checksumOk = received == calc

        val counter = body[3] // index 4 (1-based) = body[3] (0-based)
        val payload = ByteArray(FRAME_PAYLOAD_LEN) { body[4 + it].toByte() } // indices 5..94 (1-based)

        if (footer != FRAME_FOOTER) {
            // Malformed frame: discard only the header and retry scanning.
            return null to 1
        }

        return ParsedFrame(counter, payload, checksumOk) to totalLen
    }
}
