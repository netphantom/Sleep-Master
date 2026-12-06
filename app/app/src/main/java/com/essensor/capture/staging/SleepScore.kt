package com.essensor.capture.staging

import com.essensor.capture.SleepStageEpoch
import kotlin.math.roundToInt

enum class ScoreBand { EXCELLENT, GOOD, FAIR, POOR }

/** The raw values behind a score, for the UI to show. */
data class ScoreBreakdown(
    val sleepMinutes: Double,
    /** Sleep epochs over staged epochs, 0..1. */
    val efficiency: Double,
    val latencyMinutes: Double,
    val wasoMinutes: Double,
    val awakenings: Int,
)

sealed interface SleepScoreResult {
    data class Scored(val score: Int, val band: ScoreBand, val breakdown: ScoreBreakdown) : SleepScoreResult

    /** Too little of the session has a stage to judge it: explicitly no score, not 0. */
    data object InsufficientData : SleepScoreResult
}

/**
 * A 0-100 score of a night (or of the night so far) from wake vs sleep only:
 * LIGHT, DEEP and REM all count as sleep, because DEEP and REM are where the
 * model is weakest.
 *
 * The "good" thresholds are the NSF consensus: Ohayon et al., Sleep Health
 * 2017 (efficiency, latency, WASO, awakenings) and Hirshkowitz et al., Sleep
 * Health 2015 (duration). The literature gives thresholds, not weights: the
 * weights, the bands and the "0" ends of each ramp are design choices.
 */
object SleepScore {
    const val WEIGHT_DURATION = 30.0
    const val WEIGHT_EFFICIENCY = 25.0
    const val WEIGHT_LATENCY = 15.0
    const val WEIGHT_WASO = 15.0
    const val WEIGHT_AWAKENINGS = 15.0

    const val BAND_EXCELLENT = 85
    const val BAND_GOOD = 70
    const val BAND_FAIR = 50

    /** Below this share of the session's epochs with a stage, no score. */
    const val MIN_STAGED_FRACTION = 0.5
    const val MIN_STAGED_MINUTES = 60.0

    /** Two staged epochs are consecutive if their starts are at most this far apart. */
    const val CONSECUTIVE_MAX_GAP_MS = 45_000L
    const val SLEEP_ONSET_EPOCHS = 3

    /** A wake stretch counts as an awakening from 5 minutes (10 epochs). */
    const val AWAKENING_MIN_EPOCHS = 10

    private const val WAKE = 0
    private const val EPOCH_MINUTES = EPOCH_MS / 60_000.0

    fun compute(stages: List<SleepStageEpoch>, sessionStartMs: Long, sessionEndMs: Long, ongoing: Boolean): SleepScoreResult {
        val sessionEpochs = (sessionEndMs - sessionStartMs) / EPOCH_MS
        if (stages.isEmpty() ||
            stages.size < MIN_STAGED_FRACTION * sessionEpochs ||
            stages.size * EPOCH_MINUTES < MIN_STAGED_MINUTES
        ) {
            return SleepScoreResult.InsufficientData
        }
        val epochs = stages.sortedBy { it.epochStartMs }
        val sleepEpochs = epochs.count { it.stage != WAKE }
        val efficiency = sleepEpochs.toDouble() / epochs.size

        val onset = sleepOnsetIndex(epochs)
        val breakdown = if (onset == null) {
            val lastEnd = epochs.last().epochStartMs + EPOCH_MS
            ScoreBreakdown(sleepEpochs * EPOCH_MINUTES, efficiency, (lastEnd - sessionStartMs) / 60_000.0, 0.0, 0)
        } else {
            val lastSleep = epochs.indexOfLast { it.stage != WAKE }
            val between = epochs.subList(onset, lastSleep + 1)
            ScoreBreakdown(
                sleepMinutes = sleepEpochs * EPOCH_MINUTES,
                efficiency = efficiency,
                latencyMinutes = (epochs[onset].epochStartMs - sessionStartMs) / 60_000.0,
                wasoMinutes = between.count { it.stage == WAKE } * EPOCH_MINUTES,
                awakenings = countAwakenings(between),
            )
        }

        val durationWeight = if (ongoing) 0.0 else WEIGHT_DURATION
        // A finished night that never fell asleep earns nothing for having "no"
        // waking after sleep onset; a night still going may simply not be there yet.
        val creditAfterOnset = onset != null || ongoing
        val weighted = durationWeight * durationValue(breakdown.sleepMinutes / 60.0) +
            WEIGHT_EFFICIENCY * efficiencyValue(breakdown.efficiency) +
            WEIGHT_LATENCY * latencyValue(breakdown.latencyMinutes) +
            (if (creditAfterOnset) WEIGHT_WASO * wasoValue(breakdown.wasoMinutes) else 0.0) +
            (if (creditAfterOnset) WEIGHT_AWAKENINGS * awakeningsValue(breakdown.awakenings) else 0.0)
        val totalWeight = durationWeight + WEIGHT_EFFICIENCY + WEIGHT_LATENCY + WEIGHT_WASO + WEIGHT_AWAKENINGS
        val score = (100.0 * weighted / totalWeight).roundToInt()
        return SleepScoreResult.Scored(score, bandOf(score), breakdown)
    }

