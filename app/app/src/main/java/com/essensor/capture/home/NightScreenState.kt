package com.essensor.capture.home

import com.essensor.capture.SleepSession
import com.essensor.capture.nightOf
import com.essensor.capture.nights.DayType
import com.essensor.capture.nights.Habit
import com.essensor.capture.nights.SleepNight
import com.essensor.capture.nights.dayTypeOf
import java.time.Instant
import java.time.ZoneId

/** Which of the three states the first tab shows. */
sealed interface NightMode {
    data class InBed(val sessionStartMs: Long) : NightMode

    /** [habit] is the usual bedtime and wake-up of tonight's kind of day, null without habits yet. */
    data class BeforeSleep(val habit: Habit?) : NightMode

    /** [night] is the last main sleep if it ended less than 24 h ago, otherwise null. */
    data class AfterSleep(val night: SleepNight?) : NightMode

    data object Empty : NightMode
}

const val BEFORE_SLEEP_LEAD_MS = 3 * 3_600_000L
const val BEFORE_SLEEP_TAIL_MS = 12 * 3_600_000L
const val NO_HABIT_BEFORE_SLEEP_AFTER_MS = 12 * 3_600_000L
const val LAST_SLEEP_SHOWN_MS = 24 * 3_600_000L

/**
 * No fixed clock hours: "before sleep" opens 3 h before the usual bedtime of
 * that kind of day and closes when a session opens or 12 h after that
 * bedtime; without a habit it opens 12 h after the last main sleep ended.
 */
fun nightMode(
    nowMs: Long,
    ongoing: SleepSession?,
    lastNight: SleepNight?,
    habits: Map<DayType, Habit>,
    zone: ZoneId,
): NightMode {
    if (ongoing != null) return NightMode.InBed(ongoing.startMs)
    if (lastNight == null) return NightMode.Empty

    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    if (habits.containsKey(dayTypeOf(nightOf(nowMs, zone)))) {
        for (offset in -1L..1L) {
            for ((type, habit) in habits) {
                val bedMs = today.plusDays(offset).atTime(habit.bedtime).atZone(zone).toInstant().toEpochMilli()
                if (dayTypeOf(nightOf(bedMs, zone)) != type) continue
                val opens = bedMs - BEFORE_SLEEP_LEAD_MS
                val inWindow = nowMs >= opens && nowMs < bedMs + BEFORE_SLEEP_TAIL_MS
                // A sleep that reached into the window (started in it, or went to bed early) used it up.
                if (inWindow && lastNight.endMs < opens) return NightMode.BeforeSleep(habit)
            }
        }
    } else if (nowMs >= lastNight.endMs + NO_HABIT_BEFORE_SLEEP_AFTER_MS) {
        return NightMode.BeforeSleep(null)
    }
    return NightMode.AfterSleep(if (nowMs - lastNight.endMs < LAST_SLEEP_SHOWN_MS) lastNight else null)
}

/**
 * After a sleep, tonight's notes show once the day of the night has moved on
 * past the one just slept (from noon, `nightOf`), or with no recent sleep.
 */
fun showsTonightNotes(lastSleepNight: java.time.LocalDate?, tonight: java.time.LocalDate): Boolean =
    lastSleepNight == null || tonight.isAfter(lastSleepNight)
