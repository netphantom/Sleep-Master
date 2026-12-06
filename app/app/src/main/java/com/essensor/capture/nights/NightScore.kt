package com.essensor.capture.nights

import com.essensor.capture.SleepStageEpoch
import com.essensor.capture.staging.EPOCH_MS
import com.essensor.capture.staging.SleepScore
import com.essensor.capture.staging.SleepScoreResult

/** Marks the awake epochs that stand for time out of bed between two sessions. */
const val GAP_MODEL_VERSION = "gap"

/**
 * The night's stages with one WAKE epoch every 30 s between the end of a
 * session and the start of the next: out of bed counts as awake.
 */
fun stagesWithGapsAsWake(night: SleepNight, stages: List<SleepStageEpoch>): List<SleepStageEpoch> {
    val gaps = ArrayList<SleepStageEpoch>()
    night.sessions.zipWithNext().forEach { (a, b) ->
        var t = a.endMs!!
        while (t + EPOCH_MS <= b.startMs) {
            gaps += SleepStageEpoch(t, 0, 1f, 0f, 0f, 0f, GAP_MODEL_VERSION)
            t += EPOCH_MS
        }
    }
    return (stages + gaps).sortedBy { it.epochStartMs }
}

/**
 * The score of a whole night. Whether there is enough data is judged on the
 * real stages against the time in bed, so the gap epochs cannot make up for
 * a night the model never staged.
 */
fun scoreNight(night: SleepNight, stages: List<SleepStageEpoch>): SleepScoreResult {
    val inBedEpochs = night.sessions.sumOf { it.endMs!! - it.startMs } / EPOCH_MS
    val stagedMinutes = stages.size * EPOCH_MS / 60_000.0
    if (stages.isEmpty() ||
        stages.size < SleepScore.MIN_STAGED_FRACTION * inBedEpochs ||
        stagedMinutes < SleepScore.MIN_STAGED_MINUTES
    ) {
        return SleepScoreResult.InsufficientData
    }
    return SleepScore.compute(stagesWithGapsAsWake(night, stages), night.startMs, night.endMs, ongoing = false)
}

/** A night with its score and its real (gap-free) stages. */
data class ScoredNight(val night: SleepNight, val score: SleepScoreResult, val stages: List<SleepStageEpoch>)

/** The stages to draw for a night: like the score, the time out of bed between sessions is awake. */
fun bandStages(night: ScoredNight): List<SleepStageEpoch> = stagesWithGapsAsWake(night.night, night.stages)
