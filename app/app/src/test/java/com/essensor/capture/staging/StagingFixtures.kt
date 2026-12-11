package com.essensor.capture.staging

import com.essensor.capture.HrvValues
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

/**
 * The asset's feature order with identity statistics (hrvPresent excepted:
 * (0.5, 0.5), as exported) and the asset's per-night block.
 */
fun perNightSpec(): StageModelSpec {
    val real = org.json.JSONObject(realNormalizationStatsJson())
    val order = StageModelSpec.parse(realNormalizationStatsJson(), "real").featureOrder
    val stats = order.joinToString(",") { if (it == "hrvPresent") "\"$it\": [0.5, 0.5]" else "\"$it\": [0.0, 1.0]" }
    val json = "{\"feature_order\": [${order.joinToString(",") { "\"$it\"" }}], \"stats\": {$stats}, " +
        "\"per_night\": ${real.getJSONObject("per_night")}, \"hrv_present_feature\": \"hrvPresent\", " +
        "\"hrv_columns\": ${real.getJSONArray("hrv_columns")}}"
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
    hrv = if (hrv) {
        HrvValues(
            hrMean = hr + 1000, hrStd = 2.0, sdnnMs = 50.0, rmssdMs = 40.0, pnn50 = 0.2,
            ibiP10Ms = 900.0, ibiP90Ms = 1100.0, ibiRangeMs = 300.0, wvVlfEnergy = 1.0, wvVlfCv = 0.5,
            wvLfEnergy = 1.0, wvLfCv = 0.5, wvHfEnergy = 1.0, wvHfCv = 0.5, wvLfhfLogMedian = 0.1,
            wvLfhfLogStd = 0.2, wvLfhfLogDrift = 0.0, respRateMean = 14.0, respRateStdMs = 200.0, beatCoverage = 0.9,
        )
    } else {
        null
    },
)

/** n contiguous 30 s epochs from startMs, hr = index (so each row is recognizable). */
fun contiguous(n: Int, startMs: Long = 0L, firstIndex: Int = 0) =
    (0 until n).map { epoch(startMs + it * EPOCH_MS, hr = (firstIndex + it).toDouble()) }
