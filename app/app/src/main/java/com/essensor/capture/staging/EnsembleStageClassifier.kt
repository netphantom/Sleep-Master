package com.essensor.capture.staging

/**
 * Averages the probabilities of several models trained on the same split
 * (same normalization, different initial weights), epoch by epoch: one
 * training run's luck, such as a model that hardly ever says REM, weighs
 * a third instead of deciding the night.
 */
class EnsembleStageClassifier(private val members: List<StageClassifier>) : StageClassifier {
    init {
        require(members.isNotEmpty()) { "an ensemble needs at least one model" }
    }

    override fun classify(inputs: List<FloatArray>): List<FloatArray> {
        val outputs = members.map { it.classify(inputs) }
        return inputs.indices.map { epoch ->
            val sum = FloatArray(outputs[0][epoch].size)
            for (output in outputs) {
                val p = output[epoch]
                for (c in sum.indices) sum[c] += p[c]
            }
            FloatArray(sum.size) { sum[it] / members.size }
        }
    }

    override fun close() {
        var first: Throwable? = null
        for (member in members) {
            try {
                member.close()
            } catch (t: Throwable) {
                if (first == null) first = t
            }
        }
        first?.let { throw it }
    }
}
