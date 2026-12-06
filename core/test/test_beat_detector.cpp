#include <algorithm>
#include <cmath>
#include <utility>
#include <vector>

#include <gtest/gtest.h>

#include "beat_detector.h"
#include "essensor_core.h"

using essensor::BeatDetector;
using essensor::BeatDetectorResult;

namespace {
constexpr double kFs = 500.0;

// Sum of narrow Gaussian pulses centered at the given times (ms), over a
// signal of the given total duration (ms) sampled at kFs.
std::vector<double> pulses_at(const std::vector<double>& peak_times_ms, double duration_ms) {
    const size_t n = static_cast<size_t>(duration_ms / 1000.0 * kFs);
    std::vector<double> x(n, 0.0);
    constexpr double sigma_ms = 15.0;
    for (size_t i = 0; i < n; ++i) {
        const double t_ms = static_cast<double>(i) / kFs * 1000.0;
        double v = 0.0;
        for (double peak_ms : peak_times_ms) {
            const double d = (t_ms - peak_ms) / sigma_ms;
            v += std::exp(-0.5 * d * d);
        }
        x[i] = v;
    }
    return x;
}

// Like pulses_at, but each pulse has its own amplitude: {time_ms, amplitude}.
std::vector<double> pulses_with_amplitude(const std::vector<std::pair<double, double>>& peaks_ms_amp,
                                          double duration_ms) {
    const size_t n = static_cast<size_t>(duration_ms / 1000.0 * kFs);
    std::vector<double> x(n, 0.0);
    constexpr double sigma_ms = 15.0;
    for (size_t i = 0; i < n; ++i) {
        const double t_ms = static_cast<double>(i) / kFs * 1000.0;
        double v = 0.0;
        for (const auto& [peak_ms, amplitude] : peaks_ms_amp) {
            const double d = (t_ms - peak_ms) / sigma_ms;
            v += amplitude * std::exp(-0.5 * d * d);
        }
        x[i] = v;
    }
    return x;
}

// Beats every 800 ms from 400 to 11600 ms (15), except the one at 'skip_ms' if > 0.
std::vector<double> regular_beats_ms(double skip_ms = -1.0) {
    std::vector<double> beats;
    for (double t = 400.0; t <= 11600.0; t += 800.0) {
        if (t != skip_ms) beats.push_back(t);
    }
    return beats;
}

std::vector<double> tracked(const std::vector<double>& x, double expected_s,
                            const essensor::TrackedPeakParams* params = nullptr, size_t capacity = 64) {
    const BeatDetector detector(kFs, 0.35, 1.3);
    std::vector<double> times(capacity, -1.0);
    const size_t n = detector.tracked_peaks(x.data(), x.size(), expected_s, times.data(), capacity, params);
    times.resize(n);
    return times;
}

bool has_peak_near(const std::vector<double>& times_s, double target_s, double tolerance_s) {
    for (double t : times_s) {
        if (std::fabs(t - target_s) <= tolerance_s) return true;
    }
    return false;
}
}

TEST(BeatDetector, RegularSpacingGivesNearZeroVariability) {
    // Peaks 800ms apart, perfectly regular. Shifted off t=0 so the first
    // peak isn't sitting on the window's boundary sample (the local-max
    // search needs a neighbor on both sides, same convention as
    // PeriodicityEstimator's own interior-only search).
    const std::vector<double> peaks_ms = {400, 1200, 2000, 2800, 3600, 4400};
    const std::vector<double> x = pulses_at(peaks_ms, 4900.0);

    BeatDetector detector(kFs, 0.35, 1.3); // heart band, same bounds as PeriodicityEstimator
    const BeatDetectorResult r = detector.analyze(x.data(), x.size());

    ASSERT_TRUE(r.found);
    EXPECT_EQ(r.beat_count, 6);
    EXPECT_NEAR(r.variability_ms, 0.0, 5.0);
}

