#include <gtest/gtest.h>

#include <cmath>
#include <vector>

#include "essensor_core.h"
#include "hrv_analyzer.h"

namespace {

/* A series of constant 'interval_ms' intervals for 'seconds' seconds. */
void constant_series(double interval_ms, double seconds,
                     std::vector<double>& intervals, std::vector<double>& times) {
    intervals.clear();
    times.clear();
    double t = 0.0;
    while (t < seconds) {
        t += interval_ms / 1000.0;
        intervals.push_back(interval_ms);
        times.push_back(t);
    }
}

} // namespace

TEST(HrvAnalyzer, ConstantIntervalsGiveZeroVariabilityAndTheRightRate) {
    std::vector<double> intervals, times;
    constant_series(1000.0, 270.0, intervals, times);

    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);

    EXPECT_EQ(out.available, 1);
    EXPECT_NEAR(out.hr_mean, 60.0, 0.01);
    EXPECT_NEAR(out.hr_std, 0.0, 1e-6);
    EXPECT_NEAR(out.sdnn_ms, 0.0, 1e-6);
    EXPECT_NEAR(out.rmssd_ms, 0.0, 1e-6);
    EXPECT_NEAR(out.pnn50, 0.0, 1e-9);
    EXPECT_NEAR(out.ibi_range_ms, 0.0, 1e-6);
    EXPECT_NEAR(out.beat_coverage, 1.0, 0.02);
}

TEST(HrvAnalyzer, AlternatingIntervalsGiveTheHandComputedRmssd) {
    // Alternating 1000/900 intervals: successive differences of +-100ms, so
    // RMSSD = exactly 100ms, and SDNN = 50ms (population deviation).
    std::vector<double> intervals, times;
    // Until the window's 270 s are filled: 270 intervals averaging 950 ms
    // would cover only 256 of them.
    double t = 0.0;
    for (int i = 0; t < 270.0; ++i) {
        const double interval = (i % 2 == 0) ? 1000.0 : 900.0;
        t += interval / 1000.0;
        intervals.push_back(interval);
        times.push_back(t);
    }

    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);

    EXPECT_EQ(out.available, 1);
    EXPECT_NEAR(out.rmssd_ms, 100.0, 0.5);
    EXPECT_NEAR(out.sdnn_ms, 50.0, 0.5);
    EXPECT_NEAR(out.pnn50, 1.0, 1e-9) << "every difference is 100ms, so above 50ms";
    EXPECT_NEAR(out.ibi_p10_ms, 900.0, 1.0);
    EXPECT_NEAR(out.ibi_p90_ms, 1000.0, 1.0);
    EXPECT_NEAR(out.ibi_range_ms, 100.0, 1e-6);
}

TEST(HrvAnalyzer, RejectsAWindowWithTooFewIntervals) {
    const std::vector<double> intervals = {1000.0, 1000.0, 1000.0};
    const std::vector<double> times = {1.0, 2.0, 3.0};

    essensor::HrvFeatures out{};
    out.hr_mean = 123.0; // must be cleared
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);

    EXPECT_EQ(out.available, 0);
    EXPECT_DOUBLE_EQ(out.hr_mean, 0.0);
    EXPECT_DOUBLE_EQ(out.rmssd_ms, 0.0);
}

// A gap in the signal inside the window (a BLE disconnection)
// must not produce plausible-looking features.
TEST(HrvAnalyzer, RejectsAWindowMostlyEmptyEvenWithManyIntervals) {
    // 60 valid intervals packed into 60s, then 210s of silence: the
    // coverage of the 270s window is ~0.22, below the 0.5 threshold.
    std::vector<double> intervals, times;
    double t = 0.0;
    for (int i = 0; i < 60; ++i) {
        t += 1.0;
        intervals.push_back(1000.0);
        times.push_back(t);
    }
    times.push_back(270.0);
    intervals.push_back(1000.0);

    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);

    EXPECT_EQ(out.available, 0);
    EXPECT_LT(out.beat_coverage, 0.5);
}

TEST(HrvAnalyzer, RejectsNullOutput) {
    const std::vector<double> intervals = {1000.0, 1000.0};
    const std::vector<double> times = {1.0, 2.0};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, nullptr);
    // No crash: the test passes if it gets here.
}

