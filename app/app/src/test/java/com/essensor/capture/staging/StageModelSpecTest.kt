package com.essensor.capture.staging

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StageModelSpecTest {

    @Test
    fun parseReadsOrderAndStatsFromJson() {
        val json = """{"feature_order": ["respRateBpmMean", "heartRateBpmMean", "hrvSdnnMs"],
            "stats": {"heartRateBpmMean": [40.0, 5.0], "respRateBpmMean": [60.0, 10.0], "hrvSdnnMs": [0.0, 2.0]}}"""

        val spec = StageModelSpec.parse(json, "v1")

        assertEquals(listOf("respRateBpmMean", "heartRateBpmMean", "hrvSdnnMs"), spec.featureOrder)
        assertEquals("v1", spec.modelVersion)
        assertArrayEquals(floatArrayOf(1.0f, 2.0f, 0.5f), spec.normalize(doubleArrayOf(70.0, 50.0, 1.0)), 1e-6f)
    }

    @Test
    fun unknownFeatureFailsAtLoad() {
        val json = """{"feature_order": ["heartRateBpmMean", "hrvNuovaFeature"],
            "stats": {"heartRateBpmMean": [0.0, 1.0], "hrvNuovaFeature": [0.0, 1.0]}}"""

        assertThrows(IllegalArgumentException::class.java) { StageModelSpec.parse(json, "v1") }
    }

    @Test
    fun featureWithoutStatsFailsAtLoad() {
        val json = """{"feature_order": ["heartRateBpmMean"], "stats": {}}"""

        assertThrows(IllegalArgumentException::class.java) { StageModelSpec.parse(json, "v1") }
    }

    @Test
    fun realAssetHasThe29KnownFeatures() {
        val spec = StageModelSpec.parse(realNormalizationStatsJson(), "real")

        assertEquals(29, spec.featureOrder.size)
    }

    @Test
    fun featureConstantInTrainingIsNormalizedToZero() {
        // A column constant in training always reaches the model as 0: the
        // weights that read it never had a gradient. Any real value must
        // therefore be sent as 0, as in training.
        val json = """{"feature_order": ["heartRateBpmMean", "subSampleCount"],
            "stats": {"heartRateBpmMean": [60.0, 10.0], "subSampleCount": [6.0, 1.0]},
            "constant_in_training": ["subSampleCount"]}"""

        val spec = StageModelSpec.parse(json, "v1")

        assertArrayEquals(floatArrayOf(1.0f, 0.0f), spec.normalize(doubleArrayOf(70.0, 5.0)), 1e-6f)
    }

    @Test
    fun realAssetDeclaresSubSampleCountConstant() {
        val spec = StageModelSpec.parse(realNormalizationStatsJson(), "real")
        val raw = DoubleArray(spec.featureOrder.size) { 6.0 }
        raw[spec.featureOrder.indexOf("subSampleCount")] = 3.0

        assertEquals(0.0f, spec.normalize(raw)[spec.featureOrder.indexOf("subSampleCount")], 1e-6f)
    }

    @Test
    fun realAssetDeclaresPerNightAndHrvPresence() {
        val spec = StageModelSpec.parse(realNormalizationStatsJson(), "real")
        assertEquals(7, spec.perNightColumns.size)
        assertEquals(setOf("movementIntensityPeak"), spec.log1pColumns)
        assertEquals(20, spec.perNightMinEpochs)
        assertEquals("hrvPresent", spec.hrvPresentFeature)
        assertEquals(20, spec.hrvColumns.size)
    }
}
