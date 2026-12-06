#ifndef ESSENSOR_CORE_SIGNAL_PROCESSOR_H
#define ESSENSOR_CORE_SIGNAL_PROCESSOR_H

#include <cstdint>
#include <vector>

#include "beat_detector.h"
#include "beat_interval_buffer.h"
#include "biquad.h"
#include "hrv_analyzer.h"
#include "movement_gate.h"
#include "periodicity_estimator.h"
#include "ring_buffer.h"

namespace essensor {

struct Reading {
    double heart_rate_bpm = 0.0;
    bool heart_rate_reliable = false;
    double resp_rate_bpm = 0.0;
    bool resp_rate_reliable = false;
    bool movement_active = false;
    double heart_rate_variability_ms = 0.0;
    double resp_rate_variability_ms = 0.0;
    double movement_intensity = 0.0;
    uint64_t timestamp_ms = 0;
};

/* Orchestrator: receives already-validated 90-byte payloads (BLE
 * framing done upstream), splits channel A (60 bytes/frame, ~500 Hz)
 * and channel B (30 bytes/frame, ~250 Hz, posture detector -- see
 * design doc for the exact offset mapping), and recomputes HR/RR at a
 * fixed cadence. */
class SignalProcessor {
public:
    SignalProcessor();

    /* Returns false if payload_len != 90 (caller should ignore/log). */
    bool feed(const uint8_t* payload90, size_t payload_len, uint64_t timestamp_ms);

    Reading latest_reading() const { return reading_; }

    /* kind: 0 = respiration, 1 = heart. Copies into 'out' (capacity at
     * most 'capacity'), returns how many samples were written. */
    size_t get_filtered_signal(int kind, double* out, size_t capacity) const;

    /* HRV features over the 270s window ending at epoch_end_ms. Called once
     * per epoch by the consumer, not by the 5s recompute loop. */
    void compute_hrv(uint64_t epoch_end_ms, HrvFeatures* out) const;

    /* kind: 0 = respiration, 1 = heart (the same constants
     * get_filtered_signal uses). For diagnostics and for measuring beat
     * coverage on the real fixtures. */
    size_t intervals(int kind, double* interval_ms, double* time_s, size_t capacity) const;

private:
    void maybe_recompute(uint64_t timestamp_ms);
    void recompute(uint64_t timestamp_ms);

    RingBuffer<double> channel_a_;
    MovementGate movement_gate_;

    uint64_t last_compute_ms_ = 0;
    bool has_last_compute_ = false;

    std::vector<double> last_resp_signal_;
    std::vector<double> last_heart_signal_;

    Reading reading_;

    BeatIntervalBuffer heart_intervals_{1024, 0.35, 1.3};
    BeatIntervalBuffer breath_intervals_{256, 1.67, 8.33};
    uint64_t first_timestamp_ms_ = 0;
    bool has_first_timestamp_ = false;
    uint64_t last_frame_ms_ = 0;
    bool has_last_frame_ = false;
};

} // namespace essensor

#endif // ESSENSOR_CORE_SIGNAL_PROCESSOR_H