namespace {

/* A series of intervals modulated sinusoidally at 'mod_hz': the way to put
 * a known oscillation into a known band. */
void modulated_series(double base_ms, double amplitude_ms, double mod_hz, double seconds,
                      std::vector<double>& intervals, std::vector<double>& times) {
    intervals.clear();
    times.clear();
    constexpr double kPi = 3.14159265358979323846;
    double t = 0.0;
    while (t < seconds) {
        const double interval = base_ms + amplitude_ms * std::sin(2.0 * kPi * mod_hz * t);
        t += interval / 1000.0;
        intervals.push_back(interval);
        times.push_back(t);
    }
}

} // namespace

TEST(HrvAnalyzer, ModulationAt025HzLandsInTheHighFrequencyBand) {
    std::vector<double> intervals, times;
    modulated_series(1000.0, 60.0, 0.25, 270.0, intervals, times);

    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);

    ASSERT_EQ(out.available, 1);
    EXPECT_GT(out.wv_hf_energy, out.wv_lf_energy) << "0.25Hz is in the HF band (0.15-0.4)";
    EXPECT_GT(out.wv_hf_energy, out.wv_vlf_energy);
}

TEST(HrvAnalyzer, ModulationAt008HzLandsInTheLowFrequencyBand) {
    std::vector<double> intervals, times;
    modulated_series(1000.0, 60.0, 0.08, 270.0, intervals, times);

    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);

    ASSERT_EQ(out.available, 1);
    EXPECT_GT(out.wv_lf_energy, out.wv_hf_energy) << "0.08Hz is in the LF band (0.04-0.15)";
    EXPECT_GT(out.wv_lfhf_log_median, 0.0) << "log(LF/HF) > 0 when LF dominates";
}

TEST(HrvAnalyzer, SteadyModulationHasLowerBandVariabilityThanAnIntermittentOne) {
    // A constant modulation has a flat band envelope (low CV); one that
    // starts halfway through the window has an envelope that changes over
    // time, which is exactly the information Welch throws away by averaging.
    std::vector<double> steady_i, steady_t;
    modulated_series(1000.0, 60.0, 0.25, 270.0, steady_i, steady_t);

    std::vector<double> burst_i, burst_t;
    constexpr double kPi = 3.14159265358979323846;
    double t = 0.0;
    while (t < 270.0) {
        const double amplitude = t > 135.0 ? 60.0 : 0.0;
        const double interval = 1000.0 + amplitude * std::sin(2.0 * kPi * 0.25 * t);
        t += interval / 1000.0;
        burst_i.push_back(interval);
        burst_t.push_back(t);
    }

    essensor::HrvFeatures steady{}, burst{};
    essensor::analyze_hrv(steady_i.data(), steady_t.data(), steady_i.size(), nullptr, 0, 270.0, &steady);
    essensor::analyze_hrv(burst_i.data(), burst_t.data(), burst_i.size(), nullptr, 0, 270.0, &burst);

    ASSERT_EQ(steady.available, 1);
    ASSERT_EQ(burst.available, 1);
    EXPECT_LT(steady.wv_hf_cv, burst.wv_hf_cv);
}

// Identical intervals zero the HF band, and log(LF/HF)
// with HF at zero must not produce inf or NaN.
TEST(HrvAnalyzer, ConstantIntervalsKeepTheRatioFeaturesFinite) {
    std::vector<double> intervals, times;
    constant_series(1000.0, 270.0, intervals, times);

    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);

    ASSERT_EQ(out.available, 1);
    EXPECT_TRUE(std::isfinite(out.wv_lfhf_log_median));
    EXPECT_TRUE(std::isfinite(out.wv_lfhf_log_std));
    EXPECT_TRUE(std::isfinite(out.wv_lfhf_log_drift));
    EXPECT_TRUE(std::isfinite(out.wv_hf_cv));
    EXPECT_TRUE(std::isfinite(out.wv_hf_energy));
}

TEST(HrvAnalyzer, BreathIntervalsGiveTheRateAndItsSpread) {
    std::vector<double> intervals, times;
    constant_series(1000.0, 270.0, intervals, times);
    // 15 breaths/min = 4000ms intervals, alternating +-200ms.
    std::vector<double> breaths;
    for (int i = 0; i < 60; ++i) breaths.push_back(i % 2 == 0 ? 4200.0 : 3800.0);

    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(),
                          breaths.data(), breaths.size(), 270.0, &out);

    EXPECT_NEAR(out.resp_rate_mean, 15.0, 0.2);
    EXPECT_NEAR(out.resp_rate_std_ms, 200.0, 1.0);
}

