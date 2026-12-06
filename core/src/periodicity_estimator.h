#ifndef ESSENSOR_CORE_PERIODICITY_ESTIMATOR_H
#define ESSENSOR_CORE_PERIODICITY_ESTIMATOR_H

#include <cstddef>

namespace essensor {

struct PeriodicityResult {
    bool found = false;
    double bpm = 0.0;
    /* Autocorrelation normalized to the peak (roughly 0..1): how clean
     * the periodicity found is. Does not decide reliability on its own
     * -- that's SignalProcessor/MovementGate's job. */
    double confidence = 0.0;
};

/* Estimates a periodic rate (heart or respiration) via brute-force
 * autocorrelation on a window of already band-filtered samples. No FFT:
 * for windows of a few thousand samples (10-15s at 500 Hz) the O(N *
 * lag_range) cost is negligible. */
class PeriodicityEstimator {
public:
    PeriodicityEstimator(double sample_rate_hz, double min_lag_s, double max_lag_s);

    PeriodicityResult estimate(const double* samples, size_t count) const;

private:
    double fs_;
    double min_lag_s_;
    double max_lag_s_;
};

} // namespace essensor

#endif // ESSENSOR_CORE_PERIODICITY_ESTIMATOR_H
