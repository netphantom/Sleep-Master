#include "essensor_core.h"

#include <cmath>

#include "beat_detector.h"
#include "core_config.h"
#include "hrv_analyzer.h"
#include "interval_cleaner.h"
#include "signal_processor.h"

struct EsCoreHandle {
    essensor::SignalProcessor processor;
};

extern "C" {

EsCoreHandle* es_core_create(void) {
    return new EsCoreHandle();
}

void es_core_destroy(EsCoreHandle* handle) {
    delete handle;
}

int es_core_feed(EsCoreHandle* handle, const uint8_t* payload90, int payload_len, uint64_t timestamp_ms) {
    if (!handle) return -1;
    if (!payload90) return -2;
    const bool ok = handle->processor.feed(payload90, static_cast<size_t>(payload_len), timestamp_ms);
    return ok ? 0 : -2;
}

void es_core_get_reading(EsCoreHandle* handle, EsCoreReading* out) {
    if (!out) return;
    if (!handle) {
        *out = EsCoreReading{};
        return;
    }
    const essensor::Reading r = handle->processor.latest_reading();
    out->heart_rate_bpm = r.heart_rate_bpm;
    out->heart_rate_reliable = r.heart_rate_reliable ? 1 : 0;
    out->resp_rate_bpm = r.resp_rate_bpm;
    out->resp_rate_reliable = r.resp_rate_reliable ? 1 : 0;
    out->movement_active = r.movement_active ? 1 : 0;
    out->heart_rate_variability_ms = r.heart_rate_variability_ms;
    out->resp_rate_variability_ms = r.resp_rate_variability_ms;
    out->movement_intensity = r.movement_intensity;
    out->timestamp_ms = r.timestamp_ms;
}

int es_core_get_filtered_signal(EsCoreHandle* handle, int kind, double* out, int capacity) {
    if (!handle || !out || capacity <= 0) return 0;
    return static_cast<int>(handle->processor.get_filtered_signal(kind, out, static_cast<size_t>(capacity)));
}

void es_beat_detector_analyze(const double* samples, int count, double sample_rate_hz,
                               double min_interval_s, double max_interval_s,
                               double expected_interval_s, EsBeatDetectorResult* out) {
    if (!out) return;
    if (!samples || count <= 0) {
        *out = EsBeatDetectorResult{};
        return;
    }
    essensor::BeatDetector detector(sample_rate_hz, min_interval_s, max_interval_s);
    const essensor::BeatDetectorResult r = detector.analyze(
        samples, static_cast<size_t>(count), expected_interval_s);
    out->found = r.found ? 1 : 0;
    out->variability_ms = r.variability_ms;
    out->beat_count = r.beat_count;
}

int es_beat_detector_peaks(const double* samples, int count, double sample_rate_hz,
                           double min_interval_s, double max_interval_s,
                           double expected_interval_s, double* out_time_s, int capacity) {
    if (!samples || !out_time_s || count <= 0 || capacity <= 0) return 0;
    const essensor::BeatDetector detector(sample_rate_hz, min_interval_s, max_interval_s);
    return static_cast<int>(detector.peaks(samples, static_cast<size_t>(count), expected_interval_s,
                                           out_time_s, static_cast<size_t>(capacity)));
}

int es_beat_detector_tracked_peaks(const double* samples, int count, double sample_rate_hz,
                                   double min_interval_s, double max_interval_s,
                                   double expected_interval_s, const EsTrackedPeakParams* params,
                                   double* out_time_s, int capacity) {
    if (!samples || !out_time_s || count <= 0 || capacity <= 0) return 0;
    const essensor::BeatDetector detector(sample_rate_hz, min_interval_s, max_interval_s);
    essensor::TrackedPeakParams p;
    if (params) {
        // Negative or non-finite parameters have no meaning (a negative
        // tightness would reward straying from the period): nothing is written.
        const bool valid = std::isfinite(params->candidate_floor) && params->candidate_floor >= 0.0 &&
                           std::isfinite(params->tightness) && params->tightness >= 0.0 &&
                           std::isfinite(params->miss_penalty) && params->miss_penalty >= 0.0;
        if (!valid) return 0;
        p.candidate_floor = params->candidate_floor;
        p.tightness = params->tightness;
        p.miss_penalty = params->miss_penalty;
    }
    return static_cast<int>(detector.tracked_peaks(samples, static_cast<size_t>(count), expected_interval_s,
                                                   out_time_s, static_cast<size_t>(capacity), &p));
}

void es_tracked_peak_defaults(EsTrackedPeakParams* out) {
    if (!out) return;
    const essensor::TrackedPeakParams defaults;
    out->candidate_floor = defaults.candidate_floor;
    out->tightness = defaults.tightness;
    out->miss_penalty = defaults.miss_penalty;
}

int es_mark_valid_intervals(const double* interval_ms, int count, int neighbours,
                            double max_deviation, uint8_t* valid_out) {
    if (count <= 0) return 0;
    return static_cast<int>(essensor::mark_valid_intervals(
        interval_ms, static_cast<size_t>(count), neighbours > 0 ? static_cast<size_t>(neighbours) : 0,
        max_deviation, valid_out));
}

int es_interval_clean_neighbours(void) { return static_cast<int>(essensor::kIntervalCleanNeighbours); }

double es_interval_clean_max_deviation(void) { return essensor::kIntervalCleanMaxDeviation; }

} // extern "C"