// Fewer than two breath intervals leave the standard
// deviation undefined.
TEST(HrvAnalyzer, SingleBreathIntervalGivesZeroSpreadNotNan) {
    std::vector<double> intervals, times;
    constant_series(1000.0, 270.0, intervals, times);
    const std::vector<double> breaths = {4000.0};

    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(),
                          breaths.data(), breaths.size(), 270.0, &out);

    EXPECT_NEAR(out.resp_rate_mean, 15.0, 0.2);
    EXPECT_DOUBLE_EQ(out.resp_rate_std_ms, 0.0);
    EXPECT_TRUE(std::isfinite(out.resp_rate_std_ms));
}

TEST(HrvAnalyzer, CApiMatchesTheCppStruct) {
    std::vector<double> intervals, times;
    constant_series(1000.0, 270.0, intervals, times);
    const std::vector<double> breaths = {4000.0, 4000.0, 4000.0};

    essensor::HrvFeatures expected{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(),
                          breaths.data(), breaths.size(), 270.0, &expected);

    EsHrvFeatures actual;
    es_hrv_analyze(intervals.data(), times.data(), static_cast<int>(intervals.size()),
                   breaths.data(), static_cast<int>(breaths.size()), 270.0, &actual);

    EXPECT_EQ(actual.available, expected.available);
    EXPECT_DOUBLE_EQ(actual.hr_mean, expected.hr_mean);
    EXPECT_DOUBLE_EQ(actual.rmssd_ms, expected.rmssd_ms);
    EXPECT_DOUBLE_EQ(actual.wv_hf_energy, expected.wv_hf_energy);
    EXPECT_DOUBLE_EQ(actual.resp_rate_mean, expected.resp_rate_mean);
    EXPECT_DOUBLE_EQ(actual.beat_coverage, expected.beat_coverage);
}

TEST(HrvAnalyzer, CoverageIsMeasuredAgainstTheWindowNotTheObservedSpan) {
    // 36 seconds of valid beats are not a covered 270 s window: coverage
    // must be measured over the window's length, or a short capture looks
    // perfect (the defect the integration test on the fixtures found).
    std::vector<double> intervals, times;
    constant_series(1000.0, 36.0, intervals, times);

    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);

    EXPECT_EQ(out.available, 0);
    EXPECT_LT(out.beat_coverage, 0.2) << "36s out of 270s is ~0.13";
}

namespace {

/* A series modulated at 0.25 Hz over 270 s with a 'gap_s' second gap from
 * 100 s: no interval closes inside the gap, as after a disconnection or a
 * stretch of movement in which the core pushes no peaks. */
void series_with_gap(double gap_s, std::vector<double>& intervals, std::vector<double>& times) {
    std::vector<double> all_intervals, all_times;
    modulated_series(1000.0, 50.0, 0.25, 270.0, all_intervals, all_times);
    intervals.clear();
    times.clear();
    for (size_t i = 0; i < all_times.size(); ++i) {
        if (all_times[i] > 100.0 && all_times[i] <= 100.0 + gap_s) continue;
        intervals.push_back(all_intervals[i]);
        times.push_back(all_times[i]);
    }
}

} // namespace

// Measured in a code review: summed coverage lets gaps
// of up to ~135 s through, and the 4 Hz resampling draws a straight line
// across them, inventing the series.
TEST(HrvAnalyzer, AThirtySecondHoleInsideTheWindowMakesItUnavailable) {
    std::vector<double> intervals, times;
    series_with_gap(30.0, intervals, times);

    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);

    EXPECT_EQ(out.available, 0);
}

TEST(HrvAnalyzer, AHundredSecondHoleInsideTheWindowMakesItUnavailable) {
    std::vector<double> intervals, times;
    series_with_gap(100.0, intervals, times);

    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);

    EXPECT_EQ(out.available, 0);
}

TEST(HrvAnalyzer, AFewMissedBeatsDoNotMakeTheWindowUnavailable) {
    // A 3 s gap is a couple of beats dropped as out of band: normal, and
    // interpolating over that span invents nothing that matters.
    std::vector<double> intervals, times;
    series_with_gap(3.0, intervals, times);

    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);

    EXPECT_EQ(out.available, 1);
}

