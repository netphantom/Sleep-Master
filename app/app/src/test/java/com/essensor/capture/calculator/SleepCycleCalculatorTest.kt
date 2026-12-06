package com.essensor.capture.calculator

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

class SleepCycleCalculatorTest {

    @Test
    fun `suggestedBedtimes with default params matches expected cycle times`() {
        val result = suggestedBedtimes(
            wakeTime = LocalTime.of(8, 0),
            fallAsleepMinutes = 15,
            cycleMinutes = 90,
            cycleCount = 6,
        )
        val expected = listOf(
            SleepCycleSuggestion(LocalTime.of(22, 45), cycles = 6, totalSleepMinutes = 540),
            SleepCycleSuggestion(LocalTime.of(0, 15), cycles = 5, totalSleepMinutes = 450),
            SleepCycleSuggestion(LocalTime.of(1, 45), cycles = 4, totalSleepMinutes = 360),
            SleepCycleSuggestion(LocalTime.of(3, 15), cycles = 3, totalSleepMinutes = 270),
            SleepCycleSuggestion(LocalTime.of(4, 45), cycles = 2, totalSleepMinutes = 180),
            SleepCycleSuggestion(LocalTime.of(6, 15), cycles = 1, totalSleepMinutes = 90),
        )
        assertEquals(expected, result)
    }

    @Test
    fun `suggestedWakeTimes with default params matches expected cycle times`() {
        val result = suggestedWakeTimes(
            sleepNow = LocalTime.of(23, 0),
            fallAsleepMinutes = 15,
            cycleMinutes = 90,
            cycleCount = 6,
        )
        val expected = listOf(
            SleepCycleSuggestion(LocalTime.of(0, 45), cycles = 1, totalSleepMinutes = 90),
            SleepCycleSuggestion(LocalTime.of(2, 15), cycles = 2, totalSleepMinutes = 180),
            SleepCycleSuggestion(LocalTime.of(3, 45), cycles = 3, totalSleepMinutes = 270),
            SleepCycleSuggestion(LocalTime.of(5, 15), cycles = 4, totalSleepMinutes = 360),
            SleepCycleSuggestion(LocalTime.of(6, 45), cycles = 5, totalSleepMinutes = 450),
            SleepCycleSuggestion(LocalTime.of(8, 15), cycles = 6, totalSleepMinutes = 540),
        )
        assertEquals(expected, result)
    }

    @Test
    fun `suggestedBedtimes wraps across midnight correctly`() {
        val result = suggestedBedtimes(
            wakeTime = LocalTime.of(0, 30),
            fallAsleepMinutes = 15,
            cycleMinutes = 90,
            cycleCount = 1,
        )
        assertEquals(listOf(SleepCycleSuggestion(LocalTime.of(22, 45), cycles = 1, totalSleepMinutes = 90)), result)
    }

    @Test
    fun `suggestedWakeTimes wraps across midnight correctly`() {
        val result = suggestedWakeTimes(
            sleepNow = LocalTime.of(23, 30),
            fallAsleepMinutes = 15,
            cycleMinutes = 90,
            cycleCount = 1,
        )
        assertEquals(listOf(SleepCycleSuggestion(LocalTime.of(1, 15), cycles = 1, totalSleepMinutes = 90)), result)
    }

    @Test
    fun `suggestedBedtimes with custom parameters`() {
        val result = suggestedBedtimes(
            wakeTime = LocalTime.of(7, 0),
            fallAsleepMinutes = 20,
            cycleMinutes = 100,
            cycleCount = 3,
        )
        val expected = listOf(
            SleepCycleSuggestion(LocalTime.of(1, 40), cycles = 3, totalSleepMinutes = 300),
            SleepCycleSuggestion(LocalTime.of(3, 20), cycles = 2, totalSleepMinutes = 200),
            SleepCycleSuggestion(LocalTime.of(5, 0), cycles = 1, totalSleepMinutes = 100),
        )
        assertEquals(expected, result)
    }

    @Test
    fun `formatTime with AUTO follows systemIs24Hour`() {
        assertEquals("22:45", formatTime(LocalTime.of(22, 45), TimeFormat.AUTO, systemIs24Hour = true, amLabel = "AM", pmLabel = "PM"))
        assertEquals("10:45 PM", formatTime(LocalTime.of(22, 45), TimeFormat.AUTO, systemIs24Hour = false, amLabel = "AM", pmLabel = "PM"))
    }

    @Test
    fun `formatTime with H24 always uses 24-hour regardless of system setting`() {
        assertEquals("22:45", formatTime(LocalTime.of(22, 45), TimeFormat.H24, systemIs24Hour = false, amLabel = "AM", pmLabel = "PM"))
    }

    @Test
    fun `formatTime with H12 always uses 12-hour regardless of system setting`() {
        assertEquals("10:45 PM", formatTime(LocalTime.of(22, 45), TimeFormat.H12, systemIs24Hour = true, amLabel = "AM", pmLabel = "PM"))
    }

    @Test
    fun `formatTime H12 handles midnight and noon boundaries`() {
        assertEquals("12:00 AM", formatTime(LocalTime.of(0, 0), TimeFormat.H12, systemIs24Hour = false, amLabel = "AM", pmLabel = "PM"))
        assertEquals("12:00 PM", formatTime(LocalTime.of(12, 0), TimeFormat.H12, systemIs24Hour = false, amLabel = "AM", pmLabel = "PM"))
    }

    @Test
    fun `highlightedCycles stars 5 cycles and marks 6 as good`() {
        assertEquals(Highlight.BEST, highlightedCycles(5))
        assertEquals(Highlight.GOOD, highlightedCycles(6))
        assertEquals(Highlight.NONE, highlightedCycles(4))
    }
}

class DefaultWakeTimeTest {
    @Test
    fun `the habitual wake-up is the starting point`() {
        val habit = com.essensor.capture.nights.Habit(java.time.LocalTime.of(23, 30), java.time.LocalTime.of(7, 10))
        org.junit.Assert.assertEquals(java.time.LocalTime.of(7, 10), defaultWakeTime(habit, java.time.LocalTime.of(20, 31)))
    }

    @Test
    fun `without a habit, a full night from now on the hour`() {
        org.junit.Assert.assertEquals(java.time.LocalTime.of(4, 0), defaultWakeTime(null, java.time.LocalTime.of(20, 31)))
    }
}