TEST(BeatDetector, KnownIrregularSpacingMatchesHandComputedRmssd) {
    // Intervals: 800, 800, 900, 800, 800 ms -> successive diffs: 0, 100, -100, 0
    // RMSSD = sqrt(mean(0^2, 100^2, 100^2, 0^2)) = sqrt(5000) ~= 70.71 ms
    // (shifted off t=0 for the same boundary reason as the test above)
    const std::vector<double> peaks_ms = {400, 1200, 2000, 2900, 3700, 4500};
    const std::vector<double> x = pulses_at(peaks_ms, 5000.0);

    BeatDetector detector(kFs, 0.35, 1.3);
    const BeatDetectorResult r = detector.analyze(x.data(), x.size());

    ASSERT_TRUE(r.found);
    EXPECT_EQ(r.beat_count, 6);
    EXPECT_NEAR(r.variability_ms, 70.71, 5.0);
}

TEST(BeatDetector, FlatSignalNotFound) {
    const std::vector<double> x(static_cast<size_t>(12.0 * kFs), 0.0);
    BeatDetector detector(kFs, 0.35, 1.3);
    const BeatDetectorResult r = detector.analyze(x.data(), x.size());
    EXPECT_FALSE(r.found);
    EXPECT_EQ(r.variability_ms, 0.0);
}

TEST(BeatDetector, TooFewBeatsNotFound) {
    // Only two peaks -> one interval -> zero successive differences -> not enough for RMSSD.
    const std::vector<double> peaks_ms = {0, 800};
    const std::vector<double> x = pulses_at(peaks_ms, 1200.0);
    BeatDetector detector(kFs, 0.35, 1.3);
    const BeatDetectorResult r = detector.analyze(x.data(), x.size());
    EXPECT_FALSE(r.found);
}

TEST(BeatDetector, CApiMatchesCppApiOnKnownIrregularSpacing) {
    const std::vector<double> peaks_ms = {400, 1200, 2000, 2900, 3700, 4500};
    const std::vector<double> x = pulses_at(peaks_ms, 5000.0);

    EsBeatDetectorResult result;
    es_beat_detector_analyze(x.data(), static_cast<int>(x.size()), kFs, 0.35, 1.3, 0.0, &result);

    ASSERT_TRUE(result.found);
    EXPECT_EQ(result.beat_count, 6);
    EXPECT_NEAR(result.variability_ms, 70.71, 5.0);
}

TEST(BeatDetector, PeaksMatchTheCountAnalyzeReports) {
    // The same fixture as KnownIrregularSpacingMatchesHandComputedRmssd:
    // intervals of 800/800/900/800/800ms.
    const std::vector<double> peaks_ms = {400, 1200, 2000, 2900, 3700, 4500};
    const std::vector<double> x = pulses_at(peaks_ms, 5000.0);
    const essensor::BeatDetector detector(kFs, 0.35, 1.3);

    std::vector<double> times(16, -1.0);
    const size_t written = detector.peaks(x.data(), x.size(), 0.0, times.data(), times.size());

    ASSERT_EQ(written, 6u);
    for (size_t i = 0; i < written; ++i) {
        EXPECT_NEAR(times[i], peaks_ms[i] / 1000.0, 0.01) << "picco " << i;
    }
    EXPECT_EQ(detector.analyze(x.data(), x.size(), 0.0).beat_count, static_cast<int>(written));
}

TEST(BeatDetector, PeaksRespectsCapacityWithoutOverrunning) {
    const std::vector<double> peaks_ms = {400, 1200, 2000, 2900, 3700, 4500};
    const std::vector<double> x = pulses_at(peaks_ms, 5000.0);
    const essensor::BeatDetector detector(kFs, 0.35, 1.3);

    std::vector<double> times(3, -1.0);
    const size_t written = detector.peaks(x.data(), x.size(), 0.0, times.data(), 2);

    EXPECT_EQ(written, 2u);
    EXPECT_DOUBLE_EQ(times[2], -1.0) << "must not write past the declared capacity";
}

TEST(BeatDetectorTracked, RegularSpacingFindsEveryBeat) {
    const std::vector<double> beats = regular_beats_ms();
    const std::vector<double> times = tracked(pulses_at(beats, 12000.0), 0.8);

    ASSERT_EQ(times.size(), 15u);
    for (size_t i = 0; i < times.size(); ++i) {
        EXPECT_NEAR(times[i], beats[i] / 1000.0, 0.01) << "picco " << i;
    }
}