TEST(HrvAnalyzer, AWindowFilledOnlyFromItsSecondHalfIsUnavailable) {
    // The start of a night, or a resumption after a disconnection: 150 s of
    // clean beats at the end of a 270 s window pass the 0.5 coverage but are
    // not the window. By design, the first ~4.5 min of every session have
    // no HRV.
    std::vector<double> intervals, times;
    modulated_series(1000.0, 50.0, 0.25, 150.0, intervals, times);
    for (double& t : times) t += 120.0;

    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);

    EXPECT_GT(out.beat_coverage, 0.5);
    EXPECT_EQ(out.available, 0);
}

// --- interval cleaning ---

namespace {

/* An alternating 1000/900 series filling 'seconds', with the times summed
 * over the actual intervals. 'artifact_at' (if >= 0) replaces that interval. */
void alternating_series(double seconds, int artifact_at, double artifact_ms,
                        std::vector<double>& intervals, std::vector<double>& times) {
    intervals.clear();
    times.clear();
    double t = 0.0;
    for (int i = 0; t < seconds; ++i) {
        const double interval = (i == artifact_at) ? artifact_ms : ((i % 2 == 0) ? 1000.0 : 900.0);
        t += interval / 1000.0;
        intervals.push_back(interval);
        times.push_back(t);
    }
}

} // namespace

TEST(HrvAnalyzerCleaning, AnInjectedMissedBeatDoesNotChangeTheRmssd) {
    std::vector<double> clean_i, clean_t, dirty_i, dirty_t;
    alternating_series(270.0, -1, 0.0, clean_i, clean_t);
    alternating_series(270.0, 100, 2000.0, dirty_i, dirty_t); // a missed beat

    essensor::HrvFeatures clean{}, dirty{};
    essensor::analyze_hrv(clean_i.data(), clean_t.data(), clean_i.size(), nullptr, 0, 270.0, &clean);
    essensor::analyze_hrv(dirty_i.data(), dirty_t.data(), dirty_i.size(), nullptr, 0, 270.0, &dirty);

    ASSERT_EQ(clean.available, 1);
    ASSERT_EQ(dirty.available, 1);
    EXPECT_NEAR(dirty.rmssd_ms, clean.rmssd_ms, 1.0);
    EXPECT_NEAR(dirty.pnn50, clean.pnn50, 1e-9);
    EXPECT_LT(dirty.ibi_range_ms, 150.0) << "the 2000 ms interval is left out of the range";
}

TEST(HrvAnalyzerCleaning, ADifferenceTouchingAnArtifactIsNotUsed) {
    // Without the pair rule, 1000 -> 2000 -> 900 would give 1000 ms
    // differences that inflate the RMSSD by an order of magnitude.
    std::vector<double> intervals, times;
    alternating_series(270.0, 50, 2000.0, intervals, times);
    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);
    ASSERT_EQ(out.available, 1);
    EXPECT_LT(out.rmssd_ms, 110.0);
}

TEST(HrvAnalyzerCleaning, AWindowMadeMostlyOfArtifactsIsUnavailable) {
    // 20 good beats, then random intervals between 300 and
    // 2500 ms (fixed LCG, reproducible). The local median does not adopt the
    // noise: only about a quarter stays valid, and the window does not hold.
    std::vector<double> intervals, times;
    double t = 0.0;
    uint32_t state = 12345u;
    for (int i = 0; t < 270.0; ++i) {
        double interval = 1000.0;
        if (i >= 20) {
            state = state * 1664525u + 1013904223u;
            interval = 300.0 + 2200.0 * (static_cast<double>(state >> 8) / 16777216.0);
        }
        t += interval / 1000.0;
        intervals.push_back(interval);
        times.push_back(t);
    }
    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);
    EXPECT_EQ(out.available, 0) << "coverage " << out.beat_coverage;
}

