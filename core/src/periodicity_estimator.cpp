#include "periodicity_estimator.h"

#include <cmath>
#include <vector>

namespace essensor {

PeriodicityEstimator::PeriodicityEstimator(double sample_rate_hz, double min_lag_s, double max_lag_s)
    : fs_(sample_rate_hz), min_lag_s_(min_lag_s), max_lag_s_(max_lag_s) {}

PeriodicityResult PeriodicityEstimator::estimate(const double* samples, size_t count) const {
    PeriodicityResult result;

    size_t min_lag = static_cast<size_t>(min_lag_s_ * fs_);
    size_t max_lag = static_cast<size_t>(max_lag_s_ * fs_);
    if (min_lag < 1) min_lag = 1;
    // We need at least some signal beyond the max lag for a meaningful
    // correlation; if the window is too short, shrink the max lag
    // instead of rejecting the estimate outright.
    if (max_lag >= count) {
        if (count < 2) return result;
        max_lag = count - 1;
    }
    if (min_lag >= max_lag) return result;

    double mean = 0.0;
    for (size_t i = 0; i < count; ++i) mean += samples[i];
    mean /= static_cast<double>(count);

    std::vector<double> x(count);
    for (size_t i = 0; i < count; ++i) x[i] = samples[i] - mean;

    double zero_lag = 0.0;
    for (size_t i = 0; i < count; ++i) zero_lag += x[i] * x[i];
    if (zero_lag <= 1e-12) return result; // flat/silent signal

    std::vector<double> ac(max_lag - min_lag + 1);
    for (size_t lag = min_lag; lag <= max_lag; ++lag) {
        double sum = 0.0;
        const size_t n = count - lag;
        for (size_t i = 0; i < n; ++i) {
            sum += x[i] * x[i + lag];
        }
        ac[lag - min_lag] = sum / zero_lag;
    }

    // Find the highest local maximum (not simply the absolute max value,
    // to avoid latching onto the edge of the search window without a
    // real peak).
    bool found_peak = false;
    size_t best_idx = 0;
    double best_val = -1.0;
    for (size_t i = 1; i + 1 < ac.size(); ++i) {
        const bool is_local_max = ac[i] > ac[i - 1] && ac[i] >= ac[i + 1];
        if (is_local_max && ac[i] > best_val) {
            best_val = ac[i];
            best_idx = i;
            found_peak = true;
        }
    }
    if (!found_peak) return result;

    const size_t best_lag = best_idx + min_lag;
    const double lag_s = static_cast<double>(best_lag) / fs_;
    result.found = true;
    result.bpm = 60.0 / lag_s;
    result.confidence = best_val;
    return result;
}

} // namespace essensor
