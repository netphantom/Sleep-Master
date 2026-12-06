package com.essensor.capture.history

import com.essensor.capture.SleepReading
import com.essensor.capture.SleepSession
import com.essensor.capture.notes.ChecklistItem
import com.essensor.capture.notes.PreSleepNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NoteCorrelationTest {

    @Test
    fun `sessionMetricsOf averages only reliable readings and computes movement fraction`() {
        val session = SleepSession(id = 1, startMs = 0L, endMs = 60 * 60_000L) // 60 min
        val readings = listOf(
            SleepReading(0L, 60.0, true, 14.0, true, false),
            SleepReading(1000L, 70.0, false, 16.0, true, true), // HR unreliable, excluded from avgHeartRateBpm
        )
        val metrics = sessionMetricsOf(session, readings)
        assertEquals(60L, metrics.durationMinutes)
        assertEquals(60.0, metrics.avgHeartRateBpm!!, 0.001)
        assertEquals(15.0, metrics.avgRespRateBpm!!, 0.001)
        assertEquals(0.5, metrics.movementFraction!!, 0.001)
    }

    @Test
    fun `sessionMetricsOf returns null metrics when no reading is reliable or present`() {
        val session = SleepSession(id = 1, startMs = 0L, endMs = 60_000L)
        val metrics = sessionMetricsOf(session, emptyList())
        assertNull(metrics.avgHeartRateBpm)
        assertNull(metrics.avgRespRateBpm)
        assertNull(metrics.movementFraction)
    }

    private fun metrics(durationMinutes: Long, hr: Double) =
        SessionMetrics(durationMinutes = durationMinutes, avgHeartRateBpm = hr, avgRespRateBpm = 14.0, movementFraction = 0.1)

    @Test
    fun `correlateNotes returns InsufficientData below the sample threshold`() {
        val day = LocalDate.of(2026, 8, 1)
        val notes = listOf(PreSleepNote(epochDay = day.toEpochDay(), caffeine = true))
        val sessionsByDay = mapOf(day to listOf(metrics(400L, 70.0)))

        val results = correlateNotes(notes, sessionsByDay, minSampleSize = 3)

        assertEquals(ChecklistItem.entries.size, results.size)
        val caffeineResult = results.first { it.item == ChecklistItem.CAFFEINE }
        assertTrue(caffeineResult is ItemCorrelation.InsufficientData)
    }

    @Test
    fun `correlateNotes computes with-without averages once both groups reach the threshold`() {
        val withDays = (1..3).map { LocalDate.of(2026, 8, it) }
        val withoutDays = (11..13).map { LocalDate.of(2026, 8, it) }
        val notes = withDays.map { PreSleepNote(epochDay = it.toEpochDay(), caffeine = true) } +
            withoutDays.map { PreSleepNote(epochDay = it.toEpochDay(), caffeine = false) }
        val sessionsByDay = withDays.associateWith { listOf(metrics(400L, 80.0)) } +
            withoutDays.associateWith { listOf(metrics(500L, 60.0)) }

        val results = correlateNotes(notes, sessionsByDay, minSampleSize = 3)

        val caffeineResult = results.first { it.item == ChecklistItem.CAFFEINE } as ItemCorrelation.Available
        assertEquals(3, caffeineResult.withCount)
        assertEquals(3, caffeineResult.withoutCount)
        assertEquals(400.0, caffeineResult.withAvg.durationMinutes.toDouble(), 0.001)
        assertEquals(500.0, caffeineResult.withoutAvg.durationMinutes.toDouble(), 0.001)
        assertEquals(80.0, caffeineResult.withAvg.avgHeartRateBpm!!, 0.001)
        assertEquals(60.0, caffeineResult.withoutAvg.avgHeartRateBpm!!, 0.001)
    }

    @Test
    fun `correlateNotes ignores notes with no session that day and sessions with no note`() {
        val notedNoSession = LocalDate.of(2026, 8, 1)
        val sessionNoNote = LocalDate.of(2026, 8, 2)
        val notes = listOf(PreSleepNote(epochDay = notedNoSession.toEpochDay(), stress = true))
        val sessionsByDay = mapOf(sessionNoNote to listOf(metrics(400L, 70.0)))

        val results = correlateNotes(notes, sessionsByDay, minSampleSize = 3)

        val stressResult = results.first { it.item == ChecklistItem.STRESS }
        assertTrue(stressResult is ItemCorrelation.InsufficientData)
    }

    @Test
    fun `correlateNotes averages multiple same-day sessions into one night before grouping`() {
        val withDays = (1..3).map { LocalDate.of(2026, 8, it) }
        val withoutDays = (11..13).map { LocalDate.of(2026, 8, it) }
        val notes = withDays.map { PreSleepNote(epochDay = it.toEpochDay(), exercise = true) } +
            withoutDays.map { PreSleepNote(epochDay = it.toEpochDay(), exercise = false) }
        // First "with" day has two sessions (a nap + the main session) that average to 400.
        val sessionsByDay = withDays.mapIndexed { index, day ->
            day to if (index == 0) listOf(metrics(300L, 80.0), metrics(500L, 80.0)) else listOf(metrics(400L, 80.0))
        }.toMap() + withoutDays.associateWith { listOf(metrics(500L, 60.0)) }

        val results = correlateNotes(notes, sessionsByDay, minSampleSize = 3)

        val exerciseResult = results.first { it.item == ChecklistItem.EXERCISE } as ItemCorrelation.Available
        assertEquals(400.0, exerciseResult.withAvg.durationMinutes.toDouble(), 0.001)
    }

    private val zone = java.time.ZoneOffset.UTC

    /** A one-session night on [day] with [score] (null = InsufficientData). */
    private fun night(day: LocalDate, score: Int?): com.essensor.capture.nights.ScoredNight {
        val start = day.atTime(23, 0).toInstant(zone).toEpochMilli()
        val session = SleepSession(id = day.toEpochDay(), startMs = start, endMs = start + 8 * 3_600_000L)
        val result = if (score == null) {
            com.essensor.capture.staging.SleepScoreResult.InsufficientData
        } else {
            com.essensor.capture.staging.SleepScoreResult.Scored(
                score,
                com.essensor.capture.staging.ScoreBand.GOOD,
                com.essensor.capture.staging.ScoreBreakdown(420.0, 0.9, 10.0, 15.0, 1),
            )
        }
        return com.essensor.capture.nights.ScoredNight(com.essensor.capture.nights.SleepNight(day, listOf(session)), result, emptyList())
    }

    @Test
    fun `scoreEffects measures each note on the night score and sorts by effect`() {
        val base = LocalDate.of(2026, 11, 1)
        val days = (0L until 9L).map { base.plusDays(it) }
        // Exercise: 3 nights with at 85, 3 without at 78. Alcohol: only 2 nights with.
        val notes = days.take(6).mapIndexed { i, d ->
            PreSleepNote(epochDay = d.toEpochDay(), exercise = i < 3, alcohol = i in 3..4)
        } + PreSleepNote(epochDay = days[6].toEpochDay(), exercise = true)
        val nights = days.take(6).mapIndexed { i, d -> night(d, if (i < 3) 85 else 78) } +
            night(days[6], null) // InsufficientData: left out
        val effects = scoreEffects(notes, nights)

        assertEquals(ChecklistItem.entries.size, effects.size)
        val first = effects.first()!!
        assertEquals(ChecklistItem.EXERCISE, first.item)
        assertEquals(3, first.withCount)
        assertEquals(3, first.withoutCount)
        assertEquals(7.0, first.delta, 1e-9)
        // Alcohol has only 2 nights with: below the threshold, so null, after every measured one.
        val firstNull = effects.indexOfFirst { it == null }
        assertTrue(firstNull >= 0)
        assertTrue(effects.drop(firstNull).all { it == null })
        assertTrue(effects.filterNotNull().none { it.item == ChecklistItem.ALCOHOL })
        assertEquals(first, strongestEffect(effects))
    }

    @Test
    fun `strongestEffect is null when nothing reaches the threshold`() {
        assertNull(strongestEffect(scoreEffects(emptyList(), emptyList())))
    }

    @Test
    fun `an effect that rounds to zero points reads as the same, not as 0 higher`() {
        assertEquals(EffectDirection.SAME, effectDirection(0.4))
        assertEquals(EffectDirection.SAME, effectDirection(-0.49))
        assertEquals(EffectDirection.HIGHER, effectDirection(0.6))
        assertEquals(EffectDirection.LOWER, effectDirection(-3.0))
    }
}

class InSentenceTest {
    @Test
    fun `a note's name is lowercased inside a sentence, except German nouns`() {
        org.junit.Assert.assertEquals("caffeina", inSentence("Caffeina", java.util.Locale.ITALIAN))
        org.junit.Assert.assertEquals("Koffein", inSentence("Koffein", java.util.Locale.GERMAN))
    }
}
