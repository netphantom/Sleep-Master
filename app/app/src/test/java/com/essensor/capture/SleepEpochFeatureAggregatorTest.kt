package com.essensor.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private fun reading(
    heartRateBpm: Double = 60.0,
    heartRateReliable: Boolean = true,
    respRateBpm: Double = 14.0,
    respRateReliable: Boolean = true,
    heartRateVariabilityMs: Double = 40.0,
    respRateVariabilityMs: Double = 20.0,
    movementIntensity: Double = 2.0,
) = CoreReading(
    heartRateBpm = heartRateBpm,
    heartRateReliable = heartRateReliable,
    respRateBpm = respRateBpm,
    respRateReliable = respRateReliable,
    movementActive = false,
    heartRateVariabilityMs = heartRateVariabilityMs,
    respRateVariabilityMs = respRateVariabilityMs,
    movementIntensity = movementIntensity,
    timestampMs = 0L,
)

class SleepEpochFeatureAggregatorTest {

    @Test
    fun emptyReadingsReturnsNull() {
        val result = SleepEpochFeatureAggregator.aggregate(1000L, emptyList(), HrvFeatures.UNAVAILABLE)
        assertNull(result)
    }

    @Test
    fun allReliableReadingsAverageCorrectly() {
        val readings = listOf(
            reading(heartRateBpm = 58.0, movementIntensity = 1.0),
            reading(heartRateBpm = 62.0, movementIntensity = 5.0),
        )
        val result = SleepEpochFeatureAggregator.aggregate(1000L, readings, HrvFeatures.UNAVAILABLE)!!

        assertEquals(1000L, result.epochStartMs)
        assertEquals(60.0, result.heartRateBpmMean, 0.001)
        assertEquals(1.0, result.heartRateReliableFraction, 0.001)
        assertEquals(1.0, result.respRateReliableFraction, 0.001)
        assertEquals(5.0, result.movementIntensityPeak, 0.001) // peak, not average
        assertEquals(2, result.subSampleCount)
    }

    @Test
    fun zeroVariabilitySentinelExcludedFromVariabilityMeanButNotFromBpmMean() {
        // heartRateReliable=true but heartRateVariabilityMs=0.0 models a
        // sub-reading where the core found a reliable bpm but couldn't
        // detect enough beats in that specific 5s window for a
        // variability estimate ("0.0 = not available", not "zero
        // variability measured").
        val readings = listOf(
            reading(heartRateBpm = 60.0, heartRateVariabilityMs = 40.0),
            reading(heartRateBpm = 60.0, heartRateVariabilityMs = 0.0),
        )
        val result = SleepEpochFeatureAggregator.aggregate(1000L, readings, HrvFeatures.UNAVAILABLE)!!

        assertEquals(60.0, result.heartRateBpmMean, 0.001) // both sub-readings still count here
        assertEquals(40.0, result.heartRateVariabilityMsMean, 0.001) // only the real measurement counts here
    }

    @Test
    fun unreliableReadingsExcludedFromMeansButCountedInFraction() {
        val readings = listOf(
            reading(heartRateBpm = 60.0, heartRateReliable = true),
            reading(heartRateBpm = 999.0, heartRateReliable = false), // must not pollute the mean
        )
        val result = SleepEpochFeatureAggregator.aggregate(1000L, readings, HrvFeatures.UNAVAILABLE)!!

        assertEquals(60.0, result.heartRateBpmMean, 0.001)
        assertEquals(0.5, result.heartRateReliableFraction, 0.001)
    }

    @Test
    fun zeroReliableHeartReadingsGivesZeroMeanAndZeroFraction() {
        val readings = listOf(
            reading(heartRateReliable = false, respRateReliable = true),
            reading(heartRateReliable = false, respRateReliable = true),
        )
        val result = SleepEpochFeatureAggregator.aggregate(1000L, readings, HrvFeatures.UNAVAILABLE)!!

        assertEquals(0.0, result.heartRateBpmMean, 0.001)
        assertEquals(0.0, result.heartRateReliableFraction, 0.001)
        assertEquals(1.0, result.respRateReliableFraction, 0.001)
    }

    @Test
    fun `aggregate copies the hrv features into the row`() {
        val readings = listOf(
            CoreReading(
                heartRateBpm = 60.0, heartRateReliable = true, respRateBpm = 14.0,
                respRateReliable = true, movementActive = false, heartRateVariabilityMs = 40.0,
                respRateVariabilityMs = 300.0, movementIntensity = 1.0, timestampMs = 1000L,
            ),
        )
        val hrv = HrvFeatures(available = true, values = HrvValues(
            hrMean = 61.0, hrStd = 2.0, sdnnMs = 45.0, rmssdMs = 38.0,
            pnn50 = 0.1, ibiP10Ms = 900.0, ibiP90Ms = 1100.0, ibiRangeMs = 200.0,
            wvVlfEnergy = 0.2, wvVlfCv = 0.4, wvLfEnergy = 0.5, wvLfCv = 0.8,
            wvHfEnergy = 0.3, wvHfCv = 1.1, wvLfhfLogMedian = 0.5, wvLfhfLogStd = 0.2,
            wvLfhfLogDrift = 0.05, respRateMean = 14.2, respRateStdMs = 310.0, beatCoverage = 0.93,
        ))

        val feature = SleepEpochFeatureAggregator.aggregate(1000L, readings, hrv)!!

        assertEquals(hrv.values, feature.hrv)
        assertEquals(61.0, feature.hrv!!.hrMean, 1e-9)
        assertEquals(true, feature.hrvAvailable)
        assertEquals(60.0, feature.heartRateBpmMean, 1e-9)
    }

    @Test
    fun `aggregate leaves the hrv columns null when the window is unusable`() {
        val readings = listOf(
            CoreReading(
                heartRateBpm = 60.0, heartRateReliable = true, respRateBpm = 14.0,
                respRateReliable = true, movementActive = false, heartRateVariabilityMs = 40.0,
                respRateVariabilityMs = 300.0, movementIntensity = 1.0, timestampMs = 1000L,
            ),
        )

        val feature = SleepEpochFeatureAggregator.aggregate(1000L, readings, HrvFeatures.UNAVAILABLE)!!

        assertEquals(false, feature.hrvAvailable)
        assertNull(feature.hrv)
        // The original 8 columns stay filled even without HRV: the 2-state
        // hypnogram of old sessions relies on them.
        assertEquals(60.0, feature.heartRateBpmMean, 1e-9)
    }

    @Test
    fun `fromArray reads the 21 values in EsHrvFeatures order`() {
        val values = DoubleArray(21) { it.toDouble() }.also { it[0] = 1.0 }

        val hrv = HrvFeatures.fromArray(values)

        assertEquals(true, hrv.available)
        assertEquals(1.0, hrv.values.hrMean, 1e-9)
        assertEquals(9.0, hrv.values.wvVlfEnergy, 1e-9)
        assertEquals(20.0, hrv.values.beatCoverage, 1e-9)
        assertEquals(false, HrvFeatures.fromArray(DoubleArray(3)).available)
    }
}
