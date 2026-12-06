package com.essensor.capture.nights

import com.essensor.capture.SleepSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class SleepNightsTest {
    private val zone = ZoneId.of("Europe/Rome")
    private var nextId = 1L

    private fun at(text: String): Long = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private fun session(start: String, end: String?) = SleepSession(nextId++, at(start), end?.let { at(it) })

    @Test
    fun `one long session is one night`() {
        val r = groupNights(listOf(session("2026-12-04T23:00", "2026-12-05T07:00")), zone)
        assertEquals(1, r.nights.size)
        assertEquals(LocalDate.of(2026, 12, 4), r.nights[0].night)
        assertTrue(r.naps.isEmpty())
    }

    @Test
    fun `a night broken by a wake-up is one night`() {
        val r = groupNights(
            listOf(session("2026-12-04T23:00", "2026-12-05T02:00"), session("2026-12-05T02:40", "2026-12-05T07:00")),
            zone,
        )
        assertEquals(1, r.nights.size)
        assertEquals(2, r.nights[0].sessions.size)
        assertEquals(at("2026-12-04T23:00"), r.nights[0].startMs)
        assertEquals(at("2026-12-05T07:00"), r.nights[0].endMs)
    }

    @Test
    fun `a short afternoon session is a nap`() {
        val r = groupNights(listOf(session("2026-12-05T14:00", "2026-12-05T15:30")), zone)
        assertTrue(r.nights.isEmpty())
        assertEquals(1, r.naps.size)
        assertEquals(LocalDate.of(2026, 12, 5), r.naps[0].night)
    }

    @Test
    fun `a short session within an hour of a night belongs to it`() {
        val r = groupNights(
            listOf(session("2026-12-05T01:00", "2026-12-05T02:30"), session("2026-12-05T03:00", "2026-12-05T08:00")),
            zone,
        )
        assertEquals(1, r.nights.size)
        assertEquals(2, r.nights[0].sessions.size)
        assertTrue(r.naps.isEmpty())
    }

    @Test
    fun `a short session far from the night stays a nap`() {
        val r = groupNights(
            listOf(session("2026-12-04T23:00", "2026-12-05T07:00"), session("2026-12-05T09:00", "2026-12-05T10:00")),
            zone,
        )
        assertEquals(1, r.nights.size)
        assertEquals(1, r.naps.size)
    }

    @Test
    fun `day sleep of a night worker is one night of the previous day`() {
        val r = groupNights(listOf(session("2026-12-05T08:00", "2026-12-05T15:00")), zone)
        assertEquals(1, r.nights.size)
        assertEquals(LocalDate.of(2026, 12, 4), r.nights[0].night)
    }

    @Test
    fun `a night across the end of daylight saving lasts its real length`() {
        val r = groupNights(listOf(session("2026-10-24T23:00", "2026-10-25T07:00")), zone)
        assertEquals(1, r.nights.size)
        assertEquals(9 * 3_600_000L, r.nights[0].endMs - r.nights[0].startMs)
    }

    @Test
    fun `no sessions gives nothing`() {
        val r = groupNights(emptyList(), zone)
        assertTrue(r.nights.isEmpty() && r.naps.isEmpty())
    }

    @Test
    fun `open sessions are ignored`() {
        val r = groupNights(listOf(session("2026-12-04T23:00", null)), zone)
        assertTrue(r.nights.isEmpty() && r.naps.isEmpty())
    }

    @Test
    fun `exactly two hours is a nap`() {
        val r = groupNights(listOf(session("2026-12-05T14:00", "2026-12-05T16:00")), zone)
        assertEquals(1, r.naps.size)
    }
}
