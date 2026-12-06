package com.essensor.capture.nights

import com.essensor.capture.SleepSession
import com.essensor.capture.SleepStageEpoch
import com.essensor.capture.staging.SleepScoreResult
import com.essensor.capture.ui.components.BandKind
import com.essensor.capture.ui.components.sleepWakeSegments
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class NightBandTest {
    @Test
    fun `the time out of bed between two sessions is awake on the band, as in the score`() {
        val h = 3_600_000L
        val start = 1_800_000_000_000L
        val a = SleepSession(1, start, start + 3 * h)
        val b = SleepSession(2, start + 4 * h, start + 8 * h)
        val stages = (listOf(a, b)).flatMap { s ->
            (s.startMs until s.endMs!! step 30_000L).map { SleepStageEpoch(it, 1, 0f, 1f, 0f, 0f, "t") }
        }
        val night = ScoredNight(SleepNight(LocalDate.of(2027, 1, 14), listOf(a, b)), SleepScoreResult.InsufficientData, stages)
        val segments = sleepWakeSegments(bandStages(night), night.night.startMs, night.night.endMs)
        val gap = segments.single { it.kind != BandKind.SLEEP }
        assertEquals(BandKind.WAKE, gap.kind)
        assertEquals(3f / 8f, gap.startFraction, 1e-3f)
        assertEquals(4f / 8f, gap.endFraction, 1e-3f)
    }
}
