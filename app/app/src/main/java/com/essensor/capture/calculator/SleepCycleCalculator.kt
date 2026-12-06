package com.essensor.capture.calculator

import java.time.LocalTime

enum class TimeFormat { AUTO, H12, H24 }

data class SleepCycleSuggestion(
    val time: LocalTime,
    val cycles: Int,
    val totalSleepMinutes: Int,
)

fun suggestedBedtimes(
    wakeTime: LocalTime,
    fallAsleepMinutes: Int,
    cycleMinutes: Int,
    cycleCount: Int,
): List<SleepCycleSuggestion> =
    (cycleCount downTo 1).map { cycles ->
        val totalSleepMinutes = cycles * cycleMinutes
        SleepCycleSuggestion(
            time = wakeTime.minusMinutes((fallAsleepMinutes + totalSleepMinutes).toLong()),
            cycles = cycles,
            totalSleepMinutes = totalSleepMinutes,
        )
    }

fun suggestedWakeTimes(
    sleepNow: LocalTime,
    fallAsleepMinutes: Int,
    cycleMinutes: Int,
    cycleCount: Int,
): List<SleepCycleSuggestion> =
    (1..cycleCount).map { cycles ->
        val totalSleepMinutes = cycles * cycleMinutes
        SleepCycleSuggestion(
            time = sleepNow.plusMinutes((fallAsleepMinutes + totalSleepMinutes).toLong()),
            cycles = cycles,
            totalSleepMinutes = totalSleepMinutes,
        )
    }

fun formatTime(time: LocalTime, format: TimeFormat, systemIs24Hour: Boolean, amLabel: String, pmLabel: String): String {
    val use24Hour = when (format) {
        TimeFormat.AUTO -> systemIs24Hour
        TimeFormat.H12 -> false
        TimeFormat.H24 -> true
    }
    return if (use24Hour) {
        "%02d:%02d".format(time.hour, time.minute)
    } else {
        val hour12 = when (val h = time.hour % 12) {
            0 -> 12
            else -> h
        }
        val suffix = if (time.hour < 12) amLabel else pmLabel
        "%d:%02d %s".format(hour12, time.minute, suffix)
    }
}

enum class Highlight { BEST, GOOD, NONE }

/** 5 cycles is the recommended result (the star), 6 the other good one. */
fun highlightedCycles(cycles: Int): Highlight = when (cycles) {
    5 -> Highlight.BEST
    6 -> Highlight.GOOD
    else -> Highlight.NONE
}
