package com.essensor.capture.history

import com.essensor.capture.staging.ScoreBand
import com.essensor.capture.staging.ScoreBreakdown
import com.essensor.capture.staging.SleepScoreResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class CalendarMonthTest {

    private val zone = ZoneId.of("UTC")

    @Test
    fun `monthGrid returns 42 cells starting on the Monday on or before the 1st`() {
        // August 2026 starts on a Saturday, so the grid must start Monday 2026-07-27.
        val grid = monthGrid(YearMonth.of(2026, 8), emptyMap(), emptyMap())
        assertEquals(42, grid.size)
        assertEquals(LocalDate.of(2026, 7, 27), grid.first().date)
        assertEquals(LocalDate.of(2026, 9, 6), grid.last().date)
    }

    @Test
    fun `monthGrid marks only days within the target month as inCurrentMonth`() {
        val grid = monthGrid(YearMonth.of(2026, 8), emptyMap(), emptyMap())
        val augustDays = grid.filter { it.inCurrentMonth }
        assertEquals(31, augustDays.size)
        assertEquals(LocalDate.of(2026, 8, 1), augustDays.first().date)
        assertEquals(LocalDate.of(2026, 8, 31), augustDays.last().date)
    }

    @Test
    fun `monthGrid handles a month that starts on the grid's first weekday`() {
        // June 2026 starts on a Monday: no leading padding days.
        val grid = monthGrid(YearMonth.of(2026, 6), emptyMap(), emptyMap())
        assertEquals(LocalDate.of(2026, 6, 1), grid.first().date)
    }

    @Test
    fun `monthGrid handles February in a leap year`() {
        val grid = monthGrid(YearMonth.of(2028, 2), emptyMap(), emptyMap())
        val febDays = grid.filter { it.inCurrentMonth }
        assertEquals(29, febDays.size)
    }

    @Test
    fun `monthGrid puts the score and the naps on the right day and leaves empty days without a score`() {
        val scored = SleepScoreResult.Scored(82, ScoreBand.GOOD, ScoreBreakdown(420.0, 0.9, 12.0, 20.0, 2))
        val scores = mapOf(
            LocalDate.of(2026, 8, 5) to scored,
            LocalDate.of(2026, 8, 7) to SleepScoreResult.InsufficientData,
        )
        val naps = mapOf(LocalDate.of(2026, 8, 6) to 2)
        val grid = monthGrid(YearMonth.of(2026, 8), scores, naps)
        val day5 = grid.first { it.date == LocalDate.of(2026, 8, 5) }
        val day6 = grid.first { it.date == LocalDate.of(2026, 8, 6) }
        val day7 = grid.first { it.date == LocalDate.of(2026, 8, 7) }
        assertEquals(scored, day5.score)
        assertEquals(0, day5.napCount)
        assertNull(day6.score)
        assertEquals(2, day6.napCount)
        // A night without enough stages keeps its own "no score", never null or 0.
        assertEquals(SleepScoreResult.InsufficientData, day7.score)
        assertNull(grid.first { it.date == LocalDate.of(2026, 8, 8) }.score)
    }

    @Test
    fun `monthGrid honors a custom firstDayOfWeek`() {
        val grid = monthGrid(YearMonth.of(2026, 8), emptyMap(), emptyMap(), firstDayOfWeek = DayOfWeek.SUNDAY)
        assertEquals(LocalDate.of(2026, 7, 26), grid.first().date)
    }

    @Test
    fun `toggleSelectedDate selects a new date`() {
        val date = LocalDate.of(2026, 8, 5)
        assertEquals(date, toggleSelectedDate(current = null, tapped = date))
        assertEquals(date, toggleSelectedDate(current = LocalDate.of(2026, 8, 1), tapped = date))
    }

    @Test
    fun `toggleSelectedDate deselects when tapping the already-selected date`() {
        val date = LocalDate.of(2026, 8, 5)
        assertNull(toggleSelectedDate(current = date, tapped = date))
    }

    @Test
    fun `clampMonthNavigation passes through months at or before the current one`() {
        val now = LocalDate.of(2026, 8, 15).atStartOfDay(zone).toInstant()
        assertEquals(YearMonth.of(2026, 8), clampMonthNavigation(YearMonth.of(2026, 8), now, zone))
        assertEquals(YearMonth.of(2020, 1), clampMonthNavigation(YearMonth.of(2020, 1), now, zone))
    }

    @Test
    fun `clampMonthNavigation clamps a future month to the current one`() {
        val now = LocalDate.of(2026, 8, 15).atStartOfDay(zone).toInstant()
        assertEquals(YearMonth.of(2026, 8), clampMonthNavigation(YearMonth.of(2027, 1), now, zone))
    }
}
