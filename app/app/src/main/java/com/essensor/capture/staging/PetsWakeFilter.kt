package com.essensor.capture.staging

import com.essensor.capture.SleepEpochFeature
import com.essensor.capture.SleepStageEpoch
import kotlin.math.abs

/**
 * For a night with pets on the bed: the sensor feels a cat settling as much
 * as the sleeper turning over, and the model, trained without pets, calls
 * that movement wake. A short wake whose movement came with no change in the
 * sleeper's own heart rate or breathing (no arousal) is read as the sleeper's
 * best sleep stage instead. Deliberately conservative: when in doubt, wake.
 * Only `stage` changes; the probabilities stay the model's.
 */
object PetsWakeFilter {
    /** movementIntensityPeak from which an epoch counts as moving (night_report's "still" bound). */
    const val MOVING_PEAK = 1.5
    /** The epochs before a wake run whose mean HR and RR are its baseline (3 min). */
    const val BASELINE_EPOCHS = 6
    const val MAX_HR_DELTA_BPM = 3.0
    const val MAX_RR_DELTA = 1.0
    /** Below this the breathing is not the sleeper's (out of bed, or moving a lot). */
    const val MIN_RR_RELIABLE = 0.5
    /** Below this the heart rate is not the sleeper's either. */
    const val MIN_HR_RELIABLE = 0.5
    /**
     * A wake run this long is a real awakening, pets or not. Measured in
     * time, so missing epochs inside a run (no row) do not split it in two,
     * up to [MAX_JOIN_GAP_MS]: a longer hole (a disconnection) ends the run.
     */
    const val KEEP_WAKE_RUN_EPOCHS = 10

    /** The longest hole between two wake epochs still read as one run (a reconnect, 2 min). */
    const val MAX_JOIN_GAP_MS = 4 * EPOCH_MS

    private const val WAKE = 0

    fun apply(stages: List<SleepStageEpoch>, features: Map<Long, SleepEpochFeature>): List<SleepStageEpoch> {
        val out = stages.toMutableList()
        var i = 0
        while (i < stages.size) {
            if (stages[i].stage != WAKE) {
                i++
                continue
            }
            var end = i
            while (end + 1 < stages.size && stages[end + 1].stage == WAKE &&
                stages[end + 1].epochStartMs - stages[end].epochStartMs <= MAX_JOIN_GAP_MS
            ) end++
            val spanEpochs = (stages[end].epochStartMs - stages[i].epochStartMs) / EPOCH_MS + 1
            if (spanEpochs < KEEP_WAKE_RUN_EPOCHS) {
                val baseline = baselineBefore(stages[i].epochStartMs, features)
                if (baseline != null) {
                    for (k in i..end) {
                        if (isPetMovement(features[stages[k].epochStartMs], baseline)) out[k] = asSleep(stages[k])
                    }
                }
            }
            i = end + 1
        }
        return out
    }

    private data class Baseline(val hr: Double, val rr: Double)

    private fun baselineBefore(startMs: Long, features: Map<Long, SleepEpochFeature>): Baseline? {
        val before = (1..BASELINE_EPOCHS).mapNotNull { features[startMs - it * EPOCH_MS] }
            .filter { isReliable(it) }
        if (before.isEmpty()) return null
        return Baseline(before.map { it.heartRateBpmMean }.average(), before.map { it.respRateBpmMean }.average())
    }

    private fun isPetMovement(f: SleepEpochFeature?, baseline: Baseline): Boolean =
        f != null &&
            f.movementIntensityPeak >= MOVING_PEAK &&
            isReliable(f) &&
            abs(f.heartRateBpmMean - baseline.hr) <= MAX_HR_DELTA_BPM &&
            abs(f.respRateBpmMean - baseline.rr) <= MAX_RR_DELTA

    private fun isReliable(f: SleepEpochFeature): Boolean =
        f.heartRateReliableFraction >= MIN_HR_RELIABLE && f.respRateReliableFraction >= MIN_RR_RELIABLE

    private fun asSleep(s: SleepStageEpoch): SleepStageEpoch {
        val sleep = listOf(1 to s.pLight, 2 to s.pDeep, 3 to s.pRem).maxBy { it.second }.first
        return s.copy(stage = sleep)
    }
}
