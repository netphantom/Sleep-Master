package com.essensor.capture

import androidx.room.ColumnInfo

/**
 * The 20 HRV values of one 270 s window, in the core's order
 * (ES_HRV_FIELDS in essensor_core.h). The same class is what the core
 * returns ([HrvFeatures]) and the 20 hrv* columns of
 * [SleepEpochFeature] (embedded). The order here is checked against the
 * core by an instrumented test (HrvValuesNativeTest) and against itself by
 * HrvValuesTest: [COLUMNS], the constructor and [asList] move together.
 */
data class HrvValues(
    @ColumnInfo(name = "hrvHrMean") val hrMean: Double,
    @ColumnInfo(name = "hrvHrStd") val hrStd: Double,
    @ColumnInfo(name = "hrvSdnnMs") val sdnnMs: Double,
    @ColumnInfo(name = "hrvRmssdMs") val rmssdMs: Double,
    @ColumnInfo(name = "hrvPnn50") val pnn50: Double,
    @ColumnInfo(name = "hrvIbiP10Ms") val ibiP10Ms: Double,
    @ColumnInfo(name = "hrvIbiP90Ms") val ibiP90Ms: Double,
    @ColumnInfo(name = "hrvIbiRangeMs") val ibiRangeMs: Double,
    @ColumnInfo(name = "hrvWvVlfEnergy") val wvVlfEnergy: Double,
    @ColumnInfo(name = "hrvWvVlfCv") val wvVlfCv: Double,
    @ColumnInfo(name = "hrvWvLfEnergy") val wvLfEnergy: Double,
    @ColumnInfo(name = "hrvWvLfCv") val wvLfCv: Double,
    @ColumnInfo(name = "hrvWvHfEnergy") val wvHfEnergy: Double,
    @ColumnInfo(name = "hrvWvHfCv") val wvHfCv: Double,
    @ColumnInfo(name = "hrvWvLfhfLogMedian") val wvLfhfLogMedian: Double,
    @ColumnInfo(name = "hrvWvLfhfLogStd") val wvLfhfLogStd: Double,
    @ColumnInfo(name = "hrvWvLfhfLogDrift") val wvLfhfLogDrift: Double,
    @ColumnInfo(name = "hrvRespRateMean") val respRateMean: Double,
    @ColumnInfo(name = "hrvRespRateStdMs") val respRateStdMs: Double,
    @ColumnInfo(name = "hrvBeatCoverage") val beatCoverage: Double,
) {
    fun asList(): List<Double> = listOf(hrMean, hrStd, sdnnMs, rmssdMs, pnn50, ibiP10Ms, ibiP90Ms, ibiRangeMs, wvVlfEnergy, wvVlfCv, wvLfEnergy, wvLfCv, wvHfEnergy, wvHfCv, wvLfhfLogMedian, wvLfhfLogStd, wvLfhfLogDrift, respRateMean, respRateStdMs, beatCoverage)

    companion object {
        /** Room column of each value, in order. */
        val COLUMNS: List<String> = listOf(
            "hrvHrMean",
            "hrvHrStd",
            "hrvSdnnMs",
            "hrvRmssdMs",
            "hrvPnn50",
            "hrvIbiP10Ms",
            "hrvIbiP90Ms",
            "hrvIbiRangeMs",
            "hrvWvVlfEnergy",
            "hrvWvVlfCv",
            "hrvWvLfEnergy",
            "hrvWvLfCv",
            "hrvWvHfEnergy",
            "hrvWvHfCv",
            "hrvWvLfhfLogMedian",
            "hrvWvLfhfLogStd",
            "hrvWvLfhfLogDrift",
            "hrvRespRateMean",
            "hrvRespRateStdMs",
            "hrvBeatCoverage",
        )

        val ZERO = fromList(List(COLUMNS.size) { 0.0 })

        fun fromList(v: List<Double>): HrvValues {
            require(v.size == COLUMNS.size) { "expected ${COLUMNS.size} HRV values, got ${v.size}" }
            return HrvValues(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12], v[13], v[14], v[15], v[16], v[17], v[18], v[19])
        }
    }
}