namespace {
// Beats of amplitude 1.0 every 800 ms; a disturbance of amplitude 0.8 250 ms before
// every third beat. The greedy detector accepts the disturbance (550 ms after the
// previous beat, past the 0.6*T = 480 ms refractory period) and then blocks the beat.
std::vector<double> early_bump_signal(std::vector<double>* bumps_ms) {
    std::vector<std::pair<double, double>> pulses;
    const std::vector<double> beats = regular_beats_ms();
    for (size_t i = 0; i < beats.size(); ++i) {
        pulses.emplace_back(beats[i], 1.0);
        if (i % 3 == 1) {
            pulses.emplace_back(beats[i] - 250.0, 0.8);
            bumps_ms->push_back(beats[i] - 250.0);
        }
    }
    return pulses_with_amplitude(pulses, 12000.0);
}
}

TEST(BeatDetectorTracked, EarlyBumpFoolsGreedyButNotTracking) {
    std::vector<double> bumps_ms;
    const std::vector<double> x = early_bump_signal(&bumps_ms);
    const std::vector<double> beats = regular_beats_ms();
    const BeatDetector detector(kFs, 0.35, 1.3);

    std::vector<double> greedy(64);
    greedy.resize(detector.peaks(x.data(), x.size(), 0.8, greedy.data(), greedy.size()));
    bool greedy_lost_a_beat = false;
    for (double bump : bumps_ms) {
        if (!has_peak_near(greedy, (bump + 250.0) / 1000.0, 0.02)) greedy_lost_a_beat = true;
    }
    EXPECT_TRUE(greedy_lost_a_beat) << "the signal must fool the greedy detector, or the test proves nothing";

    const std::vector<double> times = tracked(x, 0.8);
    ASSERT_EQ(times.size(), 15u);
    for (size_t i = 0; i < times.size(); ++i) {
        EXPECT_NEAR(times[i], beats[i] / 1000.0, 0.01) << "picco " << i;
    }
    for (double bump : bumps_ms) {
        EXPECT_FALSE(has_peak_near(times, bump / 1000.0, 0.02)) << "disturbo a " << bump << " ms";
    }
}

TEST(BeatDetectorTracked, MissingBeatIsNotInventedAndPhaseHolds) {
    const std::vector<double> times = tracked(pulses_at(regular_beats_ms(6000.0), 12000.0), 0.8);

    EXPECT_EQ(times.size(), 14u);
    for (double t : times) {
        EXPECT_FALSE(t > 5.6 && t < 6.4) << "picco inventato a " << t;
    }
    EXPECT_TRUE(has_peak_near(times, 6.8, 0.01));
}

TEST(BeatDetectorTracked, WeakInPhaseBeatIsSkippedNotReplacedByOffPhaseNoise) {
    std::vector<std::pair<double, double>> pulses;
    for (double t : regular_beats_ms(6000.0)) pulses.emplace_back(t, 1.0);
    pulses.emplace_back(6000.0, 0.1);
    pulses.emplace_back(5650.0, 0.6);
    const std::vector<double> times = tracked(pulses_with_amplitude(pulses, 12000.0), 0.8);

    EXPECT_FALSE(has_peak_near(times, 5.65, 0.02));
    EXPECT_TRUE(has_peak_near(times, 6.8, 0.01));
}

TEST(BeatDetectorTracked, ExpectedPeriodTwentyPercentOffStillFindsEveryBeat) {
    const std::vector<double> times = tracked(pulses_at(regular_beats_ms(), 12000.0), 0.96);
    EXPECT_EQ(times.size(), 15u);
}

TEST(BeatDetectorTracked, LongGapKeepsOneChainWithoutInventing) {
    std::vector<double> beats;
    for (double t : regular_beats_ms()) {
        if (t < 4000.0 || t > 7200.0) beats.push_back(t);
    }
    const std::vector<double> times = tracked(pulses_at(beats, 12000.0), 0.8);

    ASSERT_FALSE(times.empty());
    for (size_t i = 0; i < times.size(); ++i) {
        EXPECT_FALSE(times[i] > 4.0 && times[i] < 7.2) << "picco inventato a " << times[i];
        if (i > 0) EXPECT_GE(times[i] - times[i - 1], 0.6 * 0.8);
    }
}

