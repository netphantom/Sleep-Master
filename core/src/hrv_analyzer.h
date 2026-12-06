#ifndef ESSENSOR_CORE_HRV_ANALYZER_H
#define ESSENSOR_CORE_HRV_ANALYZER_H

#include <cstddef>

namespace essensor {

/* HRV features of one window. The C mirror is EsHrvFeatures in
 * essensor_core.h: the fields must stay in the same order. */
struct HrvFeatures {
    int available = 0;
    double hr_mean = 0.0;
    double hr_std = 0.0;
    double sdnn_ms = 0.0;
    double rmssd_ms = 0.0;
    double pnn50 = 0.0;
    double ibi_p10_ms = 0.0;
    double ibi_p90_ms = 0.0;
    double ibi_range_ms = 0.0;
    double wv_vlf_energy = 0.0;
    double wv_vlf_cv = 0.0;
    double wv_lf_energy = 0.0;
    double wv_lf_cv = 0.0;
    double wv_hf_energy = 0.0;
    double wv_hf_cv = 0.0;
    double wv_lfhf_log_median = 0.0;
    double wv_lfhf_log_std = 0.0;
    double wv_lfhf_log_drift = 0.0;
    double resp_rate_mean = 0.0;
    double resp_rate_std_ms = 0.0;
    double beat_coverage = 0.0;
};

/* Minimum interval count and minimum coverage for a window to count.
 * Coverage is the fraction of the observed window actually spanned by
 * valid intervals: below 0.5 the series has too many holes for the
 * frequency-domain features to mean anything. */
constexpr size_t kHrvMinIntervals = 8;
constexpr double kHrvMinCoverage = 0.5;

/* Longest stretch of the window allowed to hold no intervals, inside it or at
 * either edge. Coverage alone lets a 130 s hole through, and resampling at
 * 4Hz draws a straight line across it: after a disconnection or a movement
 * stretch the band features would be invented, not measured. 10 s tolerates
 * a few beats rejected out of band; anything longer makes the window
 * unavailable, which also means, by design, no HRV in the first ~4.5 min of
 * a session. */
constexpr double kHrvMaxGapSeconds = 10.0;

/* The intervals are cleaned first (interval_cleaner.h): the ones marked as
 * artifacts take no part in any feature, and the coverage, the minimum count
 * and the hole rule are all measured on the valid ones. The breath intervals
 * are used as they come.
 *
 * window_seconds: the length of the window the intervals were taken from
 * (270.0 in production). It is the denominator of beat_coverage, so a
 * capture far shorter than the window reports available = 0 instead of
 * looking perfectly covered -- measuring coverage against the observed
 * span instead would call 36 seconds of beats a full window.
 *
 * Allocates its own working buffers: it is called once per 30s epoch, not
 * in the 5s poll loop. */
void analyze_hrv(const double* heart_interval_ms, const double* heart_time_s, size_t heart_count,
                 const double* breath_interval_ms, size_t breath_count,
                 double window_seconds, HrvFeatures* out);

} // namespace essensor

#endif // ESSENSOR_CORE_HRV_ANALYZER_H
