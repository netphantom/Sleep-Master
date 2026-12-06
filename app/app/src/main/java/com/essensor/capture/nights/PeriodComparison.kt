package com.essensor.capture.nights

import com.essensor.capture.staging.SleepScoreResult
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

enum class PeriodKind { WEEK, MONTH }

/** Inclusive range of nights (`nightOf`). */
data class PeriodRange(val from: LocalDate, val to: LocalDate)

/** The period containing [today] (a `nightOf`) and the one before: Monday–Sunday weeks, calendar months. */
fun currentAndPrevious(kind: PeriodKind, today: LocalDate): Pair<PeriodRange, PeriodRange> = when (kind) {
    PeriodKind.WEEK -> {
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        PeriodRange(monday, monday.plusDays(6)) to PeriodRange(monday.minusWeeks(1), monday.minusDays(1))
    }
    PeriodKind.MONTH -> {
        val first = today.withDayOfMonth(1)
        val previous = first.minusMonths(1)
        PeriodRange(first, first.with(TemporalAdjusters.lastDayOfMonth())) to
            PeriodRange(previous, previous.with(TemporalAdjusters.lastDayOfMonth()))
    }
}

data class PeriodStats(
    val nights: Int,
    val scoredNights: Int,
    val avgScore: Double?,
    val avgSleepMinutes: Double?,
    val avgEfficiency: Double?,
    val avgLatencyMinutes: Double?,
    val avgWasoMinutes: Double?,
    val avgBedtime: LocalTime?,
    val avgHeartRate: Double?,
)

/**
 * Averages of a period. Score and its breakdown only from scored nights;
 * bedtime (circular median) and heart rate from every night that has them.
 */
fun periodStats(nights: List<ScoredNight>, heartRateByNight: Map<LocalDate, Double>, zone: ZoneId): PeriodStats {
    val scored = nights.mapNotNull { it.score as? SleepScoreResult.Scored }
    fun avg(values: List<Double>) = if (values.isEmpty()) null else values.average()
    val rates = nights.mapNotNull { heartRateByNight[it.night.night] }
    return PeriodStats(
        nights = nights.size,
        scoredNights = scored.size,
        avgScore = avg(scored.map { it.score.toDouble() }),
        avgSleepMinutes = avg(scored.map { it.breakdown.sleepMinutes }),
        avgEfficiency = avg(scored.map { it.breakdown.efficiency }),
        avgLatencyMinutes = avg(scored.map { it.breakdown.latencyMinutes }),
        avgWasoMinutes = avg(scored.map { it.breakdown.wasoMinutes }),
        avgBedtime = if (nights.isEmpty()) null
        else circularMedian(nights.map { Instant.ofEpochMilli(it.night.startMs).atZone(zone).toLocalTime() }),
        avgHeartRate = avg(rates),
    )
}

/** One score per day of [range], null where there is no scored night. */
fun dayByDay(range: PeriodRange, nights: List<ScoredNight>): List<Int?> {
    val byDay = nights.associate { it.night.night to (it.score as? SleepScoreResult.Scored)?.score }
    val days = ChronoUnit.DAYS.between(range.from, range.to).toInt() + 1
    return (0 until days).map { byDay[range.from.plusDays(it.toLong())] }
}

/** current − previous, or null when either side has nothing. */
fun delta(current: Double?, previous: Double?): Double? =
    if (current == null || previous == null) null else current - previous
