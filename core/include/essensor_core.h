#ifndef ESSENSOR_CORE_H
#define ESSENSOR_CORE_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/*
 * Public API of the shared DSP core (Android/iOS via JNI/Swift interop).
 *
 * The caller is responsible for raw BLE framing/parsing (header,
 * checksum, footer -- see the BLE protocol notes) and passes
 * es_core_feed() only 90-byte payloads that are already validated
 * (checksum OK). The core does NOT know the BLE protocol, only the
 * 90-byte payload format (60 bytes high-amplitude channel A, 30 bytes
 * channel B posture-change detector -- see the design doc for the exact
 * offset mapping).
 */

typedef struct EsCoreHandle EsCoreHandle;

typedef struct {
    double heart_rate_bpm;      /* 0.0 if not yet available/reliable */
    int heart_rate_reliable;    /* 0/1 */
    double resp_rate_bpm;       /* 0.0 if not yet available/reliable */
    int resp_rate_reliable;     /* 0/1 */
    int movement_active;        /* 0/1: a recent posture-change event is in progress */
    double heart_rate_variability_ms; /* RMSSD-like, 0.0 if not available */
    double resp_rate_variability_ms;  /* RMSSD-like, 0.0 if not available */
    double movement_intensity;        /* peak deviation since the last recompute cycle */
    uint64_t timestamp_ms;      /* timestamp of the last update to this reading */
} EsCoreReading;

typedef struct {
    int found;
    double variability_ms;
    int beat_count;
} EsBeatDetectorResult;

/*
 * The 20 HRV values of one window, in array order: the one list every copy
 * is generated from (EsHrvFeatures, essensor::HrvFeatures, the copy between
 * them, the JNI array) or checked against at run time through
 * es_hrv_field_name (ml/, the app). Adding or reordering a field here
 * changes the model's inputs: retrain.
 */
#define ES_HRV_FIELDS(X) \
    X(hr_mean) \
    X(hr_std) \
    X(sdnn_ms) \
    X(rmssd_ms) \
    X(pnn50) \
    X(ibi_p10_ms) \
    X(ibi_p90_ms) \
    X(ibi_range_ms) \
    X(wv_vlf_energy) \
    X(wv_vlf_cv) \
    X(wv_lf_energy) \
    X(wv_lf_cv) \
    X(wv_hf_energy) \
    X(wv_hf_cv) \
    X(wv_lfhf_log_median) \
    X(wv_lfhf_log_std) \
    X(wv_lfhf_log_drift) \
    X(resp_rate_mean) \
    X(resp_rate_std_ms) \
    X(beat_coverage)
#define ES_HRV_FIELD_COUNT 20

/*
 * HRV features of one window (270s = 9 epochs). C mirror of
 * essensor::HrvFeatures: both are generated from ES_HRV_FIELDS.
 * available = 0 means "unusable window": every field but beat_coverage is
 * 0.0 and the consumer must drop the epoch rather than read it as a
 * measurement of zero. beat_coverage is still reported, as a diagnostic of
 * why the window was rejected (it may be above 0.5 when a hole was the
 * reason).
 */
#define ES_HRV_DECLARE_C_FIELD(name) double name;
typedef struct {
    int available;
    ES_HRV_FIELDS(ES_HRV_DECLARE_C_FIELD)
} EsHrvFeatures;
#undef ES_HRV_DECLARE_C_FIELD

/* Number of ES_HRV_FIELDS entries, and the name (snake_case) of the i-th;
 * null outside 0..count-1. 'available' is not among them. */
int es_hrv_field_count(void);
const char* es_hrv_field_name(int index);

/*
 * Constants of the core that ml/ and the app also use: read them from here
 * instead of copying them.
 */
typedef struct {
    double window_seconds;            /* analysis window of the rates (12 s) */
    double recompute_interval_ms;     /* how often the reading is recomputed */
    double heart_min_lag_s, heart_max_lag_s; /* beat period band */
    double resp_min_lag_s, resp_max_lag_s;   /* breath period band */
    double min_confidence_for_reliable;
    double hrv_window_seconds;        /* HRV window, ending with the epoch */
    double epoch_seconds;             /* one stage epoch */
} EsCoreConfig;

/* Writes the core's constants into *out (no-op if out is null). */
void es_core_config(EsCoreConfig* out);

/*
 * Marks each beat interval as valid (1) or artifact (0): one deviating more
 * than max_deviation (fraction) from the median of the 'neighbours' intervals
 * centred on it. analyze_hrv applies this to its input, so es_hrv_analyze
 * callers do not need to; it is exposed so ml/ can measure the cleaning on
 * the reference series with the very same function. Returns the number of
 * valid intervals; 0 and nothing written for a null pointer or count <= 0.
 */
int es_mark_valid_intervals(const double* interval_ms, int count, int neighbours,
                            double max_deviation, uint8_t* valid_out);

/* The values analyze_hrv uses, so ml/ measures the production setting. */
int es_interval_clean_neighbours(void);
double es_interval_clean_max_deviation(void);

