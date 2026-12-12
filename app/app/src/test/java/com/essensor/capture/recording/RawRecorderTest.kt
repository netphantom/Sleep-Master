package com.essensor.capture.recording

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.zip.GZIPInputStream

class RawRecorderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val h = RawRetention.HOUR_MS

    private fun lines(hour: Long) = tmp.root.listFiles()!!.filter { it.name.startsWith("raw_${hour}_") }.sortedBy { it.name }
        .map { f -> GZIPInputStream(f.inputStream()).bufferedReader().readLines() }

    private fun on() = RawRecorder(tmp.root).apply { setEnabled(true) }

    @Test
    fun `off by default it writes nothing`() {
        RawRecorder(tmp.root).apply { write(h + 1, byteArrayOf(1)); close() }
        assertEquals(emptyList<Long>(), RawRecorder.hoursIn(tmp.root))
    }

    @Test
    fun `switching off closes the file and drops what comes after`() {
        val rec = on()
        rec.write(h + 1, byteArrayOf(1))
        rec.setEnabled(false)
        rec.write(h + 2, byteArrayOf(2))
        assertEquals(listOf(listOf("${h + 1},01")), lines(h))
    }

    @Test
    fun `one hex line per notification, one file per hour`() {
        val rec = on()
        rec.write(5 * h + 10, byteArrayOf(0x01, 0xAB.toByte()))
        rec.write(5 * h + 20, byteArrayOf(0x7F))
        rec.write(6 * h, byteArrayOf(0x00))
        rec.close()
        assertEquals(listOf(listOf("${5 * h + 10},01ab", "${5 * h + 20},7f")), lines(5 * h))
        assertEquals(listOf(listOf("${6 * h},00")), lines(6 * h))
        assertEquals(listOf(5 * h, 6 * h), RawRecorder.hoursIn(tmp.root))
    }

    @Test
    fun `a restarted recorder starts a new file, never appends to one a killed process left unfinished`() {
        on().apply { write(h + 1, byteArrayOf(1)); close() }
        on().apply { write(h + 2, byteArrayOf(2)); close() }
        assertEquals(listOf(listOf("${h + 1},01"), listOf("${h + 2},02")), lines(h))
        assertEquals(listOf(h), RawRecorder.hoursIn(tmp.root))
    }

    @Test
    fun `deleting an hour removes its file`() {
        on().apply { write(h, byteArrayOf(1)); close() }
        on().apply { write(h + 5, byteArrayOf(1)); close() }
        RawRecorder.delete(tmp.root, listOf(h))
        assertEquals(emptyList<Long>(), RawRecorder.hoursIn(tmp.root))
    }
}