TEST(HrvAnalyzerCleaning, ExactlyTheMinimumNumberOfValidIntervalsIsEnough) {
    // At exactly kHrvMinIntervals the window is available and
    // the features are finite (few pairs, no division by zero).
    std::vector<double> intervals(essensor::kHrvMinIntervals, 1000.0), times;
    for (size_t i = 0; i < intervals.size(); ++i) times.push_back(static_cast<double>(i + 1));
    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 8.5, &out);
    EXPECT_EQ(out.available, 1) << "coverage " << out.beat_coverage;
    EXPECT_FALSE(std::isnan(out.rmssd_ms));
    EXPECT_FALSE(std::isnan(out.pnn50));

    // One interval fewer: below the minimum.
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size() - 1, nullptr, 0, 8.5, &out);
    EXPECT_EQ(out.available, 0);
}

TEST(HrvAnalyzerCleaning, AnArtifactAtTheEdgesCountsAsHoleOnlyIfLong) {
    // The first and last intervals are 2 s artefacts; the
    // gaps at the edges stay under 10 s, so the window stays available.
    std::vector<double> intervals, times;
    alternating_series(270.0, 0, 2000.0, intervals, times);
    intervals.back() = 2000.0;
    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);
    EXPECT_EQ(out.available, 1) << "coverage " << out.beat_coverage;
}

TEST(HrvAnalyzerCleaning, ADifferenceAcrossAMissedBeatTheBufferAlreadyDroppedIsNotUsed) {
    // BeatIntervalBuffer drops intervals over 1.3 s, so a missed
    // beat NEVER reaches the cleaner: the two intervals on either side end up
    // adjacent in the input, but three beats lie between them, not one.
    // A constant 1000 ms series with I[99] = 1100 and I[101] = 900; interval
    // 100 (1000 ms) is missing and the times jump accordingly.
    std::vector<double> intervals, times;
    double t = 0.0;
    for (int i = 0; t < 270.0; ++i) {
        const double interval = (i == 99) ? 1100.0 : (i == 101) ? 900.0 : 1000.0;
        t += interval / 1000.0;
        if (i == 100) continue; // dropped by the buffer: time goes on, the interval is not there
        intervals.push_back(interval);
        times.push_back(t);
    }
    essensor::HrvFeatures out{};
    essensor::analyze_hrv(intervals.data(), times.data(), intervals.size(), nullptr, 0, 270.0, &out);
    ASSERT_EQ(out.available, 1);

    // True differences: 1000->1100 (100) and 900->1000 (100), so a sum of
    // squares of 20000. The pair 1100->900 crosses the gap and is worth 200:
    // if it counted, the sum would rise to 60000.
    const double pairs = static_cast<double>(intervals.size()) - 2.0; // n-1 pairs minus the one across the gap
    EXPECT_NEAR(out.rmssd_ms, std::sqrt(20000.0 / pairs), 0.05);
}

TEST(HrvFieldNames, FollowTheStructOrderAndStopAtTheEnd) {
    ASSERT_EQ(es_hrv_field_count(), 20);
    EXPECT_STREQ(es_hrv_field_name(0), "hr_mean");
    EXPECT_STREQ(es_hrv_field_name(19), "beat_coverage");
    EXPECT_EQ(es_hrv_field_name(-1), nullptr);
    EXPECT_EQ(es_hrv_field_name(20), nullptr);
    // The struct is int + 20 doubles in name order: field i sits right after field i-1.
    EsHrvFeatures f{};
    EXPECT_EQ(reinterpret_cast<char*>(&f.beat_coverage) - reinterpret_cast<char*>(&f.hr_mean),
              static_cast<std::ptrdiff_t>(19 * sizeof(double)));
}

TEST(CoreConfig, ReportsTheCoreConstants) {
    EsCoreConfig c{};
    es_core_config(&c);
    EXPECT_DOUBLE_EQ(c.window_seconds, 12.0);
    EXPECT_DOUBLE_EQ(c.recompute_interval_ms, 5000.0);
    EXPECT_DOUBLE_EQ(c.heart_min_lag_s, 0.35);
    EXPECT_DOUBLE_EQ(c.heart_max_lag_s, 1.3);
    EXPECT_DOUBLE_EQ(c.resp_min_lag_s, 1.67);
    EXPECT_DOUBLE_EQ(c.resp_max_lag_s, 8.33);
    EXPECT_DOUBLE_EQ(c.min_confidence_for_reliable, 0.15);
    EXPECT_DOUBLE_EQ(c.hrv_window_seconds, 270.0);
    EXPECT_DOUBLE_EQ(c.epoch_seconds, 30.0);
    es_core_config(nullptr);  // no crash
}
