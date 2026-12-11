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
    /** Columns centred on the night's median and scaled by its IQR before [normalize]. */
    val perNightColumns: List<String> = emptyList(),
    /** Of [perNightColumns], those log1p'd first. */
    val log1pColumns: Set<String> = emptySet(),
    /** A night with fewer epochs is not staged (0: no minimum). */
    val perNightMinEpochs: Int = 0,
    /** The 0/1 input saying whether the epoch has HRV; null for a model without it. */
    val hrvPresentFeature: String? = null,
    /** The inputs that read exactly 0 when [hrvPresentFeature] is 0. */
    val hrvColumns: Set<String> = emptySet(),
) {
    /** [raw] in [featureOrder] order -> the model's input vector. */
    fun normalize(raw: DoubleArray): FloatArray {
        require(raw.size == featureOrder.size) { "expected ${featureOrder.size} features, got ${raw.size}" }
        return FloatArray(raw.size) { if (constant[it]) 0f else ((raw[it] - means[it]) / stds[it]).toFloat() }
    }

    /**
     * The model's inputs for one night of raw rows (in [featureOrder]): the
     * per-night step over these rows, [normalize], then every HRV input of an
     * epoch without HRV set to exactly 0, as ml's dataset.model_inputs does.
     */
    fun inputsForNight(raw: List<DoubleArray>): List<FloatArray> {
        val rows = raw.map { it.copyOf() }
        for (name in perNightColumns) {
            val c = featureOrder.indexOf(name).takeIf { it >= 0 } ?: continue
            val values = rows.map { if (name in log1pColumns) kotlin.math.ln1p(maxOf(it[c], 0.0)) else it[c] }
            val sorted = values.sorted()
            val q1 = percentile(sorted, 0.25)
            val median = percentile(sorted, 0.5)
            val iqr = percentile(sorted, 0.75) - q1
            rows.forEachIndexed { i, row -> row[c] = if (iqr > MIN_IQR) (values[i] - median) / iqr else 0.0 }
        }
        val present = hrvPresentFeature?.let { featureOrder.indexOf(it) }?.takeIf { it >= 0 }
        val hrvIndices = featureOrder.indices.filter { featureOrder[it] in hrvColumns }
        return rows.map { row ->
            val input = normalize(row)
            if (present != null && row[present] != 1.0) hrvIndices.forEach { input[it] = 0f }
            input
        }
    }

    companion object {
        /** Below this a night's IQR counts as zero: the column reads 0 (ml: PER_NIGHT_MIN_IQR). */
        private const val MIN_IQR = 1e-9

        /** numpy's default (linear) percentile of an ascending list. */
        private fun percentile(sorted: List<Double>, q: Double): Double {
            if (sorted.isEmpty()) return 0.0
            val pos = q * (sorted.size - 1)
            val lo = kotlin.math.floor(pos).toInt()
            val hi = kotlin.math.ceil(pos).toInt()
            return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo)
        }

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
            val perNight = root.optJSONObject("per_night")
            fun org.json.JSONArray?.strings() = if (this == null) emptyList() else (0 until length()).map { getString(it) }
            val hrvPresent = root.optString("hrv_present_feature").takeIf { it.isNotEmpty() }
                ?: "hrvPresent".takeIf { it in order }
            val hrvColumns = root.optJSONArray("hrv_columns")?.strings()?.toSet()
                ?: com.essensor.capture.HrvValues.COLUMNS.filter { it in order }.toSet()
            return StageModelSpec(
                order, means, stds, modelVersion, constant,
                perNightColumns = perNight?.optJSONArray("columns").strings(),
                log1pColumns = perNight?.optJSONArray("log1p").strings().toSet(),
                perNightMinEpochs = perNight?.optInt("min_epochs", 0) ?: 0,
                hrvPresentFeature = hrvPresent,
                hrvColumns = hrvColumns,
            )
        }
    }
}
