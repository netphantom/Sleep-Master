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
 * window": the other fields are 0.0 and must not be read as measurements,
 * which is why they become NULL in [SleepEpochFeature].
 */
data class HrvFeatures(
    val available: Boolean,
    val hrMean: Double,
    val hrStd: Double,
    val sdnnMs: Double,
    val rmssdMs: Double,
    val pnn50: Double,
    val ibiP10Ms: Double,
    val ibiP90Ms: Double,
    val ibiRangeMs: Double,
    val wvVlfEnergy: Double,
    val wvVlfCv: Double,
    val wvLfEnergy: Double,
    val wvLfCv: Double,
    val wvHfEnergy: Double,
    val wvHfCv: Double,
    val wvLfhfLogMedian: Double,
    val wvLfhfLogStd: Double,
    val wvLfhfLogDrift: Double,
    val respRateMean: Double,
    val respRateStdMs: Double,
    val beatCoverage: Double,
) {
    companion object {
        val UNAVAILABLE = HrvFeatures(
            available = false, hrMean = 0.0, hrStd = 0.0, sdnnMs = 0.0, rmssdMs = 0.0, pnn50 = 0.0,
            ibiP10Ms = 0.0, ibiP90Ms = 0.0, ibiRangeMs = 0.0, wvVlfEnergy = 0.0, wvVlfCv = 0.0,
            wvLfEnergy = 0.0, wvLfCv = 0.0, wvHfEnergy = 0.0, wvHfCv = 0.0, wvLfhfLogMedian = 0.0,
            wvLfhfLogStd = 0.0, wvLfhfLogDrift = 0.0, respRateMean = 0.0, respRateStdMs = 0.0,
            beatCoverage = 0.0,
        )

        fun fromArray(values: DoubleArray): HrvFeatures {
            if (values.size < 21) return UNAVAILABLE
            return HrvFeatures(
                available = values[0] != 0.0, hrMean = values[1], hrStd = values[2], sdnnMs = values[3],
                rmssdMs = values[4], pnn50 = values[5], ibiP10Ms = values[6], ibiP90Ms = values[7],
                ibiRangeMs = values[8], wvVlfEnergy = values[9], wvVlfCv = values[10],
                wvLfEnergy = values[11], wvLfCv = values[12], wvHfEnergy = values[13],
                wvHfCv = values[14], wvLfhfLogMedian = values[15], wvLfhfLogStd = values[16],
                wvLfhfLogDrift = values[17], respRateMean = values[18], respRateStdMs = values[19],
                beatCoverage = values[20],
            )
        }
    }
}
