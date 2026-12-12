package com.essensor.capture.recording

import java.io.File
import java.io.FileOutputStream
import java.io.Writer
import java.util.zip.GZIPOutputStream

/**
 * Optional (a switch in Settings): writes every BLE notification as received, before any
 * decoding, as "arrivalMs,hex" lines (the CaptureLogger format the research
 * tools read), one gzip file per UTC hour and per recorder in [dir]:
 * `raw_<hourStartMs>_<firstWriteMs>.csv.gz`. Never appended to, since a
 * killed process leaves its file without the gzip trailer and many readers
 * stop there. Flushed at most every [flushEveryMs], so a crash loses at most
 * that much; a file still being written reads fine up to the last flush with
 * a tolerant reader (zcat, or zlib.decompressobj).
 *
 * Called from the BLE callback thread and closed from the main one, hence
 * synchronized.
 */
class RawRecorder(private val dir: File, private val flushEveryMs: Long = 60_000L) {
    private var hourStartMs = -1L
    private var out: Writer? = null
    private var lastFlushMs = 0L
    private var enabled = false

    /** Off: [write] drops everything, and the file being written is closed. */
    @Synchronized
    fun setEnabled(on: Boolean) {
        enabled = on
        if (!on) close()
    }

    @Synchronized
    fun write(timestampMs: Long, data: ByteArray) {
        if (!enabled) return
        val hour = timestampMs - Math.floorMod(timestampMs, RawRetention.HOUR_MS)
        if (hour != hourStartMs || out == null) {
            close()
            dir.mkdirs()
            out = GZIPOutputStream(FileOutputStream(File(dir, "raw_${hour}_$timestampMs.csv.gz")), true).bufferedWriter()
            hourStartMs = hour
            lastFlushMs = timestampMs
        }
        val w = out!!
        w.write(timestampMs.toString())
        w.write(','.code)
        for (b in data) {
            val v = b.toInt() and 0xFF
            w.write(HEX[v ushr 4].code)
            w.write(HEX[v and 0xF].code)
        }
        w.write('\n'.code)
        if (timestampMs - lastFlushMs >= flushEveryMs) {
            w.flush()
            lastFlushMs = timestampMs
        }
    }

    @Synchronized
    fun close() {
        out?.close()
        out = null
        hourStartMs = -1L
    }

    companion object {
        private const val HEX = "0123456789abcdef"
        private val NAME = Regex("""raw_(\d+)_\d+\.csv\.gz""")

        private fun hourOf(file: File): Long? = NAME.matchEntire(file.name)?.groupValues?.get(1)?.toLongOrNull()

        fun hoursIn(dir: File): List<Long> = dir.listFiles().orEmpty().mapNotNull(::hourOf).distinct().sorted()

        /** Deletes every file of the given hours. */
        fun delete(dir: File, hourStarts: List<Long>) {
            val doomed = hourStarts.toSet()
            dir.listFiles().orEmpty().filter { hourOf(it) in doomed }.forEach { it.delete() }
        }
    }
}