namespace {

void copy_features(const essensor::HrvFeatures& in, EsHrvFeatures* out) {
    out->available = in.available;
#define ES_HRV_COPY_FIELD(name) out->name = in.name;
    ES_HRV_FIELDS(ES_HRV_COPY_FIELD)
#undef ES_HRV_COPY_FIELD
}
} // namespace

void es_hrv_analyze(const double* heart_interval_ms, const double* heart_time_s, int heart_count,
                    const double* breath_interval_ms, int breath_count,
                    double window_seconds, EsHrvFeatures* out) {
    if (!out) return;
    essensor::HrvFeatures features;
    essensor::analyze_hrv(heart_interval_ms, heart_time_s,
                          heart_count > 0 ? static_cast<size_t>(heart_count) : 0,
                          breath_interval_ms,
                          breath_count > 0 ? static_cast<size_t>(breath_count) : 0,
                          window_seconds, &features);
    copy_features(features, out);
}

void es_core_compute_hrv(EsCoreHandle* handle, uint64_t epoch_end_ms, EsHrvFeatures* out) {
    if (!out) return;
    essensor::HrvFeatures features;
    if (handle) handle->processor.compute_hrv(epoch_end_ms, &features);
    copy_features(features, out);
}

int es_core_get_intervals(EsCoreHandle* handle, int kind,
                          double* interval_ms, double* time_s, int capacity) {
    if (!handle || !interval_ms || !time_s || capacity <= 0) return 0;
    return static_cast<int>(handle->processor.intervals(kind, interval_ms, time_s,
                                                        static_cast<size_t>(capacity)));
}

#define ES_HRV_FIELD_NAME(name) #name,
static const char* const kHrvFieldNames[] = {ES_HRV_FIELDS(ES_HRV_FIELD_NAME)};
#undef ES_HRV_FIELD_NAME
static_assert(sizeof(kHrvFieldNames) / sizeof(kHrvFieldNames[0]) == ES_HRV_FIELD_COUNT,
              "ES_HRV_FIELD_COUNT out of step with ES_HRV_FIELDS");

int es_hrv_field_count(void) { return ES_HRV_FIELD_COUNT; }

const char* es_hrv_field_name(int index) {
    return index >= 0 && index < ES_HRV_FIELD_COUNT ? kHrvFieldNames[index] : nullptr;
}

void es_core_config(EsCoreConfig* out) {
    if (!out) return;
    out->window_seconds = essensor::kWindowSeconds;
    out->recompute_interval_ms = static_cast<double>(essensor::kRecomputeIntervalMs);
    out->heart_min_lag_s = essensor::kHeartMinLagS;
    out->heart_max_lag_s = essensor::kHeartMaxLagS;
    out->resp_min_lag_s = essensor::kRespMinLagS;
    out->resp_max_lag_s = essensor::kRespMaxLagS;
    out->min_confidence_for_reliable = essensor::kMinConfidenceForReliable;
    out->hrv_window_seconds = essensor::kHrvWindowSeconds;
    out->epoch_seconds = essensor::kEpochSeconds;
}
