package com.essensor.capture.nights

import com.essensor.capture.SleepSession
import com.essensor.capture.staging.ScoreBand
import com.essensor.capture.staging.ScoreBreakdown
import com.essensor.capture.staging.SleepScoreResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

class PeriodComparisonTest {
    private val zone = ZoneOffset.UTC

    private fun night(date: LocalDate, score: Int?, sleepMinutes: Double = 420.0): ScoredNight {
        val start = date.atTime(23, 0).toInstant(zone).toEpochMilli()
        val result = if (score == null) SleepScoreResult.InsufficientData
        else SleepScoreResult.Scored(score, ScoreBand.GOOD, ScoreBreakdown(sleepMinutes, 0.9, 12.0, 20.0, 2))
        return ScoredNight(SleepNight(date, listOf(SleepSession(date.toEpochDay(), start, start + 8 * 3_600_000L))), result, emptyList())
    }

    @Test
    fun `week is monday to sunday and the previous one`() {
        val (current, previous) = currentAndPrevious(PeriodKind.WEEK, LocalDate.of(2026, 12, 5))
        assertEquals(PeriodRange(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 6)), current)
        assertEquals(PeriodRange(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 29)), previous)
    }

    @Test
    fun `month is the calendar month and the previous one`() {
        val (current, previous) = currentAndPrevious(PeriodKind.MONTH, LocalDate.of(2026, 12, 5))
        assertEquals(PeriodRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)), current)
        assertEquals(PeriodRange(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)), previous)
    }

    @Test
    fun `no nights gives no averages`() {
        val stats = periodStats(emptyList(), emptyMap(), zone)
        assertEquals(0, stats.nights)
        assertNull(stats.avgScore)
        assertNull(stats.avgSleepMinutes)
        assertNull(stats.avgBedtime)
        assertNull(stats.avgHeartRate)
    }

    @Test
    fun `a night without score counts as a night but not in the score average`() {
        val d = LocalDate.of(2026, 12, 1)
        val stats = periodStats(listOf(night(d, 80), night(d.plusDays(1), null)), mapOf(d to 55.0), zone)
        assertEquals(2, stats.nights)
        assertEquals(1, stats.scoredNights)
        assertEquals(80.0, stats.avgScore!!, 1e-9)
        assertEquals(LocalTime.of(23, 0), stats.avgBedtime)
        assertEquals(55.0, stats.avgHeartRate!!, 1e-9)
    }

    @Test
    fun `no difference against an empty side`() {
        assertNull(delta(78.0, null))
        assertNull(delta(null, 70.0))
        assertEquals(8.0, delta(78.0, 70.0)!!, 1e-9)
    }

    @Test
    fun `day by day has one slot per day of the period`() {
        val november = PeriodRange(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))
        val slots = dayByDay(november, listOf(night(LocalDate.of(2026, 11, 3), 77), night(LocalDate.of(2026, 11, 4), null)))
        assertEquals(30, slots.size)
        assertEquals(77, slots[2])
        assertNull(slots[3])
        assertNull(slots[0])
    }
}
