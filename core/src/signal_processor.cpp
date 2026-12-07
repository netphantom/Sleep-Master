#include "signal_processor.h"
#include "core_config.h"

#include <algorithm>
#include <array>

namespace essensor {

namespace {

constexpr double kFsChannelA = 500.0;          // samples/s, channel A (measured on real hardware)
constexpr size_t kChannelASamplesPerFrame = 60; // 90-byte payload minus 30 channel B
constexpr size_t kChannelBSamplesPerFrame = 30;

constexpr double kRingBufferASeconds = 20.0;    // margin above the computation window
constexpr size_t kRingBufferACapacity = static_cast<size_t>(kRingBufferASeconds * kFsChannelA);

constexpr size_t kWindowSamples = static_cast<size_t>(kWindowSeconds * kFsChannelA);

// Frames arrive every 90-150ms. A silence this long is a BLE disconnection or
// a service restart: the samples and intervals before it must not be joined
// to the ones after it (spec, error handling).
constexpr uint64_t kFrameGapResetMs = 5000;
// A frame this much older than the last one means the wall clock was set back
// (the same tolerance as MovementGate's): arrival jitter stays well under it.
constexpr uint64_t kClockSetBackMs = 1000;

// Enough to cover the 270 s window at the top of each band (171 bpm -> 770
// beats, 36 breaths/min -> 162 breaths); must match the buffers in the header.
constexpr size_t kHrvMaxIntervals = 1024;
constexpr size_t kHrvMaxBreathIntervals = 256;

constexpr double kMovementThreshold = 8.0;      // channel-B byte units relative to baseline
constexpr double kMovementSuppressionS = 40.0;  // ~30s decay observed + margin
constexpr double kMovementBaselineTauS = 5.0;

// Offsets (0-based) of the 30 "channel B" bytes within the 90-byte
// payload, determined empirically on real hardware (near-zero standard
// deviation at rest, spike+decay of ~30s on posture changes -- see
// design doc). All other 60 offsets are channel A.
constexpr std::array<int, 30> kChannelBOffsets = {
    2, 3, 9, 13, 14, 17, 26, 29, 31, 36,
    37, 43, 45, 49, 50, 53, 56, 58, 61, 63,
    67, 68, 69, 70, 74, 75, 80, 81, 86, 89
};

// Channel of each of the 90 payload offsets, computed at compile time: a
// lookup per byte instead of a search through the 30 offsets.
constexpr std::array<bool, 90> kIsChannelB = [] {
    std::array<bool, 90> table{};
    for (int o : kChannelBOffsets) table[static_cast<size_t>(o)] = true;
    return table;
}();

bool is_channel_b_offset(int offset) {
    return kIsChannelB[static_cast<size_t>(offset)];
}

// Forward-backward filtering (approximates the zero-phase filtfilt used
// in the Python prototype) over a buffered window. Does not replicate
// scipy's mirror padding: transients at the window edges are a known,
// accepted risk (see design doc / integration tests).
std::vector<double> filtfilt_like(BandFilter filter, const std::vector<double>& x) {
    std::vector<double> y(x.size());
    filter.reset();
    for (size_t i = 0; i < x.size(); ++i) y[i] = filter.process(x[i]);
    std::reverse(y.begin(), y.end());
    filter.reset();
    std::vector<double> z(x.size());
    for (size_t i = 0; i < y.size(); ++i) z[i] = filter.process(y[i]);
    std::reverse(z.begin(), z.end());
    return z;
}

} // namespace

SignalProcessor::SignalProcessor()
    : channel_a_(kRingBufferACapacity),
      movement_gate_(kMovementThreshold, kMovementSuppressionS, kMovementBaselineTauS) {}

bool SignalProcessor::feed(const uint8_t* payload90, size_t payload_len, uint64_t timestamp_ms) {
    if (!has_first_timestamp_) {
        first_timestamp_ms_ = timestamp_ms;
        has_first_timestamp_ = true;
    }
    if (payload_len != 90) return false;

    const bool clock_set_back = has_last_frame_ && timestamp_ms + kClockSetBackMs < last_frame_ms_;
    if (clock_set_back) {
        // Times are kept relative to the first frame: start them again from
        // here, so nothing before the jump is mixed with what comes after and
        // the relative time cannot underflow. The buffers are cleared below.
        first_timestamp_ms_ = timestamp_ms;
    }
    if (clock_set_back || (has_last_frame_ && timestamp_ms > last_frame_ms_ + kFrameGapResetMs)) {
        channel_a_.clear();
        heart_intervals_.reset();
        breath_intervals_.reset();
        last_heart_signal_.clear();
        last_resp_signal_.clear();
        has_last_compute_ = false;
        // The reading in hand predates the gap: it must not stay "reliable"
        // while the window fills again.
        reading_.heart_rate_reliable = false;
        reading_.resp_rate_reliable = false;
    }
    last_frame_ms_ = timestamp_ms;
    has_last_frame_ = true;

    // Distributes per-sample timestamps across the nominal frame span
    // (~120ms, 60 channel-A samples / 30 channel-B samples) using the
    // known sample rate, without needing to know the next frame's
    // timestamp (streaming, not batch).
    const double a_step_ms = 1000.0 / kFsChannelA;
    const double frame_span_ms = kChannelASamplesPerFrame * a_step_ms;
    const double b_step_ms = frame_span_ms / kChannelBSamplesPerFrame;

    int a_index = 0;
    int b_index = 0;
    for (int offset = 0; offset < 90; ++offset) {
        const double value = static_cast<double>(payload90[offset]);
        if (is_channel_b_offset(offset)) {
            const uint64_t sample_ts = timestamp_ms + static_cast<uint64_t>(b_index * b_step_ms);
            movement_gate_.update(value, sample_ts);
            ++b_index;
        } else {
            const uint64_t sample_ts = timestamp_ms + static_cast<uint64_t>(a_index * a_step_ms);
            channel_a_.push(value, sample_ts);
            ++a_index;
        }
    }

    maybe_recompute(timestamp_ms);
    return true;
}

void SignalProcessor::maybe_recompute(uint64_t timestamp_ms) {
    if (!has_last_compute_) {
        last_compute_ms_ = timestamp_ms;
        has_last_compute_ = true;
        return;
    }
    if (timestamp_ms < last_compute_ms_ ||
        timestamp_ms - last_compute_ms_ < kRecomputeIntervalMs) {
        return;
    }
    last_compute_ms_ = timestamp_ms;
    recompute(timestamp_ms);
}

void SignalProcessor::recompute(uint64_t timestamp_ms) {
    reading_.timestamp_ms = timestamp_ms;
    reading_.movement_active = movement_gate_.movement_active(timestamp_ms);
    reading_.movement_intensity = movement_gate_.peak_deviation();
    movement_gate_.reset_peak();

    if (channel_a_.size() < kWindowSamples) {
        // Not enough data yet for a full window: no rate to vouch for.
        reading_.heart_rate_reliable = false;
        reading_.resp_rate_reliable = false;
        return;
    }

    std::vector<double> window(kWindowSamples);
    channel_a_.copy_last(kWindowSamples, window.data());

    last_resp_signal_ = filtfilt_like(make_resp_band_filter(), window);
    last_heart_signal_ = filtfilt_like(make_heart_band_filter(), window);

    PeriodicityEstimator heart_est(kFsChannelA, kHeartMinLagS, kHeartMaxLagS);
    PeriodicityEstimator resp_est(kFsChannelA, kRespMinLagS, kRespMaxLagS);

    const PeriodicityResult heart = heart_est.estimate(last_heart_signal_.data(), last_heart_signal_.size());
    const PeriodicityResult resp = resp_est.estimate(last_resp_signal_.data(), last_resp_signal_.size());

    const bool quiet = !reading_.movement_active;

    if (heart.found && heart.confidence >= kMinConfidenceForReliable) {
        reading_.heart_rate_bpm = heart.bpm;
        reading_.heart_rate_reliable = quiet;
    } else {
        reading_.heart_rate_reliable = false;
    }

    if (resp.found && resp.confidence >= kMinConfidenceForReliable) {
        reading_.resp_rate_bpm = resp.bpm;
        reading_.resp_rate_reliable = quiet;
    } else {
        reading_.resp_rate_reliable = false;
    }

    // Only attempt beat-level variability when PeriodicityEstimator
    // already found a confident dominant period -- that period seeds
    // BeatDetector's refractory/acceptance band (rejects same-cycle
    // secondary maxima that a plain amplitude threshold can't tell
    // apart from real beats), and doubles as the noise gate: pure noise
    // never reaches kMinConfidenceForReliable, so it never gets a
    // fabricated variability value either.
    BeatDetector heart_beat_est(kFsChannelA, kHeartMinLagS, kHeartMaxLagS);
    BeatDetector resp_beat_est(kFsChannelA, kRespMinLagS, kRespMaxLagS);

    if (heart.found && heart.confidence >= kMinConfidenceForReliable) {
        const BeatDetectorResult heart_var = heart_beat_est.analyze(
            last_heart_signal_.data(), last_heart_signal_.size(), 60.0 / heart.bpm);
        reading_.heart_rate_variability_ms = heart_var.found ? heart_var.variability_ms : 0.0;
    } else {
        reading_.heart_rate_variability_ms = 0.0;
    }

    if (resp.found && resp.confidence >= kMinConfidenceForReliable) {
        const BeatDetectorResult resp_var = resp_beat_est.analyze(
            last_resp_signal_.data(), last_resp_signal_.size(), 60.0 / resp.bpm);
        reading_.resp_rate_variability_ms = resp_var.found ? resp_var.variability_ms : 0.0;
    } else {
        reading_.resp_rate_variability_ms = 0.0;
    }

    // Peak times in seconds from the start of the session. recompute() only
    // gets here with a full kWindowSamples window (it returns early
    // otherwise), so the window always starts exactly kWindowSeconds back.
    // The buffers drop peaks they have already seen, which is what makes
    // overlapping recompute windows safe to feed.
    const double window_start_s =
        (static_cast<double>(timestamp_ms - first_timestamp_ms_) / 1000.0) - kWindowSeconds;
    std::vector<double> peak_times(64);

    // The heart interval series uses the greedy peaks(), like the breath one.
    // BeatDetector::tracked_peaks (dynamic programming over the peak chain)
    // was tried here on 22 October 2026 and taken out: no measurable gain on
    // the sleep-stage model, and on beats with two near-equal bumps it hops
    // between them where the greedy one consistently takes the first (spec
    // 2026-10-17-beat-tracking-detector-design.md). It stays in BeatDetector
    // as a measurement tool for ml/.
    if (heart.found && heart.confidence >= kMinConfidenceForReliable) {
        const size_t n = heart_beat_est.peaks(last_heart_signal_.data(), last_heart_signal_.size(),
                                              60.0 / heart.bpm, peak_times.data(), peak_times.size());
        for (size_t i = 0; i < n; ++i) heart_intervals_.push(window_start_s + peak_times[i]);
    }
    if (resp.found && resp.confidence >= kMinConfidenceForReliable) {
        const size_t n = resp_beat_est.peaks(last_resp_signal_.data(), last_resp_signal_.size(),
                                             60.0 / resp.bpm, peak_times.data(), peak_times.size());
        for (size_t i = 0; i < n; ++i) breath_intervals_.push(window_start_s + peak_times[i]);
    }
}

void SignalProcessor::compute_hrv(uint64_t epoch_end_ms, HrvFeatures* out) const {
    if (!out) return;
    *out = HrvFeatures{};
    if (!has_first_timestamp_ || epoch_end_ms < first_timestamp_ms_) return;

    const double end_s = static_cast<double>(epoch_end_ms - first_timestamp_ms_) / 1000.0;
    const double from_s = end_s - kHrvWindowSeconds;

    std::vector<double> heart_interval_ms(kHrvMaxIntervals), heart_time_s(kHrvMaxIntervals);
    std::vector<double> breath_interval_ms(kHrvMaxBreathIntervals), breath_time_s(kHrvMaxBreathIntervals);
    const size_t heart_n = heart_intervals_.snapshot(heart_interval_ms.data(), heart_time_s.data(),
                                                     heart_interval_ms.size(), from_s, end_s);
    const size_t breath_n = breath_intervals_.snapshot(breath_interval_ms.data(), breath_time_s.data(),
                                                       breath_interval_ms.size(), from_s, end_s);
    analyze_hrv(heart_interval_ms.data(), heart_time_s.data(), heart_n,
                breath_interval_ms.data(), breath_n, kHrvWindowSeconds, out);
}

size_t SignalProcessor::intervals(int kind, double* interval_ms, double* time_s, size_t capacity) const {
    const BeatIntervalBuffer& buffer = (kind == 1) ? heart_intervals_ : breath_intervals_;
    return buffer.snapshot(interval_ms, time_s, capacity, -1.0, 1e9);
}

size_t SignalProcessor::get_filtered_signal(int kind, double* out, size_t capacity) const {
    const std::vector<double>& src = (kind == 1) ? last_heart_signal_ : last_resp_signal_;
    // The most recent samples, oldest to newest, as the header promises.
    const size_t n = std::min(capacity, src.size());
    std::copy(src.end() - static_cast<std::ptrdiff_t>(n), src.end(), out);
    return n;
}

} // namespace essensor
