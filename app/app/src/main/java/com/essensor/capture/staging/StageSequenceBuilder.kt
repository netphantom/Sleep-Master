package com.essensor.capture.staging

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

private val HRV: Map<String, (SleepEpochFeature) -> Double?> = mapOf(
    "hrvHrMean" to { it.hrvHrMean },
    "hrvHrStd" to { it.hrvHrStd },
    "hrvSdnnMs" to { it.hrvSdnnMs },
    "hrvRmssdMs" to { it.hrvRmssdMs },
    "hrvPnn50" to { it.hrvPnn50 },
    "hrvIbiP10Ms" to { it.hrvIbiP10Ms },
    "hrvIbiP90Ms" to { it.hrvIbiP90Ms },
    "hrvIbiRangeMs" to { it.hrvIbiRangeMs },
    "hrvWvVlfEnergy" to { it.hrvWvVlfEnergy },
    "hrvWvVlfCv" to { it.hrvWvVlfCv },
    "hrvWvLfEnergy" to { it.hrvWvLfEnergy },
    "hrvWvLfCv" to { it.hrvWvLfCv },
    "hrvWvHfEnergy" to { it.hrvWvHfEnergy },
    "hrvWvHfCv" to { it.hrvWvHfCv },
    "hrvWvLfhfLogMedian" to { it.hrvWvLfhfLogMedian },
    "hrvWvLfhfLogStd" to { it.hrvWvLfhfLogStd },
    "hrvWvLfhfLogDrift" to { it.hrvWvLfhfLogDrift },
    "hrvRespRateMean" to { it.hrvRespRateMean },
    "hrvRespRateStdMs" to { it.hrvRespRateStdMs },
    "hrvBeatCoverage" to { it.hrvBeatCoverage },
)

/** Every feature name this app can compute; the asset's order picks from these. */
internal val FEATURE_READERS: Set<String> = BASE.keys + HRV.keys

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
     * builds a night: an epoch whose centred HRV window is missing gets no
     * stage and is simply left out, and the sequence goes on with the next
     * one (no placeholder, the GRU state flows across). [epochs] is ordered
     * by time.
     */
    fun build(epochs: List<SleepEpochFeature>, spec: StageModelSpec): StageSequence {
        val starts = mutableListOf<Long>()
        val inputs = mutableListOf<FloatArray>()
        for (i in 0 until epochs.size - HRV_CENTRE_OFFSET_EPOCHS) {
            val base = epochs[i]
            val hrv = epochs[i + HRV_CENTRE_OFFSET_EPOCHS]
            val offset = hrv.epochStartMs - base.epochStartMs - HRV_CENTRE_OFFSET_EPOCHS * EPOCH_MS
            if (!hrv.hrvAvailable || abs(offset) > HRV_ALIGN_TOLERANCE_MS) continue
            val raw = DoubleArray(spec.featureOrder.size) { featureValue(spec.featureOrder[it], base, hrv) }
            starts += base.epochStartMs
            inputs += spec.normalize(raw)
        }
        return StageSequence(starts, inputs)
    }
}