    /** 7-9 h is good; down to 0 at 5 h, and down to 0.5 at 11 h on the long side. */
    internal fun durationValue(hours: Double): Double = when {
        hours <= 5.0 -> 0.0
        hours < 7.0 -> ramp(hours, 5.0, 7.0)
        hours <= 9.0 -> 1.0
        hours < 11.0 -> 1.0 - 0.5 * ramp(hours, 9.0, 11.0)
        else -> 0.5
    }

    internal fun efficiencyValue(efficiency: Double): Double = ramp(efficiency, 0.65, 0.85)

    internal fun latencyValue(minutes: Double): Double = 1.0 - ramp(minutes, 30.0, 60.0)

    internal fun wasoValue(minutes: Double): Double = 1.0 - ramp(minutes, 20.0, 60.0)

    internal fun awakeningsValue(count: Int): Double = 1.0 - ramp(count.toDouble(), 1.0, 4.0)

    internal fun bandOf(score: Int): ScoreBand = when {
        score >= BAND_EXCELLENT -> ScoreBand.EXCELLENT
        score >= BAND_GOOD -> ScoreBand.GOOD
        score >= BAND_FAIR -> ScoreBand.FAIR
        else -> ScoreBand.POOR
    }

    /** 0 at or below [from], 1 at or above [to], linear in between. */
    private fun ramp(value: Double, from: Double, to: Double): Double =
        ((value - from) / (to - from)).coerceIn(0.0, 1.0)

    private fun consecutive(previous: SleepStageEpoch, next: SleepStageEpoch) =
        next.epochStartMs - previous.epochStartMs <= CONSECUTIVE_MAX_GAP_MS

    /** Index of the first of [SLEEP_ONSET_EPOCHS] consecutive sleep epochs, or null. */
    private fun sleepOnsetIndex(epochs: List<SleepStageEpoch>): Int? {
        var runStart = -1
        for (i in epochs.indices) {
            val continues = i > 0 && runStart >= 0 && consecutive(epochs[i - 1], epochs[i])
            when {
                epochs[i].stage == WAKE -> runStart = -1
                !continues -> runStart = i
            }
            if (runStart >= 0 && i - runStart + 1 >= SLEEP_ONSET_EPOCHS) return runStart
        }
        return null
    }

    private fun countAwakenings(epochs: List<SleepStageEpoch>): Int {
        var count = 0
        var run = 0
        for (i in epochs.indices) {
            run = when {
                epochs[i].stage != WAKE -> 0
                run > 0 && consecutive(epochs[i - 1], epochs[i]) -> run + 1
                else -> 1
            }
            if (run == AWAKENING_MIN_EPOCHS) count++
        }
        return count
    }
}
