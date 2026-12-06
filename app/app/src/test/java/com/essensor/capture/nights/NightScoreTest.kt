package com.essensor.capture.nights

import com.essensor.capture.SleepSession
import com.essensor.capture.SleepStageEpoch
import com.essensor.capture.staging.SleepScoreResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

class NightScoreTest {
    private fun at(text: String): Long = LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun sleepEpochs(from: Long, to: Long): List<SleepStageEpoch> =
        (from until to step 30_000L).map { SleepStageEpoch(it, 1, 0f, 1f, 0f, 0f, "m") }

    private val first = SleepSession(1, at("2026-12-04T23:00"), at("2026-12-05T02:00"))
    private val second = SleepSession(2, at("2026-12-05T02:30"), at("2026-12-05T07:00"))
    private val night = SleepNight(LocalDate.of(2026, 12, 4), listOf(first, second))
    private val stages = sleepEpochs(first.startMs, first.endMs!!) + sleepEpochs(second.startMs, second.endMs!!)

    @Test
    fun `the gap between sessions becomes awake epochs`() {
        val all = stagesWithGapsAsWake(night, stages)
        val gap = all.filter { it.epochStartMs >= first.endMs!! && it.epochStartMs < second.startMs }
        assertEquals(60, gap.size)
        assertTrue(gap.all { it.stage == 0 })
        assertEquals(stages.size + 60, all.size)
    }

    @Test
    fun `the gap counts as waking after sleep onset`() {
        val result = scoreNight(night, stages) as SleepScoreResult.Scored
        assertEquals(30.0, result.breakdown.wasoMinutes, 1e-9)
        assertEquals(1, result.breakdown.awakenings)
    }

    @Test
    fun `a night without stages has no score`() {
        assertEquals(SleepScoreResult.InsufficientData, scoreNight(night, emptyList()))
    }
}
