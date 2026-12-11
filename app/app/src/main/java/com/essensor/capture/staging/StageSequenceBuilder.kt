package com.essensor.capture.staging

import com.essensor.capture.HrvValues
import com.essensor.capture.SleepEpochFeature
import kotlin.math.abs

const val EPOCH_MS = 30_000L

/**
 * The model learns HRV from the 270 s window centred on the epoch, while the
 * device stores the window ending with it: the centred version of epoch t is
 * the row 4 epochs later (ml: HRV_WINDOW_CENTRE_OFFSET_EPOCHS).
 */
const val HRV_CENTRE_OFFSET_EPOCHS = 4

/**
 * In training the rows of a night are contiguous, so "4 rows later" and
 * "120 s later" are the same thing. On the phone a disconnection or a service
 * restart leaves holes; the row 4 positions later only stands in for the
 * centred window if it really is ~120 s later.
 */
const val HRV_ALIGN_TOLERANCE_MS = 15_000L

private val BASE: Map<String, (SleepEpochFeature) -> Double?> = mapOf(
    "heartRateBpmMean" to { it.heartRateBpmMean },
    "heartRateVariabilityMsMean" to { it.heartRateVariabilityMsMean },
    "heartRateReliableFraction" to { it.heartRateReliableFraction },
    "respRateBpmMean" to { it.respRateBpmMean },
    "respRateVariabilityMsMean" to { it.respRateVariabilityMsMean },
    "respRateReliableFraction" to { it.respRateReliableFraction },
    "movementIntensityPeak" to { it.movementIntensityPeak },
    "subSampleCount" to { it.subSampleCount.toDouble() },
)

private val HRV: Map<String, (SleepEpochFeature) -> Double?> =
    HrvValues.COLUMNS.zip(HrvValues.GETTERS).associate { (column, get) -> column to { epoch: SleepEpochFeature -> epoch.hrv?.let(get) } }

/** The 0/1 input saying whether the epoch's centred HRV window was usable. */
const val HRV_PRESENT_FEATURE = "hrvPresent"

/** Every feature name this app can compute; the asset's order picks from these. */
internal val FEATURE_READERS: Set<String> = BASE.keys + HRV.keys + HRV_PRESENT_FEATURE

/** A model input column: the 8 base columns from [base], the 20 HRV ones from [hrv]. */
fun featureValue(name: String, base: SleepEpochFeature, hrv: SleepEpochFeature): Double {
    val value = BASE[name]?.invoke(base)
        ?: HRV[name]?.invoke(hrv)
        ?: throw IllegalArgumentException("feature $name unknown or missing at ${hrv.epochStartMs}")
    return value
}

data class StageSequence(val epochStartMs: List<Long>, val inputs: List<FloatArray>)

object StageSequenceBuilder {
    /**
     * The model's input sequence for a session, built the way ml/train.py
     * builds a night: every epoch, with the HRV of the row 4 epochs later
     * (the centred window) when that row is there, ~120 s later and usable;
     * otherwise hrvPresent 0 and every HRV input 0. A session shorter than
     * the spec's per-night minimum gets no sequence. [epochs] is ordered by
     * time. Only the epochs up to [endMs] are staged and make the night's
     * per-night statistics, as in training; the rows after it only lend
     * their HRV to the last epochs.
     */
    fun build(epochs: List<SleepEpochFeature>, spec: StageModelSpec, endMs: Long = Long.MAX_VALUE): StageSequence {
        val n = epochs.count { it.epochStartMs <= endMs }
        if (n == 0 || n < spec.perNightMinEpochs) return StageSequence(emptyList(), emptyList())
        val raw = (0 until n).map { i ->
            val base = epochs[i]
            val hrv = epochs.getOrNull(i + HRV_CENTRE_OFFSET_EPOCHS)?.takeIf {
                val offset = it.epochStartMs - base.epochStartMs - HRV_CENTRE_OFFSET_EPOCHS * EPOCH_MS
                it.hrvAvailable && it.hrv != null && abs(offset) <= HRV_ALIGN_TOLERANCE_MS
            }
            DoubleArray(spec.featureOrder.size) { c ->
                val name = spec.featureOrder[c]
                when {
                    name == HRV_PRESENT_FEATURE -> if (hrv != null) 1.0 else 0.0
                    name in HRV -> if (hrv != null) featureValue(name, base, hrv) else 0.0
                    else -> featureValue(name, base, base)
                }
            }
        }
        return StageSequence(epochs.take(n).map { it.epochStartMs }, spec.inputsForNight(raw))
    }
}
