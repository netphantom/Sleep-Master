#ifndef ESSENSOR_CORE_BEAT_DETECTOR_H
#define ESSENSOR_CORE_BEAT_DETECTOR_H

#include <cstddef>
#include <vector>

namespace essensor {

/* Default parameters of BeatDetector::tracked_peaks, a measurement tool for
 * ml/ (SignalProcessor uses peaks(); see signal_processor.cpp). Tuned on MESA
 * subjects 1-20 (22 October 2026, ml/experiments/tune_tracked_peaks.py):
 * best median F1 of PPV and sensitivity over a 3x5x3 grid. The surface is
 * flat for tightness >= 8 (F1 0.880-0.883), so these are not fragile. */
constexpr double kTrackedCandidateFloor = 0.35;
constexpr double kTrackedTightness = 16.0;
constexpr double kTrackedMissPenalty = 0.5;

struct TrackedPeakParams {
    double candidate_floor = kTrackedCandidateFloor; // fraction of the median local maximum
    double tightness = kTrackedTightness;            // lambda: cost of straying from the period
    double miss_penalty = kTrackedMissPenalty;       // mu: cost of skipping one beat
};

struct BeatDetectorResult {
    bool found = false;
    /* RMSSD-like: root mean square of successive differences between
     * consecutive beat-to-beat (or breath-to-breath) intervals, in ms.
     * 0.0 when not found. */
    double variability_ms = 0.0;
    int beat_count = 0;
};

/* Peak detector + short-term variability estimate over an already
 * band-filtered waveform (heart or respiration -- same filtered signal
 * SignalProcessor already computes for PeriodicityEstimator). Requires
 * at least 3 accepted peaks (2 intervals, 1 successive difference) to
 * report a result; a 12s window at physiological rates gives plenty.
 *
 * A pure amplitude threshold (even a robust median-based one) cannot
 * tell a true beat from a same-cycle secondary maximum (e.g. a
 * ballistocardiogram's dicrotic-notch-like bump): on real hardware
 * captures this measurably overcounts beats by ~1.5x, corrupting both
 * the count and the resulting variability (verified against
 * PeriodicityEstimator's independently-validated bpm on real fixtures
 * -- found in code review). expected_interval_s (from the
 * caller's own PeriodicityEstimator result, when available and
 * confident) tightens both the refractory period and the accepted
 * interval band around the already-known dominant cycle length,
 * rejecting most secondary maxima. Pass 0.0 (default) to fall back to
 * the broad physiological band (min_interval_s..max_interval_s) when
 * no confident period estimate exists -- this also means "not found"
 * on pure noise, since noise has no confident PeriodicityEstimator
 * result to seed a hint from. */
class BeatDetector {
public:
    BeatDetector(double sample_rate_hz, double min_interval_s, double max_interval_s);

    BeatDetectorResult analyze(const double* samples, size_t count, double expected_interval_s = 0.0) const;

    /* Times (seconds from the start of the window) of the peaks the same two
     * passes analyze() runs accept: same median-of-local-maxima threshold,
     * same refractory period. Writes at most 'capacity' values and returns
     * how many it wrote. Exists so the training pipeline in ml/ uses the
     * production detector instead of one of its own -- two different
     * detectors at the same point of the chain is a difference between
     * training and production that no test of either can catch. */
    size_t peaks(const double* samples, size_t count, double expected_interval_s,
                 double* out_time_s, size_t capacity) const;

    /* Times (seconds from the start of the window) of the beats chosen by dynamic
     * programming over the local maxima: the sequence that maximises the sum of
     * peak strengths minus the cost of each interval straying from
     * expected_interval_s. With expected_interval_s <= 0 it falls back to peaks().
     * 'params' null means the defaults. Writes at most 'capacity' values and returns
     * how many it wrote.
     *
     * peaks() picks greedily in time: the first local maximum over threshold wins
     * and blocks the next 0.6*T, so a bump arriving just before a real beat erases
     * that beat. Choosing the whole chain at once lets the beat in phase win.
     *
     * One chain per window: a single candidate gives no
     * beats (no interval to follow), two or more with no admissible transition
     * give the strongest one alone, and across a gap longer than 2.8*T only
     * the better side's chain is kept. */
    size_t tracked_peaks(const double* samples, size_t count, double expected_interval_s,
                         double* out_time_s, size_t capacity,
                         const TrackedPeakParams* params = nullptr) const;

private:
    /* Pass 1, shared by collect_peaks() and tracked_peaks(): every local
     * maximum's index and value. Returns their median, 0.0 when there are none. */
    double local_maxima(const double* samples, size_t count, std::vector<size_t>& indices,
                        std::vector<double>& values) const;

    /* Passes 1 and 2, shared by analyze() and peaks(): collects the indices
     * of the accepted peaks. */
    void collect_peaks(const double* samples, size_t count, double expected_interval_s,
                       std::vector<size_t>& out_indices) const;

    double fs_;
    double min_interval_s_;
    double max_interval_s_;
};

} // namespace essensor

#endif // ESSENSOR_CORE_BEAT_DETECTOR_H
