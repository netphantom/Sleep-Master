#ifndef ESSENSOR_CORE_MOVEMENT_GATE_H
#define ESSENSOR_CORE_MOVEMENT_GATE_H

#include <cstdint>

namespace essensor {

/* Detects posture/load-change events on channel B (~250 Hz, almost
 * always resting on a stable baseline -- see design doc). Maintains an
 * adaptive baseline (only updated while "quiet") and flags an event
 * when a sample deviates from the baseline beyond a threshold,
 * suppressing HR/RR reliability for a fixed window after the event
 * starts (consistent with the ~30s decay observed on real hardware;
 * back-to-back events extend the window). */
class MovementGate {
public:
    MovementGate(double threshold,
                 double suppression_s,
                 double baseline_tau_s);

    void update(double sample, uint64_t timestamp_ms);
    bool movement_active(uint64_t now_ms) const;

    /* Largest |sample - baseline| observed via update() since the last
     * reset_peak() (or since construction). Unlike movement_active(),
     * this is a continuous magnitude, not a thresholded boolean -- the
     * signal processor exposes it as "movement_intensity" for a caller
     * to aggregate over its own window. */
    double peak_deviation() const;
    void reset_peak();

private:
    double threshold_;
    double suppression_ms_;
    double baseline_tau_s_;

    double baseline_ = 0.0;
    bool baseline_initialized_ = false;
    uint64_t last_update_ms_ = 0;
    uint64_t suppression_until_ms_ = 0;
    double peak_deviation_ = 0.0;
};

} // namespace essensor

#endif // ESSENSOR_CORE_MOVEMENT_GATE_H
