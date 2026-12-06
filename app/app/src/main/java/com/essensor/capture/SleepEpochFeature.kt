package com.essensor.capture

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One aggregated 30s epoch of finer-grained sensor features, built from
 * up to 6 [CoreReading] sub-samples (polled every ~5s) by
 * [SleepEpochFeatureAggregator]. Separate from [SleepReading] (1
 * sample/minute, unconditional) -- this table exists to feed a future
 * sleep-stage classifier with data closer to what PSG-based
 * literature uses (30s epochs, HRV-like variability, continuous
 * movement intensity instead of a boolean).
 */
@Entity(tableName = "sleep_epoch_features")
data class SleepEpochFeature(
    @PrimaryKey val epochStartMs: Long,
    val heartRateBpmMean: Double,
    val heartRateVariabilityMsMean: Double,
    val heartRateReliableFraction: Double,
    val respRateBpmMean: Double,
    val respRateVariabilityMsMean: Double,
    val respRateReliableFraction: Double,
    val movementIntensityPeak: Double,
    /** How many [CoreReading] sub-samples this epoch was built from (0..6 in
     * practice) -- lets a consumer tell an epoch truncated by a service
     * restart apart from a full 30s epoch, since both can otherwise show
     * the same reliable fraction. */
    val subSampleCount: Int,
    /**
     * The HRV columns come from the 270s window ending with this epoch (see
     * hrv_analyzer in the core). They are NULL when that window was not
     * usable -- session start, a disconnection, too many missed beats -- and
     * for every epoch recorded before the core computed HRV. [hrvAvailable] false with the
     * other columns NULL is the normal state, not an error.
     */
    val hrvAvailable: Boolean = false,
    /** The 20 hrv* columns, null together. */
    @Embedded val hrv: HrvValues? = null,
)