/*
 * Pure function: used both by the core (over the contents of its own
 * interval buffers) and by the training pipeline in ml/ through ctypes,
 * over the intervals derived from the MESA ECG. One implementation for
 * both: parity between training and production is a property of the
 * design, not a check to repeat.
 *
 * heart_time_s: instant (in seconds, arbitrary origin but shared across
 * the whole series) of the peak closing each interval.
 * window_seconds: length of the window the intervals come from (270.0 in
 * production); it is the denominator of beat_coverage.
 */
void es_hrv_analyze(const double* heart_interval_ms, const double* heart_time_s, int heart_count,
                    const double* breath_interval_ms, int breath_count,
                    double window_seconds, EsHrvFeatures* out);

/*
 * Direct access to BeatDetector for offline analysis (e.g. the ml/
 * training pipeline), where the caller already has its own filtered
 * waveform and doesn't want to go through the BLE-payload-based
 * SignalProcessor pipeline. Mirrors essensor::BeatDetector::analyze()
 * exactly -- same tested code the production pipeline uses, not a
 * reimplementation. expected_interval_s: pass 0.0 for the broad
 * physiological band, or a period hint (seconds) to tighten the
 * refractory/acceptance band -- see beat_detector.h's doc comment.
 */
void es_beat_detector_analyze(const double* samples, int count, double sample_rate_hz,
                               double min_interval_s, double max_interval_s,
                               double expected_interval_s, EsBeatDetectorResult* out);

/*
 * Times (seconds from the start of the window) of the peaks
 * es_beat_detector_analyze accepts internally. Exists so the training
 * pipeline uses the production detector instead of one of its own: two
 * different detectors at the same point of the chain is a difference
 * between training and production that no test of either can catch.
 * Writes at most 'capacity' values and returns how many it wrote.
 */
int es_beat_detector_peaks(const double* samples, int count, double sample_rate_hz,
                           double min_interval_s, double max_interval_s,
                           double expected_interval_s, double* out_time_s, int capacity);

/* Parameters of es_beat_detector_tracked_peaks, mirroring
 * essensor::TrackedPeakParams field by field. */
typedef struct {
    double candidate_floor; /* fraction of the median local maximum */
    double tightness;       /* cost of an interval straying from the period */
    double miss_penalty;    /* cost of skipping one beat */
} EsTrackedPeakParams;

/*
 * Times (seconds from the start of the window) of the beats
 * essensor::BeatDetector::tracked_peaks chooses: the chain of local maxima
 * that best follows expected_interval_s, picked by dynamic programming
 * instead of greedily. Same contract as es_beat_detector_peaks. params null
 * means the defaults; passing them explicitly exists for the tuning in ml/.
 * Negative or non-finite parameters return 0 without writing. Writes at
 * most 'capacity' values and returns how many it wrote.
 */
int es_beat_detector_tracked_peaks(const double* samples, int count, double sample_rate_hz,
                                   double min_interval_s, double max_interval_s,
                                   double expected_interval_s, const EsTrackedPeakParams* params,
                                   double* out_time_s, int capacity);

/* Writes the default parameters of es_beat_detector_tracked_peaks into *out
 * (no-op if out is null). */
void es_tracked_peak_defaults(EsTrackedPeakParams* out);

/* kind for es_core_get_filtered_signal() */
#define ES_CORE_SIGNAL_RESP 0
#define ES_CORE_SIGNAL_HEART 1

EsCoreHandle* es_core_create(void);
void es_core_destroy(EsCoreHandle* handle);

/*
 * payload_len must be 90 (malformed frames should be dropped upstream by
 * the native BLE framing layer). Returns 0 if accepted, -1 if handle is
 * null, -2 if payload_len != 90.
 */
int es_core_feed(EsCoreHandle* handle, const uint8_t* payload90, int payload_len, uint64_t timestamp_ms);

/* Copies the latest computed reading into *out. out must not be null. */
void es_core_get_reading(EsCoreHandle* handle, EsCoreReading* out);

/*
 * Copies up to 'capacity' of the most recent samples of the requested
 * filtered signal (kind = ES_CORE_SIGNAL_RESP or ES_CORE_SIGNAL_HEART)
 * into 'out', oldest to newest. Returns the number of samples actually
 * written (may be < capacity if not enough are available yet).
 */
int es_core_get_filtered_signal(EsCoreHandle* handle, int kind, double* out, int capacity);

/*
 * Device path: takes the snapshot of the 270s window ending at
 * epoch_end_ms from the core's interval buffers and passes it to
 * es_hrv_analyze. Called once per epoch.
 */
void es_core_compute_hrv(EsCoreHandle* handle, uint64_t epoch_end_ms, EsHrvFeatures* out);

/*
 * Accumulated intervals, for diagnostics and for measuring beat coverage
 * on the real fixtures. kind = ES_CORE_SIGNAL_HEART or
 * ES_CORE_SIGNAL_RESP. Returns how many it wrote.
 */
int es_core_get_intervals(EsCoreHandle* handle, int kind,
                          double* interval_ms, double* time_s, int capacity);

#ifdef __cplusplus
}
#endif

#endif /* ESSENSOR_CORE_H */
