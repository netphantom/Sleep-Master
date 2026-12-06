// JNI bridge between com.essensor.capture.EssensorCoreBridge (Kotlin)
// and SleepMaster/core's C ABI (essensor_core.h). Written to be as easy
// to get right without a compiler as possible: every native method here
// only deals with primitives and primitive arrays (no constructing
// Kotlin objects from native code, no calling back into Java) -- see
// EssensorCoreBridge.kt for why. This file could not be compiled in the
// environment it was written in (no Android NDK available there); it
// must be verified by building this project in Android Studio.
//
// Method name convention: EssensorCoreBridge's external funs are
// annotated @JvmStatic, so Kotlin compiles them as true static native
// methods -- the JNI signatures below take (JNIEnv*, jclass), not
// (JNIEnv*, jobject). If @JvmStatic were removed this would need to
// change to jobject.

#include <jni.h>

#include <cstdint>
#include <vector>

#include "essensor_core.h"

namespace {

// EsCoreHandle* is opaque; round-trip it through Kotlin as a jlong.
inline EsCoreHandle* handle_from_jlong(jlong h) {
    return reinterpret_cast<EsCoreHandle*>(static_cast<intptr_t>(h));
}

inline jlong jlong_from_handle(EsCoreHandle* h) {
    return static_cast<jlong>(reinterpret_cast<intptr_t>(h));
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_essensor_capture_EssensorCoreBridge_nativeCreate(JNIEnv* /*env*/, jclass /*clazz*/) {
    return jlong_from_handle(es_core_create());
}

JNIEXPORT void JNICALL
Java_com_essensor_capture_EssensorCoreBridge_nativeDestroy(JNIEnv* /*env*/, jclass /*clazz*/, jlong handle) {
    es_core_destroy(handle_from_jlong(handle));
}

JNIEXPORT jint JNICALL
Java_com_essensor_capture_EssensorCoreBridge_nativeFeed(JNIEnv* env, jclass /*clazz*/,
                                                         jlong handle, jbyteArray payload90,
                                                         jlong timestampMs) {
    const jsize len = env->GetArrayLength(payload90);
    std::vector<uint8_t> buf(static_cast<size_t>(len));
    if (len > 0) {
        env->GetByteArrayRegion(payload90, 0, len, reinterpret_cast<jbyte*>(buf.data()));
    }
    return es_core_feed(handle_from_jlong(handle), buf.data(), static_cast<int>(len),
                         static_cast<uint64_t>(timestampMs));
}

JNIEXPORT jdoubleArray JNICALL
Java_com_essensor_capture_EssensorCoreBridge_nativeGetReading(JNIEnv* env, jclass /*clazz*/,
                                                               jlong handle) {
    EsCoreReading reading;
    es_core_get_reading(handle_from_jlong(handle), &reading);

    const double out[9] = {
        reading.heart_rate_bpm,
        reading.heart_rate_reliable ? 1.0 : 0.0,
        reading.resp_rate_bpm,
        reading.resp_rate_reliable ? 1.0 : 0.0,
        reading.movement_active ? 1.0 : 0.0,
        reading.heart_rate_variability_ms,
        reading.resp_rate_variability_ms,
        reading.movement_intensity,
        static_cast<double>(reading.timestamp_ms),
    };

    jdoubleArray result = env->NewDoubleArray(9);
    env->SetDoubleArrayRegion(result, 0, 9, out);
    return result;
}

JNIEXPORT jdoubleArray JNICALL
Java_com_essensor_capture_EssensorCoreBridge_nativeComputeHrv(JNIEnv* env, jclass /*clazz*/,
                                                              jlong handle, jlong epoch_end_ms) {
    EsHrvFeatures hrv;
    es_core_compute_hrv(handle_from_jlong(handle), static_cast<uint64_t>(epoch_end_ms), &hrv);

    // Same order as EsHrvFeatures and HrvFeatures.fromArray().
    const double out[21] = {
        static_cast<double>(hrv.available), hrv.hr_mean, hrv.hr_std, hrv.sdnn_ms, hrv.rmssd_ms,
        hrv.pnn50, hrv.ibi_p10_ms, hrv.ibi_p90_ms, hrv.ibi_range_ms,
        hrv.wv_vlf_energy, hrv.wv_vlf_cv, hrv.wv_lf_energy, hrv.wv_lf_cv,
        hrv.wv_hf_energy, hrv.wv_hf_cv, hrv.wv_lfhf_log_median, hrv.wv_lfhf_log_std,
        hrv.wv_lfhf_log_drift, hrv.resp_rate_mean, hrv.resp_rate_std_ms, hrv.beat_coverage,
    };

    jdoubleArray result = env->NewDoubleArray(21);
    env->SetDoubleArrayRegion(result, 0, 21, out);
    return result;
}

} // extern "C"
