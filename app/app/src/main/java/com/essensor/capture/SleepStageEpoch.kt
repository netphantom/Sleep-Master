package com.essensor.capture

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * The sleep stage of one 30s epoch of [SleepEpochFeature], as classified on
 * the phone by the stage model, with its 4 class probabilities. [stage] is
 * the class index of the model's label_map.json: 0 WAKE, 1 LIGHT, 2 DEEP,
 * 3 REM. Rows are recomputed from scratch for a whole session (every 20
 * minutes while it is ongoing, once more when it closes), so an epoch with
 * no row simply has no stage (no usable HRV, or one of the session's last
 * 4 epochs).
 */
@Entity(tableName = "sleep_stage_epochs")
data class SleepStageEpoch(
    @PrimaryKey val epochStartMs: Long,
    val stage: Int,
    val pWake: Float,
    val pLight: Float,
    val pDeep: Float,
    val pRem: Float,
    /** Which exported model produced this row (model_version.txt). */
    val modelVersion: String,
)
