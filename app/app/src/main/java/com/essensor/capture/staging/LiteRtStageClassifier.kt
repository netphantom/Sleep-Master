package com.essensor.capture.staging

import android.content.res.AssetManager
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val ASSET_DIR = "sleepstage"
private const val SIGNATURE = "step"

/** The shipped model's input contract and version, from its asset sidecars. */
fun loadStageModelSpec(assets: AssetManager): StageModelSpec {
    val stats = assets.open("$ASSET_DIR/normalization_stats.json").bufferedReader().use { it.readText() }
    val version = assets.open("$ASSET_DIR/model_version.txt").bufferedReader().use { it.readText() }.trim()
    return StageModelSpec.parse(stats, version)
}

/**
 * Runs the exported single-step model (signature "step": x, h1, h2 ->
 * p, h1_next, h2_next) over a session one epoch at a time, carrying the two
 * GRU states forward from zero -- the same computation the model was trained
 * and measured with over whole nights.
 */
class LiteRtStageClassifier(modelBuffer: ByteBuffer) : StageClassifier {
    private val interpreter = Interpreter(modelBuffer)
    private val h1Size = interpreter.getInputTensorFromSignature("h1", SIGNATURE).shape()[1]
    private val h2Size = interpreter.getInputTensorFromSignature("h2", SIGNATURE).shape()[1]
    private val classCount = interpreter.getOutputTensorFromSignature("p", SIGNATURE).shape()[1]

    override fun classify(inputs: List<FloatArray>): List<FloatArray> {
        var h1 = arrayOf(FloatArray(h1Size))
        var h2 = arrayOf(FloatArray(h2Size))
        return inputs.map { x ->
            val p = arrayOf(FloatArray(classCount))
            val h1Next = arrayOf(FloatArray(h1Size))
            val h2Next = arrayOf(FloatArray(h2Size))
            interpreter.runSignature(
                mapOf("x" to arrayOf(x), "h1" to h1, "h2" to h2),
                mapOf("p" to p, "h1_next" to h1Next, "h2_next" to h2Next),
                SIGNATURE,
            )
            h1 = h1Next
            h2 = h2Next
            p[0]
        }
    }

    override fun close() = interpreter.close()

    companion object {
        fun fromAssets(assets: AssetManager): LiteRtStageClassifier {
            val bytes = assets.open("$ASSET_DIR/model_step.tflite").use { it.readBytes() }
            val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
            buffer.put(bytes).rewind()
            return LiteRtStageClassifier(buffer)
        }
    }
}
