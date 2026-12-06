package com.essensor.capture.nights

import com.essensor.capture.SleepStageEpoch
import com.essensor.capture.calculator.suggestedBedtimes
import com.essensor.capture.staging.SleepScore
import com.essensor.capture.staging.SleepScoreResult
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

enum class DayType { WEEKDAY, WEEKEND }

/** Friday and Saturday nights are the weekend; the night is named after its evening (`nightOf`). */
fun dayTypeOf(night: LocalDate): DayType =
    if (night.dayOfWeek == DayOfWeek.FRIDAY || night.dayOfWeek == DayOfWeek.SATURDAY) DayType.WEEKEND else DayType.WEEKDAY

data class Habit(val bedtime: LocalTime, val wakeTime: LocalTime)

const val HABIT_NIGHTS = 14
const val HABIT_MIN_NIGHTS = 3

private const val DAY_MINUTES = 24 * 60

/**
 * Median on the 24 h clock: the times are unwrapped around their circular
 * mean, so 23:50 and 00:10 are 20 minutes apart, not 23 h 40.
 */
fun circularMedian(times: List<LocalTime>): LocalTime {
    require(times.isNotEmpty())
    val minutes = times.map { it.toSecondOfDay() / 60.0 }
    val angles = minutes.map { it / DAY_MINUTES * 2 * Math.PI }
    val mean = atan2(angles.sumOf { sin(it) }, angles.sumOf { cos(it) }) / (2 * Math.PI) * DAY_MINUTES
    val low = mean - DAY_MINUTES / 2.0
    val unwrapped = minutes.map { m -> var x = m; while (x < low) x += DAY_MINUTES; while (x >= low + DAY_MINUTES) x -= DAY_MINUTES; x }.sorted()
    val n = unwrapped.size
    val median = if (n % 2 == 1) unwrapped[n / 2] else (unwrapped[n / 2 - 1] + unwrapped[n / 2]) / 2.0
    val wrapped = ((median.roundToLong() % DAY_MINUTES) + DAY_MINUTES) % DAY_MINUTES
    return LocalTime.ofSecondOfDay(wrapped * 60)
}

/** Whether the stages hold a run of [SleepScore.SLEEP_ONSET_EPOCHS] consecutive sleep epochs. */
fun fellAsleep(stages: List<SleepStageEpoch>): Boolean {
    var run = 0
    var previous: SleepStageEpoch? = null
    for (e in stages.sortedBy { it.epochStartMs }) {
        run = when {
            e.stage == 0 -> 0
            previous != null && previous.stage != 0 &&
                e.epochStartMs - previous.epochStartMs <= SleepScore.CONSECUTIVE_MAX_GAP_MS -> run + 1
            else -> 1
        }
        if (run >= SleepScore.SLEEP_ONSET_EPOCHS) return true
        previous = e
    }
    return false
}

/** Scored nights where sleep really began, newest first: the only ones habits and latency learn from. */
private fun usable(nights: List<ScoredNight>): List<ScoredNight> =
    nights.filter { it.score is SleepScoreResult.Scored && fellAsleep(it.stages) }.sortedByDescending { it.night.night }

/** Usual bed and wake time of [type] from its last [HABIT_NIGHTS] nights; null with fewer than [HABIT_MIN_NIGHTS]. */
fun habitFor(type: DayType, nights: List<ScoredNight>, zone: ZoneId): Habit? {
    val recent = usable(nights).filter { dayTypeOf(it.night.night) == type }.take(HABIT_NIGHTS)
    if (recent.size < HABIT_MIN_NIGHTS) return null
    fun clock(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalTime()
    return Habit(
        bedtime = circularMedian(recent.map { clock(it.night.startMs) }),
        wakeTime = circularMedian(recent.map { clock(it.night.endMs) }),
    )
}

/** Mean measured time to fall asleep over the last [HABIT_NIGHTS] nights; null with fewer than [HABIT_MIN_NIGHTS]. */
fun measuredLatencyMinutes(nights: List<ScoredNight>): Int? {
    val recent = usable(nights).take(HABIT_NIGHTS)
    if (recent.size < HABIT_MIN_NIGHTS) return null
    return recent.map { (it.score as SleepScoreResult.Scored).breakdown.latencyMinutes }.average().roundToInt()
}

/** Bedtime for five cycles before [wake], latency included. */
fun recommendedBedtime(wake: LocalTime, latencyMinutes: Int, cycleMinutes: Int): LocalTime =
    suggestedBedtimes(wake, latencyMinutes, cycleMinutes, 5).first { it.cycles == 5 }.time
