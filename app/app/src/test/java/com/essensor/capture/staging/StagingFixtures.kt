package com.essensor.capture.staging

import com.essensor.capture.SleepEpochFeature
import java.io.File

/** The real asset, read from the source tree (JVM tests run with app/app as working directory). */
fun realNormalizationStatsJson(): String = File("src/main/assets/sleepstage/normalization_stats.json").readText()

/** The asset's feature order with mean 0 and std 1: normalize() is then the identity. */
fun identitySpec(): StageModelSpec {
    val order = StageModelSpec.parse(realNormalizationStatsJson(), "real").featureOrder
    val stats = order.joinToString(",") { "\"$it\": [0.0, 1.0]" }
    val json = "{\"feature_order\": [${order.joinToString(",") { "\"$it\"" }}], \"stats\": {$stats}}"
    return StageModelSpec.parse(json, "test-model")
}

/** One epoch with every column filled; hrvHrMean = hr + 1000 tells rows apart. */
fun epoch(startMs: Long, hrv: Boolean = true, hr: Double = 60.0) = SleepEpochFeature(
    epochStartMs = startMs,
    heartRateBpmMean = hr,
    heartRateVariabilityMsMean = 40.0,
    heartRateReliableFraction = 1.0,
    respRateBpmMean = 14.0,
    respRateVariabilityMsMean = 300.0,
    respRateReliableFraction = 1.0,
    movementIntensityPeak = 0.5,
    subSampleCount = 6,
    hrvAvailable = hrv,
    hrvHrMean = if (hrv) hr + 1000 else null,
    hrvHrStd = if (hrv) 2.0 else null,
    hrvSdnnMs = if (hrv) 50.0 else null,
    hrvRmssdMs = if (hrv) 40.0 else null,
    hrvPnn50 = if (hrv) 0.2 else null,
    hrvIbiP10Ms = if (hrv) 900.0 else null,
    hrvIbiP90Ms = if (hrv) 1100.0 else null,
    hrvIbiRangeMs = if (hrv) 300.0 else null,
    hrvWvVlfEnergy = if (hrv) 1.0 else null,
    hrvWvVlfCv = if (hrv) 0.5 else null,
    hrvWvLfEnergy = if (hrv) 1.0 else null,
    hrvWvLfCv = if (hrv) 0.5 else null,
    hrvWvHfEnergy = if (hrv) 1.0 else null,
    hrvWvHfCv = if (hrv) 0.5 else null,
    hrvWvLfhfLogMedian = if (hrv) 0.1 else null,
    hrvWvLfhfLogStd = if (hrv) 0.2 else null,
    hrvWvLfhfLogDrift = if (hrv) 0.0 else null,
    hrvRespRateMean = if (hrv) 14.0 else null,
    hrvRespRateStdMs = if (hrv) 200.0 else null,
    hrvBeatCoverage = if (hrv) 0.9 else null,
)

/** n contiguous 30 s epochs from startMs, hr = index (so each row is recognizable). */
fun contiguous(n: Int, startMs: Long = 0L, firstIndex: Int = 0) =
    (0 until n).map { epoch(startMs + it * EPOCH_MS, hr = (firstIndex + it).toDouble()) }
