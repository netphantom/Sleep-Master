package com.essensor.capture.staging

import org.json.JSONObject

/**
 * What the exported model expects as input, read from its
 * normalization_stats.json sidecar: the column order of the input vector and
 * the z-score statistics fitted on the training split. The order is taken
 * from the asset, never restated here, so a re-exported model cannot be fed
 * permuted features.
 *
 * A column that never varied in training (constant_in_training, e.g.
 * subSampleCount: always 6 on MESA) reached the model as exactly 0, so the
 * weights reading it were never trained. It is fed as 0 here too, whatever
 * its real value: anything else would go through random weights.
 */
class StageModelSpec(
    val featureOrder: List<String>,
    private val means: DoubleArray,
    private val stds: DoubleArray,
    val modelVersion: String,
    private val constant: BooleanArray = BooleanArray(featureOrder.size),
) {
    /** [raw] in [featureOrder] order -> the model's input vector. */
    fun normalize(raw: DoubleArray): FloatArray {
        require(raw.size == featureOrder.size) { "expected ${featureOrder.size} features, got ${raw.size}" }
        return FloatArray(raw.size) { if (constant[it]) 0f else ((raw[it] - means[it]) / stds[it]).toFloat() }
    }

    companion object {
        /**
         * Throws [IllegalArgumentException] when a feature has no statistics
         * or is not one [featureValue] can read: better to refuse a model at
         * load time than to feed it a column it was not trained on.
         */
        fun parse(normalizationStatsJson: String, modelVersion: String): StageModelSpec {
            val root = JSONObject(normalizationStatsJson)
            val orderJson = root.getJSONArray("feature_order")
            val stats = root.getJSONObject("stats")
            val order = (0 until orderJson.length()).map { orderJson.getString(it) }
            val unknown = order.filterNot { it in FEATURE_READERS }
            require(unknown.isEmpty()) { "model expects features this app cannot compute: $unknown" }
            val missing = order.filterNot { stats.has(it) }
            require(missing.isEmpty()) { "no normalization statistics for $missing" }
            val means = DoubleArray(order.size) { stats.getJSONArray(order[it]).getDouble(0) }
            val stds = DoubleArray(order.size) { stats.getJSONArray(order[it]).getDouble(1) }
            val constantJson = root.optJSONArray("constant_in_training")
            val constantNames = (0 until (constantJson?.length() ?: 0)).map { constantJson!!.getString(it) }.toSet()
            val constant = BooleanArray(order.size) { order[it] in constantNames }
            return StageModelSpec(order, means, stds, modelVersion, constant)
        }
    }
}
