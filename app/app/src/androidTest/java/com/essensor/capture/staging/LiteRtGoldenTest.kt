package com.essensor.capture.staging

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The shipped model, run by LiteRT on the phone one epoch at a time, gives
 * the probabilities ml/ measured with the trained Keras model on the same
 * 30 epochs of a real night (golden.json, written by sleepstage.train).
 */
@RunWith(AndroidJUnit4::class)
class LiteRtGoldenTest {

    @Test
    fun goldenMatchesMl() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // Written by sleepstage.train from a real MESA night: derived data that
        // the NSRR terms keep out of the public repo, so it may be missing.
        assumeTrue(
            "golden.json not present (kept out of the repo)",
            instrumentation.context.assets.list("sleepstage")?.contains("golden.json") == true,
        )
        val golden = JSONObject(
            instrumentation.context.assets.open("sleepstage/golden.json").bufferedReader().use { it.readText() },
        )
        val appAssets = instrumentation.targetContext.assets
        val spec = loadStageModelSpec(appAssets)

        val goldenOrder = golden.getJSONArray("feature_order")
        assertEquals(spec.featureOrder, (0 until goldenOrder.length()).map { goldenOrder.getString(it) })
        // No version check: the app's version names the whole ensemble, the
        // golden only its first model (model_step.tflite), which the
        // probabilities below check directly.

        val rawRows = golden.getJSONArray("inputs_raw")
        // The golden rows are one night: the same per-night step as training.
        val inputs = spec.inputsForNight((0 until rawRows.length()).map { row ->
            val values = rawRows.getJSONArray(row)
            DoubleArray(values.length()) { values.getDouble(it) }
        })
        val actual = LiteRtStageClassifier.fromAssets(appAssets).use { it.classify(inputs) }

        val expected = golden.getJSONArray("probabilities")
        assertEquals(expected.length(), actual.size)
        for (epoch in actual.indices) {
            val row = expected.getJSONArray(epoch)
            for (cls in 0 until row.length()) {
                assertEquals("epoch $epoch class $cls", row.getDouble(cls), actual[epoch][cls].toDouble(), 1e-4)
            }
        }
    }
}
