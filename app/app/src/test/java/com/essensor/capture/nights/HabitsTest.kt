package com.essensor.capture.nights

import com.essensor.capture.SleepSession
import com.essensor.capture.SleepStageEpoch
import com.essensor.capture.staging.ScoreBand
import com.essensor.capture.staging.ScoreBreakdown
import com.essensor.capture.staging.SleepScoreResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

class HabitsTest {
    private val zone = ZoneOffset.UTC

    private fun night(date: LocalDate, bed: LocalTime, hours: Long = 8, latency: Double = 12.0, asleep: Boolean = true): ScoredNight {
        val start = date.atTime(bed).let { if (bed.hour < 12) it.plusDays(1) else it }.toInstant(zone).toEpochMilli()
        val end = start + hours * 3_600_000L
        val stage = if (asleep) 1 else 0
        val stages = (start until end step 30_000L).map { SleepStageEpoch(it, stage, 0f, 0f, 0f, 0f, "m") }
        val score = SleepScoreResult.Scored(80, ScoreBand.GOOD, ScoreBreakdown(420.0, 0.9, latency, 10.0, 1))
        return ScoredNight(SleepNight(date, listOf(SleepSession(date.toEpochDay(), start, end))), score, stages)
    }

    private val mon = LocalDate.of(2026, 11, 30)

    @Test
    fun `circular median goes across midnight`() {
        assertEquals(LocalTime.MIDNIGHT, circularMedian(listOf(LocalTime.of(23, 50), LocalTime.of(0, 10), LocalTime.MIDNIGHT)))
    }

    @Test
    fun `circular median ignores the far side of the clock`() {
        assertEquals(LocalTime.of(23, 0), circularMedian(listOf(LocalTime.of(22, 0), LocalTime.of(23, 0), LocalTime.of(6, 0))))
    }

    @Test
    fun `friday and saturday nights are weekend`() {
        assertEquals(DayType.WEEKDAY, dayTypeOf(LocalDate.of(2026, 12, 3))) // Thursday
        assertEquals(DayType.WEEKEND, dayTypeOf(LocalDate.of(2026, 12, 4))) // Friday
        assertEquals(DayType.WEEKEND, dayTypeOf(LocalDate.of(2026, 12, 5))) // Saturday
        assertEquals(DayType.WEEKDAY, dayTypeOf(LocalDate.of(2026, 12, 6))) // Sunday
    }

    @Test
    fun `two nights are not a habit`() {
        assertNull(habitFor(DayType.WEEKDAY, listOf(night(mon, LocalTime.of(23, 0)), night(mon.plusDays(1), LocalTime.of(23, 0))), zone))
    }

    @Test
    fun `three weekday nights give the median bedtime and wake time`() {
        val nights = listOf(
            night(mon, LocalTime.of(23, 0)),
            night(mon.plusDays(1), LocalTime.of(23, 30)),
            night(mon.plusDays(2), LocalTime.of(0, 0)),
        )
        val habit = habitFor(DayType.WEEKDAY, nights, zone)!!
        assertEquals(LocalTime.of(23, 30), habit.bedtime)
        assertEquals(LocalTime.of(7, 30), habit.wakeTime)
    }

    @Test
    fun `a night that never fell asleep does not count`() {
        val nights = listOf(
            night(mon, LocalTime.of(23, 0)),
            night(mon.plusDays(1), LocalTime.of(23, 30)),
            night(mon.plusDays(2), LocalTime.of(0, 0), asleep = false),
        )
        assertNull(habitFor(DayType.WEEKDAY, nights, zone))
    }

    @Test
    fun `measured latency is the mean of the last nights`() {
        val nights = listOf(10.0, 14.0, 18.0).mapIndexed { i, l -> night(mon.plusDays(i.toLong()), LocalTime.of(23, 0), latency = l) }
        assertEquals(14, measuredLatencyMinutes(nights))
        assertNull(measuredLatencyMinutes(nights.take(2)))
    }

    @Test
    fun `recommended bedtime is five cycles and the latency before waking`() {
        assertEquals(LocalTime.of(23, 16), recommendedBedtime(LocalTime.of(7, 0), 14, 90))
    }
}
