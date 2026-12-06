package com.essensor.capture.staging

import com.essensor.capture.SleepEpochFeature
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The same device-shaped rows ml/ turns into a training sequence
 * (shift_to_centred_window + dropping epochs without HRV, pinned by
 * ml/tests/test_sequence_fixture.py) must give the same sequence here.
 */
class StageSequenceBuilderFixtureTest {

    @Test
    fun sequenceMatchesTheTrainingOne() {
        val fixture = JSONObject(File("src/test/resources/sleepstage/sequence_fixture.json").readText())
        val rows = fixture.getJSONArray("rows")
        fun JSONObject.nullable(name: String) = if (isNull(name)) null else getDouble(name)
        val epochs = (0 until rows.length()).map { i ->
            val r = rows.getJSONObject(i)
            SleepEpochFeature(
                epochStartMs = r.getLong("epoch_index") * EPOCH_MS,
                heartRateBpmMean = r.getDouble("heartRateBpmMean"),
                heartRateVariabilityMsMean = r.getDouble("heartRateVariabilityMsMean"),
                heartRateReliableFraction = r.getDouble("heartRateReliableFraction"),
                respRateBpmMean = r.getDouble("respRateBpmMean"),
                respRateVariabilityMsMean = r.getDouble("respRateVariabilityMsMean"),
                respRateReliableFraction = r.getDouble("respRateReliableFraction"),
                movementIntensityPeak = r.getDouble("movementIntensityPeak"),
                // An Int column on the device; the fixture's value is only checked
                // through the normalized vector, so it is compared after rounding.
                subSampleCount = r.getDouble("subSampleCount").toInt(),
                hrvAvailable = r.getDouble("hrvAvailable") == 1.0,
                hrvHrMean = r.nullable("hrvHrMean"),
                hrvHrStd = r.nullable("hrvHrStd"),
                hrvSdnnMs = r.nullable("hrvSdnnMs"),
                hrvRmssdMs = r.nullable("hrvRmssdMs"),
                hrvPnn50 = r.nullable("hrvPnn50"),
                hrvIbiP10Ms = r.nullable("hrvIbiP10Ms"),
                hrvIbiP90Ms = r.nullable("hrvIbiP90Ms"),
                hrvIbiRangeMs = r.nullable("hrvIbiRangeMs"),
                hrvWvVlfEnergy = r.nullable("hrvWvVlfEnergy"),
                hrvWvVlfCv = r.nullable("hrvWvVlfCv"),
                hrvWvLfEnergy = r.nullable("hrvWvLfEnergy"),
                hrvWvLfCv = r.nullable("hrvWvLfCv"),
                hrvWvHfEnergy = r.nullable("hrvWvHfEnergy"),
                hrvWvHfCv = r.nullable("hrvWvHfCv"),
                hrvWvLfhfLogMedian = r.nullable("hrvWvLfhfLogMedian"),
                hrvWvLfhfLogStd = r.nullable("hrvWvLfhfLogStd"),
                hrvWvLfhfLogDrift = r.nullable("hrvWvLfhfLogDrift"),
                hrvRespRateMean = r.nullable("hrvRespRateMean"),
                hrvRespRateStdMs = r.nullable("hrvRespRateStdMs"),
                hrvBeatCoverage = r.nullable("hrvBeatCoverage"),
            )
        }
        val order = fixture.getJSONArray("feature_order").let { a -> (0 until a.length()).map { a.getString(it) } }
        val stats = order.joinToString(",") { "\"$it\": [0.0, 1.0]" }
        val spec = StageModelSpec.parse(
            "{\"feature_order\": [${order.joinToString(",") { "\"$it\"" }}], \"stats\": {$stats}}", "fixture",
        )

        val sequence = StageSequenceBuilder.build(epochs, spec)

        val expected = fixture.getJSONArray("expected")
        assertEquals((0 until expected.length()).map { expected.getJSONObject(it).getLong("epoch_index") * EPOCH_MS }, sequence.epochStartMs)
        val subSample = order.indexOf("subSampleCount")
        for (i in 0 until expected.length()) {
            val features = expected.getJSONObject(i).getJSONArray("features")
            val want = FloatArray(features.length()) { features.getDouble(it).toFloat() }
            want[subSample] = features.getDouble(subSample).toInt().toFloat()
            assertArrayEquals("epoch ${expected.getJSONObject(i).getLong("epoch_index")}", want, sequence.inputs[i], 1e-4f)
        }
    }
}
