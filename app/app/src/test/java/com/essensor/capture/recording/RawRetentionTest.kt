package com.essensor.capture.recording

import org.junit.Assert.assertEquals
import org.junit.Test

class RawRetentionTest {
    private val h = RawRetention.HOUR_MS
    private val now = 1000 * h

    @Test
    fun `files of the last 24 hours are kept`() {
        val hours = listOf(now - 25 * h, now - 24 * h, now - h)
        assertEquals(listOf(now - 25 * h), RawRetention.toDelete(hours, emptyList(), now))
    }

    @Test
    fun `hours touching a session widened by 30 minutes are kept`() {
        val start = now - 100 * h + h / 4 // 15 min into an hour
        val end = now - 92 * h + h / 4
        val hours = (now - 102 * h until now - 90 * h step h).toList()
        val deleted = RawRetention.toDelete(hours, listOf(start to end), now)
        assertEquals(listOf(now - 102 * h, now - 91 * h), deleted)
    }

    @Test
    fun `an open session counts until now`() {
        val hours = listOf(now - 40 * h, now - 30 * h)
        assertEquals(emptyList<Long>(), RawRetention.toDelete(hours, listOf(now - 41 * h to null), now))
    }

    @Test
    fun `only the last 30 sessions protect their hours`() {
        val sessions = (0 until 31).map { i -> (now - (100 + 2 * i) * h) to (now - (100 + 2 * i) * h + h / 2) }
        val hours = sessions.map { it.first }
        assertEquals(listOf(sessions.last().first), RawRetention.toDelete(hours, sessions, now))
    }
}
