package com.essensor.capture

/**
 * Kotlin/JNI bridge to SleepMaster/core's C ABI (essensor_core.h).
 * Backed by app/src/main/cpp/jni_bridge.cpp, linked against the
 * `essensor_core` CMake target (SleepMaster/core), unmodified.
 *
 * Deliberately keeps the native surface to primitives and arrays only
 * (no constructing Kotlin objects from native code): that's the most
 * common source of hard-to-diagnose JNI bugs (signature string
 * mismatches raise a runtime NoSuchMethodError, not a compile error),
 * and this bridge could not be build-tested in the environment it was
 * written in (no NDK available there). Unpacking into [CoreReading] is
 * plain Kotlin, verifiable by ordinary compilation.
 */
object EssensorCoreBridge {

    init {
        System.loadLibrary("essensor_jni")
    }

    @JvmStatic external fun nativeCreate(): Long
    @JvmStatic external fun nativeDestroy(handle: Long)

    /** payload90 must be exactly 90 bytes. Returns the es_core_feed() result code. */
    @JvmStatic external fun nativeFeed(handle: Long, payload90: ByteArray, timestampMs: Long): Int

    /**
     * Returns a 9-element DoubleArray:
     * [0]=heartRateBpm [1]=heartRateReliable(0/1) [2]=respRateBpm
     * [3]=respRateReliable(0/1) [4]=movementActive(0/1)
     * [5]=heartRateVariabilityMs [6]=respRateVariabilityMs
     * [7]=movementIntensity [8]=timestampMs
     */
    @JvmStatic external fun nativeGetReading(handle: Long): DoubleArray

    /**
     * HRV of the 270s window ending at [epochEndMs] (same clock as the
     * timestamps passed to [nativeFeed]): 21 values in EsHrvFeatures order,
     * the first being available (0/1). See [HrvFeatures.fromArray].
     */
    @JvmStatic external fun nativeComputeHrv(handle: Long, epochEndMs: Long): DoubleArray

    /** The core's HRV field names (snake_case), in [HrvValues] order. */
    @JvmStatic external fun nativeHrvFieldNames(): Array<String>

    /** EsCoreConfig, in [CoreConfig] order. */
    @JvmStatic external fun nativeCoreConfig(): DoubleArray

    /** The core constants the app also uses (es_core_config). */
    data class CoreConfig(
        val windowSeconds: Double,
        val recomputeIntervalMs: Double,
        val heartMinLagS: Double,
        val heartMaxLagS: Double,
        val respMinLagS: Double,
        val respMaxLagS: Double,
        val minConfidenceForReliable: Double,
        val hrvWindowSeconds: Double,
        val epochSeconds: Double,
    )

    fun coreConfig(): CoreConfig = nativeCoreConfig().let { c ->
        require(c.size == 9) { "EsCoreConfig has ${c.size} values, CoreConfig expects 9" }
        CoreConfig(c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7], c[8])
    }

    fun create(): Long = nativeCreate()

    fun destroy(handle: Long) = nativeDestroy(handle)

    fun feed(handle: Long, payload90: ByteArray, timestampMs: Long): Int =
        nativeFeed(handle, payload90, timestampMs)

    fun computeHrv(handle: Long, epochEndMs: Long): HrvFeatures =
        HrvFeatures.fromArray(nativeComputeHrv(handle, epochEndMs))

    fun getReading(handle: Long): CoreReading {
        val a = nativeGetReading(handle)
        return CoreReading(
            heartRateBpm = a[0],
            heartRateReliable = a[1] != 0.0,
            respRateBpm = a[2],
            respRateReliable = a[3] != 0.0,
            movementActive = a[4] != 0.0,
            heartRateVariabilityMs = a[5],
            respRateVariabilityMs = a[6],
            movementIntensity = a[7],
            timestampMs = a[8].toLong(),
        )
    }
}

data class CoreReading(
    val heartRateBpm: Double,
    val heartRateReliable: Boolean,
    val respRateBpm: Double,
    val respRateReliable: Boolean,
    val movementActive: Boolean,
    val heartRateVariabilityMs: Double,
    val respRateVariabilityMs: Double,
    val movementIntensity: Double,
    val timestampMs: Long,
) {
    companion object {
        val EMPTY = CoreReading(0.0, false, 0.0, false, false, 0.0, 0.0, 0.0, 0L)
    }
}

/**
 * Kotlin mirror of EsHrvFeatures. [available] false means "unusable
 * window": the values are 0.0 and must not be read as measurements,
 * which is why they become NULL in [SleepEpochFeature].
 */
data class HrvFeatures(val available: Boolean, val values: HrvValues) {
    companion object {
        val UNAVAILABLE = HrvFeatures(available = false, values = HrvValues.ZERO)

        /** [available] (0/1) followed by the values, as nativeComputeHrv returns them. */
        fun fromArray(values: DoubleArray): HrvFeatures {
            if (values.size != 1 + HrvValues.COLUMNS.size) return UNAVAILABLE
            return HrvFeatures(values[0] != 0.0, HrvValues.fromList(values.drop(1)))
        }
    }
}
