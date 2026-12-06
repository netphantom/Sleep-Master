package com.essensor.capture.staging

import com.essensor.capture.SleepStageEpoch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val W = 0
private const val L = 1

/** Contiguous epochs from 0: (stage, how many epochs) runs. */
private fun night(vararg runs: Pair<Int, Int>): List<SleepStageEpoch> {
    var index = 0L
    return runs.flatMap { (stage, count) ->
        (0 until count).map {
            SleepStageEpoch(index++ * EPOCH_MS, stage, 0.25f, 0.25f, 0.25f, 0.25f, "test")
        }
    }
}

private fun minutes(epochs: Int) = epochs * EPOCH_MS

class SleepScoreTest {

    @Test
    fun syntheticNightHasTheHandComputedScore() {
        // 8 h: 20 min to fall asleep, one 6 min awakening, 54 min awake at the end.
        // duration 6.667 h -> 0.8333; efficiency 800/960 -> 0.9167; the rest -> 1.
        // (30*0.8333 + 25*0.9167 + 45) / 100 = 92.92 -> 93.
        val result = SleepScore.compute(night(W to 40, L to 400, W to 12, L to 400, W to 108), 0L, minutes(960), ongoing = false)

        assertTrue(result is SleepScoreResult.Scored)
        result as SleepScoreResult.Scored
        assertEquals(93, result.score)
        assertEquals(ScoreBand.EXCELLENT, result.band)
        assertEquals(400.0, result.breakdown.sleepMinutes, 1e-3)
        assertEquals(800.0 / 960.0, result.breakdown.efficiency, 1e-3)
        assertEquals(20.0, result.breakdown.latencyMinutes, 1e-3)
        assertEquals(6.0, result.breakdown.wasoMinutes, 1e-3)
        assertEquals(1, result.breakdown.awakenings)
    }

    @Test
    fun soFarLeavesOutTheDuration() {
        // (25*0.9167 + 45) / 70 = 0.9702 -> 97
        val result = SleepScore.compute(night(W to 40, L to 400, W to 12, L to 400, W to 108), 0L, minutes(960), ongoing = true)

        assertEquals(97, (result as SleepScoreResult.Scored).score)
    }

    @Test
    fun durationEdges() {
        assertEquals(0.0, SleepScore.durationValue(4.0), 1e-9)
        assertEquals(0.0, SleepScore.durationValue(5.0), 1e-9)
        assertEquals(0.5, SleepScore.durationValue(6.0), 1e-9)
        assertEquals(1.0, SleepScore.durationValue(7.0), 1e-9)
        assertEquals(1.0, SleepScore.durationValue(9.0), 1e-9)
        assertEquals(0.75, SleepScore.durationValue(10.0), 1e-9)
        assertEquals(0.5, SleepScore.durationValue(11.0), 1e-9)
        assertEquals(0.5, SleepScore.durationValue(12.0), 1e-9)
    }

    @Test
    fun efficiencyEdges() {
        assertEquals(0.0, SleepScore.efficiencyValue(0.60), 1e-9)
        assertEquals(0.0, SleepScore.efficiencyValue(0.65), 1e-9)
        assertEquals(0.5, SleepScore.efficiencyValue(0.75), 1e-9)
        assertEquals(1.0, SleepScore.efficiencyValue(0.85), 1e-9)
        assertEquals(1.0, SleepScore.efficiencyValue(0.95), 1e-9)
    }

    @Test
    fun latencyEdges() {
        assertEquals(1.0, SleepScore.latencyValue(30.0), 1e-9)
        assertEquals(0.5, SleepScore.latencyValue(45.0), 1e-9)
        assertEquals(0.0, SleepScore.latencyValue(60.0), 1e-9)
        assertEquals(0.0, SleepScore.latencyValue(90.0), 1e-9)
    }

