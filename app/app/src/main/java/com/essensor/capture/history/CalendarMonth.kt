package com.essensor.capture.history

import com.essensor.capture.staging.SleepScoreResult
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

private const val GRID_CELLS = 42 // 6 weeks x 7 days, always enough to cover any month

/** One cell of a month calendar grid. [score] is null on a day without a night
 *  (a night without enough stages has [SleepScoreResult.InsufficientData]);
 *  [inCurrentMonth] is false for the padding days of the adjacent months. */
data class CalendarDay(val date: LocalDate, val score: SleepScoreResult?, val napCount: Int, val inCurrentMonth: Boolean)

/** Always exactly [GRID_CELLS] entries, starting on the [firstDayOfWeek] on or before the
 *  1st of [month] -- a fixed-size grid keeps the UI's row count stable across months. */
fun monthGrid(
    month: YearMonth,
    scores: Map<LocalDate, SleepScoreResult>,
    naps: Map<LocalDate, Int>,
    firstDayOfWeek: DayOfWeek = DayOfWeek.MONDAY,
): List<CalendarDay> {
    val firstOfMonth = month.atDay(1)
    val leadingDays = ((firstOfMonth.dayOfWeek.value - firstDayOfWeek.value) + 7) % 7
    val gridStart = firstOfMonth.minusDays(leadingDays.toLong())
    return (0 until GRID_CELLS).map { offset ->
        val date = gridStart.plusDays(offset.toLong())
        CalendarDay(
            date = date,
            score = scores[date],
            napCount = naps[date] ?: 0,
            inCurrentMonth = YearMonth.from(date) == month,
        )
    }
}

/** Tap-to-select-or-clear: tapping the already-selected date deselects it. */
fun toggleSelectedDate(current: LocalDate?, tapped: LocalDate): LocalDate? =
    if (current == tapped) null else tapped

/** Prevents paging past the current month (there is never any data beyond it). */
fun clampMonthNavigation(target: YearMonth, now: Instant, zone: ZoneId): YearMonth {
    val currentMonth = YearMonth.from(now.atZone(zone).toLocalDate())
    return if (target.isAfter(currentMonth)) currentMonth else target
}
