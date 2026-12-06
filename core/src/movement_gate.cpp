#include "movement_gate.h"

#include <algorithm>
#include <cmath>

namespace essensor {

namespace {
// Out-of-order samples within a frame span at most ~120 ms.
constexpr uint64_t kClockJumpBackMs = 1000;
}

MovementGate::MovementGate(double threshold, double suppression_s, double baseline_tau_s)
    : threshold_(threshold),
      suppression_ms_(suppression_s * 1000.0),
      baseline_tau_s_(baseline_tau_s) {}

void MovementGate::update(double sample, uint64_t timestamp_ms) {
    if (!baseline_initialized_) {
        baseline_ = sample;
        baseline_initialized_ = true;
        last_update_ms_ = timestamp_ms;
        return;
    }

    // A wall clock set back by more than a frame's spread: restart the timing
    // from here rather than keep a suppression window and a last update that
    // sit in the future (movement stuck "active", baseline frozen).
    if (timestamp_ms + kClockJumpBackMs < last_update_ms_) {
        last_update_ms_ = timestamp_ms;
        suppression_until_ms_ = 0;
    }

    const bool currently_suppressed = timestamp_ms < suppression_until_ms_;
    const double deviation = std::fabs(sample - baseline_);

    if (deviation > peak_deviation_) {
        peak_deviation_ = deviation;
    }

    if (deviation > threshold_) {
        // New event (or continuation): extends/restarts the suppression
        // window from this instant, so back-to-back events (e.g.
        // turning to the right side and then immediately to the left)
        // stay covered without a gap of "reliable" in between.
        // max(): an out-of-order sample must not shorten the window.
        suppression_until_ms_ = std::max(suppression_until_ms_,
                                         timestamp_ms + static_cast<uint64_t>(suppression_ms_));
    } else if (!currently_suppressed) {
        // Only update the baseline while quiet: during an event the
        // baseline stays frozen at its pre-event value.
        // A sample stamped before the previous one (the last channel-B
        // samples of a frame run up to ~116 ms past its arrival) carries no
        // elapsed time: the unsigned difference would wrap around.
        if (timestamp_ms > last_update_ms_) {
            const double dt_s = static_cast<double>(timestamp_ms - last_update_ms_) / 1000.0;
            const double alpha = 1.0 - std::exp(-dt_s / baseline_tau_s_);
            baseline_ += alpha * (sample - baseline_);
        }
    }

    if (timestamp_ms > last_update_ms_) last_update_ms_ = timestamp_ms;
}

bool MovementGate::movement_active(uint64_t now_ms) const {
    return now_ms < suppression_until_ms_;
}

double MovementGate::peak_deviation() const {
    return peak_deviation_;
}

void MovementGate::reset_peak() {
    peak_deviation_ = 0.0;
}

} // namespace essensor