    @Test
    fun wakeAfterSleepOnsetEdges() {
        assertEquals(1.0, SleepScore.wasoValue(20.0), 1e-9)
        assertEquals(0.5, SleepScore.wasoValue(40.0), 1e-9)
        assertEquals(0.0, SleepScore.wasoValue(60.0), 1e-9)
    }

    @Test
    fun awakeningEdges() {
        assertEquals(1.0, SleepScore.awakeningsValue(0), 1e-9)
        assertEquals(1.0, SleepScore.awakeningsValue(1), 1e-9)
        assertEquals(2.0 / 3.0, SleepScore.awakeningsValue(2), 1e-9)
        assertEquals(1.0 / 3.0, SleepScore.awakeningsValue(3), 1e-9)
        assertEquals(0.0, SleepScore.awakeningsValue(4), 1e-9)
    }

    @Test
    fun bands() {
        assertEquals(ScoreBand.EXCELLENT, SleepScore.bandOf(85))
        assertEquals(ScoreBand.GOOD, SleepScore.bandOf(84))
        assertEquals(ScoreBand.GOOD, SleepScore.bandOf(70))
        assertEquals(ScoreBand.FAIR, SleepScore.bandOf(69))
        assertEquals(ScoreBand.FAIR, SleepScore.bandOf(50))
        assertEquals(ScoreBand.POOR, SleepScore.bandOf(49))
    }

    @Test
    fun awakeningsCountOnlyStretchesOfAtLeastFiveMinutes() {
        val result = SleepScore.compute(night(L to 200, W to 9, L to 200, W to 10, L to 200), 0L, minutes(619), ongoing = false)

        result as SleepScoreResult.Scored
        assertEquals(1, result.breakdown.awakenings)
        assertEquals(9.5, result.breakdown.wasoMinutes, 1e-9)
    }

    @Test
    fun latencyCountsFromTheFirstRunOfThreeSleepEpochs() {
        // Two isolated epochs of sleep are not falling asleep.
        val result = SleepScore.compute(night(W to 10, L to 2, W to 10, L to 200), 0L, minutes(222), ongoing = false)

        assertEquals(11.0, (result as SleepScoreResult.Scored).breakdown.latencyMinutes, 1e-9)
    }

    @Test
    fun insufficientDataBelow50Percent() {
        val result = SleepScore.compute(night(L to 200), 0L, 4 * 3_600_000L, ongoing = false)

        assertEquals(SleepScoreResult.InsufficientData, result)
    }

    @Test
    fun insufficientDataBelow60Minutes() {
        val result = SleepScore.compute(night(L to 119), 0L, 3_600_000L, ongoing = false)

        assertEquals(SleepScoreResult.InsufficientData, result)
    }

    @Test
    fun noStagesIsInsufficientData() {
        assertEquals(SleepScoreResult.InsufficientData, SleepScore.compute(emptyList(), 0L, 0L, ongoing = true))
    }

    @Test
    fun soFarWithoutSleepDoesNotDivideByZero() {
        // efficienza 0 -> 0, latenza 75 min -> 0, WASO e risvegli -> 1: 30/70 = 43.
        val result = SleepScore.compute(night(W to 150), 0L, minutes(150), ongoing = true)

        result as SleepScoreResult.Scored
        assertEquals(75.0, result.breakdown.latencyMinutes, 1e-9)
        assertEquals(0.0, result.breakdown.wasoMinutes, 1e-9)
        assertEquals(0, result.breakdown.awakenings)
        assertEquals(0.0, result.breakdown.efficiency, 1e-9)
        assertEquals(43, result.score)
    }

    @Test
    fun closedNightWithoutSleepScores0() {
        // Without falling asleep there is no wake "after sleep onset" to
        // reward: on a closed night WASO and awakenings give no points.
        val result = SleepScore.compute(night(W to 150), 0L, minutes(150), ongoing = false)

        assertEquals(0, (result as SleepScoreResult.Scored).score)
        assertEquals(ScoreBand.POOR, result.band)
    }
}
