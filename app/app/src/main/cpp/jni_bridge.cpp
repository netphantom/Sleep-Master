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

    // available, then the values in ES_HRV_FIELDS order (HrvFeatures.fromArray).
#define ES_HRV_ARRAY_VALUE(name) hrv.name,
    const double out[1 + ES_HRV_FIELD_COUNT] = {
        static_cast<double>(hrv.available), ES_HRV_FIELDS(ES_HRV_ARRAY_VALUE)};
#undef ES_HRV_ARRAY_VALUE

    jdoubleArray result = env->NewDoubleArray(1 + ES_HRV_FIELD_COUNT);
    env->SetDoubleArrayRegion(result, 0, 1 + ES_HRV_FIELD_COUNT, out);
    return result;
}

JNIEXPORT jobjectArray JNICALL
Java_com_essensor_capture_EssensorCoreBridge_nativeHrvFieldNames(JNIEnv* env, jclass /*clazz*/) {
    const int count = es_hrv_field_count();
    jclass string_class = env->FindClass("java/lang/String");
    if (!string_class) return nullptr;
    jobjectArray names = env->NewObjectArray(count, string_class, nullptr);
    env->DeleteLocalRef(string_class);
    if (!names) return nullptr;
    for (int i = 0; i < count; ++i) {
        jstring name = env->NewStringUTF(es_hrv_field_name(i));
        env->SetObjectArrayElement(names, i, name);
        env->DeleteLocalRef(name);
    }
    return names;
}

JNIEXPORT jdoubleArray JNICALL
Java_com_essensor_capture_EssensorCoreBridge_nativeCoreConfig(JNIEnv* env, jclass /*clazz*/) {
    EsCoreConfig c;
    es_core_config(&c);
    // Same order as EssensorCoreBridge.CoreConfig.
    const double out[] = {c.window_seconds, c.recompute_interval_ms, c.heart_min_lag_s, c.heart_max_lag_s,
                          c.resp_min_lag_s, c.resp_max_lag_s, c.min_confidence_for_reliable,
                          c.hrv_window_seconds, c.epoch_seconds};
    const jsize n = sizeof(out) / sizeof(out[0]);
    jdoubleArray result = env->NewDoubleArray(n);
    env->SetDoubleArrayRegion(result, 0, n, out);
    return result;
}

} // extern "C"