TEST(BeatDetectorTracked, NoAdmissibleTransitionKeepsTheStrongestCandidate) {
    // A distance of 3.25*T, past the 2.8*T limit of k = 2.
    const std::vector<double> x = pulses_with_amplitude({{1000.0, 0.7}, {3600.0, 1.0}}, 4000.0);
    const std::vector<double> times = tracked(x, 0.8);

    ASSERT_EQ(times.size(), 1u);
    EXPECT_NEAR(times[0], 3.6, 0.01);
}

TEST(BeatDetectorTracked, TiesResolveToTheEarlierCandidate) {
    // The beat at 6000 ms replaced by two equal pulses at +-50 ms:
    // offsets of +-0.0625*T, identical penalties in samples.
    std::vector<double> beats = regular_beats_ms(6000.0);
    beats.push_back(5950.0);
    beats.push_back(6050.0);
    std::sort(beats.begin(), beats.end());
    const std::vector<double> x = pulses_at(beats, 12000.0);

    const std::vector<double> first = tracked(x, 0.8);
    const std::vector<double> second = tracked(x, 0.8);
    EXPECT_EQ(first, second);
    EXPECT_TRUE(has_peak_near(first, 5.95, 0.005));
    EXPECT_FALSE(has_peak_near(first, 6.05, 0.005));
}

TEST(BeatDetectorTracked, FastRateFillsAWholeTwelveSecondWindow) {
    std::vector<double> beats;
    for (int i = 0; i < 34; ++i) beats.push_back(200.0 + 350.0 * i);
    const std::vector<double> times = tracked(pulses_at(beats, 12000.0), 0.35);
    EXPECT_EQ(times.size(), 34u);
}

TEST(BeatDetectorTracked, NoPeriodFallsBackToPeaks) {
    std::vector<double> bumps_ms;
    const std::vector<double> x = early_bump_signal(&bumps_ms);
    const BeatDetector detector(kFs, 0.35, 1.3);

    std::vector<double> greedy(64);
    greedy.resize(detector.peaks(x.data(), x.size(), 0.0, greedy.data(), greedy.size()));
    EXPECT_EQ(tracked(x, 0.0), greedy);
}

TEST(BeatDetectorTracked, FewerThanTwoCandidatesGivesNothing) {
    EXPECT_TRUE(tracked(pulses_at({2000.0}, 4000.0), 0.8).empty());
}

TEST(BeatDetectorTracked, FlatSignalGivesNothing) {
    const std::vector<double> x(static_cast<size_t>(12.0 * kFs), 0.0);
    EXPECT_TRUE(tracked(x, 0.8).empty());
}

TEST(BeatDetectorTracked, CapacityAndNullPointers) {
    const std::vector<double> beats = regular_beats_ms();
    const std::vector<double> x = pulses_at(beats, 12000.0);
    const BeatDetector detector(kFs, 0.35, 1.3);

    std::vector<double> times(6, -1.0);
    ASSERT_EQ(detector.tracked_peaks(x.data(), x.size(), 0.8, times.data(), 5), 5u);
    for (size_t i = 0; i < 5; ++i) EXPECT_NEAR(times[i], beats[i] / 1000.0, 0.01);
    EXPECT_DOUBLE_EQ(times[5], -1.0) << "must not write past the declared capacity";

    EXPECT_EQ(detector.tracked_peaks(nullptr, x.size(), 0.8, times.data(), 5), 0u);
    EXPECT_EQ(detector.tracked_peaks(x.data(), x.size(), 0.8, nullptr, 5), 0u);
    EXPECT_EQ(detector.tracked_peaks(x.data(), x.size(), 0.8, times.data(), 0), 0u);
}

TEST(BeatDetectorTracked, ExplicitDefaultsMatchNullParams) {
    std::vector<double> bumps_ms;
    const std::vector<double> x = early_bump_signal(&bumps_ms);
    const essensor::TrackedPeakParams defaults{};
    EXPECT_EQ(tracked(x, 0.8, &defaults), tracked(x, 0.8, nullptr));
}

