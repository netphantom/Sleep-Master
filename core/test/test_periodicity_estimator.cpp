#include <cmath>
#include <random>
#include <vector>

#include <gtest/gtest.h>

#include "periodicity_estimator.h"

using essensor::PeriodicityEstimator;
using essensor::PeriodicityResult;

namespace {
constexpr double kFs = 500.0;
}

TEST(PeriodicityEstimator, RecoversKnownHeartRate) {
    // Sine at 1.05 Hz == 63 bpm, inside the heart band (0.35-1.3s lag).
    const double true_bpm = 63.0;
    const double freq_hz = true_bpm / 60.0;
    const double duration_s = 12.0;
    const size_t n = static_cast<size_t>(duration_s * kFs);

    std::vector<double> x(n);
    for (size_t i = 0; i < n; ++i) {
        x[i] = std::sin(2.0 * M_PI * freq_hz * static_cast<double>(i) / kFs);
    }

    PeriodicityEstimator est(kFs, 0.35, 1.3);
    const PeriodicityResult r = est.estimate(x.data(), x.size());

    ASSERT_TRUE(r.found);
    EXPECT_NEAR(r.bpm, true_bpm, 3.0); // lag resolution tolerance
    EXPECT_GT(r.confidence, 0.8);      // a pure sine should give very clean autocorrelation
}

TEST(PeriodicityEstimator, RecoversKnownRespRate) {
    // 0.2 Hz == 12 breaths/min, inside the respiration band (1.67-8.33s lag).
    const double true_bpm = 12.0;
    const double freq_hz = true_bpm / 60.0;
    const double duration_s = 20.0;
    const size_t n = static_cast<size_t>(duration_s * kFs);

    std::vector<double> x(n);
    for (size_t i = 0; i < n; ++i) {
        x[i] = std::sin(2.0 * M_PI * freq_hz * static_cast<double>(i) / kFs);
    }

    PeriodicityEstimator est(kFs, 1.67, 8.33);
    const PeriodicityResult r = est.estimate(x.data(), x.size());

    ASSERT_TRUE(r.found);
    EXPECT_NEAR(r.bpm, true_bpm, 1.5);
    // Lower threshold than for the heart rate test: the respiration lag
    // range is wider in absolute samples, so integer-sample lag
    // quantization introduces more relative error on the autocorrelation
    // peak. 0.65 is still a very clean signal.
    EXPECT_GT(r.confidence, 0.65);
}

TEST(PeriodicityEstimator, NoiseGivesLowConfidence) {
    std::mt19937 rng(42);
    std::normal_distribution<double> noise(0.0, 1.0);
    const size_t n = static_cast<size_t>(12.0 * kFs);
    std::vector<double> x(n);
    for (size_t i = 0; i < n; ++i) x[i] = noise(rng);

    PeriodicityEstimator est(kFs, 0.35, 1.3);
    const PeriodicityResult r = est.estimate(x.data(), x.size());

    // White noise can still have a local maximum by chance, but it
    // should never look as "clean" as a real sine.
    if (r.found) {
        EXPECT_LT(r.confidence, 0.5);
    }
}

TEST(PeriodicityEstimator, FlatSignalNotFound) {
    const size_t n = static_cast<size_t>(12.0 * kFs);
    std::vector<double> x(n, 0.0);

    PeriodicityEstimator est(kFs, 0.35, 1.3);
    const PeriodicityResult r = est.estimate(x.data(), x.size());
    EXPECT_FALSE(r.found);
}
