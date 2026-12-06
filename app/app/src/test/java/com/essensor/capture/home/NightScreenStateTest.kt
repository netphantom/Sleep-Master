package com.essensor.capture.home

import com.essensor.capture.SleepSession
import com.essensor.capture.nights.DayType
import com.essensor.capture.nights.Habit
import com.essensor.capture.nights.SleepNight
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class NightScreenStateTest {
    private val zone = ZoneId.of("Europe/Rome")
    private fun at(text: String): Long = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    // Wednesday 2 → Thursday 3 December 2026: weekday nights.
    private val lastNight = SleepNight(LocalDate.of(2026, 12, 2), listOf(SleepSession(1, at("2026-12-02T23:30"), at("2026-12-03T07:30"))))
    private val usual = mapOf(
        DayType.WEEKDAY to Habit(LocalTime.of(23, 30), LocalTime.of(7, 30)),
        DayType.WEEKEND to Habit(LocalTime.of(0, 30), LocalTime.of(9, 0)),
    )

    @Test
    fun `an open session means in bed, however old`() {
        val open = SleepSession(2, at("2026-12-02T20:00"), null)
        assertEquals(NightMode.InBed(open.startMs), nightMode(at("2026-12-04T02:00"), open, lastNight, usual, zone))
    }

    @Test
    fun `the morning after an early night is after sleep, not before sleep`() {
        // In bed at 20:00, before the 20:30 opening of that evening's window, up at 04:00.
        val early = SleepNight(LocalDate.of(2026, 12, 1), listOf(SleepSession(1, at("2026-12-01T20:00"), at("2026-12-02T04:00"))))
        assertEquals(NightMode.AfterSleep(early), nightMode(at("2026-12-02T05:00"), null, early, usual, zone))
    }

    @Test
    fun `before sleep carries the habit of that kind of day, wake time included`() {
        // Same bedtime on both kinds of day, a later wake-up at the weekend.
        val same = mapOf(
            DayType.WEEKDAY to Habit(LocalTime.of(23, 30), LocalTime.of(7, 0)),
            DayType.WEEKEND to Habit(LocalTime.of(23, 30), LocalTime.of(9, 30)),
        )
        // Friday 4 December 2026 at 21:00: tonight is a weekend night.
        val thursday = SleepNight(LocalDate.of(2026, 12, 3), listOf(SleepSession(1, at("2026-12-03T23:30"), at("2026-12-04T07:00"))))
        assertEquals(NightMode.BeforeSleep(same.getValue(DayType.WEEKEND)), nightMode(at("2026-12-04T21:00"), null, thursday, same, zone))
    }

    @Test
    fun `three hours before the usual bedtime it is before sleep`() {
        assertEquals(NightMode.BeforeSleep(Habit(LocalTime.of(23, 30), LocalTime.of(7, 30))), nightMode(at("2026-12-03T21:00"), null, lastNight, usual, zone))
    }

    @Test
    fun `earlier in the evening it is still after sleep`() {
        assertEquals(NightMode.AfterSleep(lastNight), nightMode(at("2026-12-03T20:00"), null, lastNight, usual, zone))
    }

    @Test
    fun `right after waking it is after sleep, not before the next`() {
        assertEquals(NightMode.AfterSleep(lastNight), nightMode(at("2026-12-03T08:00"), null, lastNight, usual, zone))
    }

    @Test
    fun `a night worker sleeping at eight is before sleep at six`() {
        val worker = mapOf(DayType.WEEKDAY to Habit(LocalTime.of(8, 0), LocalTime.of(15, 0)))
        val dayNight = SleepNight(LocalDate.of(2026, 12, 1), listOf(SleepSession(1, at("2026-12-02T08:00"), at("2026-12-02T15:00"))))
        assertEquals(NightMode.BeforeSleep(Habit(LocalTime.of(8, 0), LocalTime.of(15, 0))), nightMode(at("2026-12-03T06:00"), null, dayNight, worker, zone))
    }

    @Test
    fun `without habits it is before sleep twelve hours after waking`() {
        assertEquals(NightMode.BeforeSleep(null), nightMode(at("2026-12-03T19:31"), null, lastNight, emptyMap(), zone))
    }

    @Test
    fun `without habits it is after sleep a few hours after waking`() {
        assertEquals(NightMode.AfterSleep(lastNight), nightMode(at("2026-12-03T12:30"), null, lastNight, emptyMap(), zone))
    }

    @Test
    fun `an old night is never shown as the last one`() {
        // Friday 4 at 13:00: 29.5 h after waking, outside the weekend window (00:30 − 3 h).
        assertEquals(NightMode.AfterSleep(null), nightMode(at("2026-12-04T13:00"), null, lastNight, usual, zone))
    }

    @Test
    fun `no night ever is empty`() {
        assertEquals(NightMode.Empty, nightMode(at("2026-12-03T21:00"), null, null, emptyMap(), zone))
    }
}

class TonightNoteReloadTest {
    @Test
    fun `the held note is not re-read over a tap that is still being saved`() {
        val held = com.essensor.capture.notes.PreSleepNote(epochDay = 20_000, caffeine = true)
        org.junit.Assert.assertFalse(shouldReloadTonightNote(held, 20_000, loaded = true))
    }

    @Test
    fun `a new evening or a first load reads the note`() {
        val held = com.essensor.capture.notes.PreSleepNote(epochDay = 20_000)
        org.junit.Assert.assertTrue(shouldReloadTonightNote(held, 20_001, loaded = true))
        org.junit.Assert.assertTrue(shouldReloadTonightNote(null, 20_000, loaded = false))
    }
}

class TonightNotesTest {
    private val d4 = java.time.LocalDate.of(2026, 12, 4)

    @Test
    fun `after noon the last sleep is last night's, so tonight's notes are open`() {
        org.junit.Assert.assertTrue(showsTonightNotes(lastSleepNight = d4, tonight = d4.plusDays(1)))
    }

    @Test
    fun `in the morning tonight is still the night just slept, no notes yet`() {
        org.junit.Assert.assertFalse(showsTonightNotes(lastSleepNight = d4, tonight = d4))
    }

    @Test
    fun `without a recent sleep the notes are open`() {
        org.junit.Assert.assertTrue(showsTonightNotes(lastSleepNight = null, tonight = d4))
    }
}