TEST(BeatDetectorTracked, CApiMatchesCppApi) {
    std::vector<double> bumps_ms;
    const std::vector<double> x = early_bump_signal(&bumps_ms);
    const std::vector<double> expected = tracked(x, 0.8);

    std::vector<double> times(64, -1.0);
    const int n = es_beat_detector_tracked_peaks(x.data(), static_cast<int>(x.size()), kFs, 0.35, 1.3, 0.8,
                                                 nullptr, times.data(), static_cast<int>(times.size()));
    ASSERT_EQ(static_cast<size_t>(n), expected.size());
    for (size_t i = 0; i < expected.size(); ++i) EXPECT_DOUBLE_EQ(times[i], expected[i]);
}

TEST(BeatDetectorTracked, CApiDefaultsAreTheCoreConstants) {
    EsTrackedPeakParams defaults{};
    es_tracked_peak_defaults(&defaults);
    EXPECT_DOUBLE_EQ(defaults.candidate_floor, essensor::kTrackedCandidateFloor);
    EXPECT_DOUBLE_EQ(defaults.tightness, essensor::kTrackedTightness);
    EXPECT_DOUBLE_EQ(defaults.miss_penalty, essensor::kTrackedMissPenalty);
    es_tracked_peak_defaults(nullptr); // must not crash

    std::vector<double> bumps_ms;
    const std::vector<double> x = early_bump_signal(&bumps_ms);
    std::vector<double> with_null(64), with_defaults(64);
    const int a = es_beat_detector_tracked_peaks(x.data(), static_cast<int>(x.size()), kFs, 0.35, 1.3, 0.8,
                                                 nullptr, with_null.data(), 64);
    const int b = es_beat_detector_tracked_peaks(x.data(), static_cast<int>(x.size()), kFs, 0.35, 1.3, 0.8,
                                                 &defaults, with_defaults.data(), 64);
    ASSERT_EQ(a, b);
    with_null.resize(a);
    with_defaults.resize(b);
    EXPECT_EQ(with_null, with_defaults);
}

TEST(BeatDetectorTracked, CApiRejectsBadArguments) {
    const std::vector<double> x = pulses_at(regular_beats_ms(), 12000.0);
    std::vector<double> times(64);
    const int size = static_cast<int>(x.size());
    EXPECT_EQ(es_beat_detector_tracked_peaks(x.data(), 0, kFs, 0.35, 1.3, 0.8, nullptr, times.data(), 64), 0);
    EXPECT_EQ(es_beat_detector_tracked_peaks(x.data(), size, kFs, 0.35, 1.3, 0.8, nullptr, times.data(), 0), 0);
    EXPECT_EQ(es_beat_detector_tracked_peaks(nullptr, size, kFs, 0.35, 1.3, 0.8, nullptr, times.data(), 64), 0);
    EXPECT_EQ(es_beat_detector_tracked_peaks(x.data(), size, kFs, 0.35, 1.3, 0.8, nullptr, nullptr, 64), 0);
}

TEST(BeatDetectorTracked, CApiRejectsInvalidParameters) {
    // A negative tightness would reward straying from the period, and a NaN
    // makes every comparison false: the C API refuses them instead of computing.
    const std::vector<double> x = pulses_at(regular_beats_ms(), 12000.0);
    std::vector<double> times(64);
    const int size = static_cast<int>(x.size());
    const EsTrackedPeakParams negative{0.35, -1.0, 0.5};
    const EsTrackedPeakParams not_a_number{std::nan(""), 16.0, 0.5};
    const EsTrackedPeakParams negative_penalty{0.35, 16.0, -0.5};
    EXPECT_EQ(es_beat_detector_tracked_peaks(x.data(), size, kFs, 0.35, 1.3, 0.8, &negative, times.data(), 64), 0);
    EXPECT_EQ(es_beat_detector_tracked_peaks(x.data(), size, kFs, 0.35, 1.3, 0.8, &not_a_number, times.data(), 64), 0);
    EXPECT_EQ(es_beat_detector_tracked_peaks(x.data(), size, kFs, 0.35, 1.3, 0.8, &negative_penalty, times.data(), 64),
              0);
}
