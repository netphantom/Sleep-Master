#include <algorithm>
#include <array>
#include <cstdint>
#include <cmath>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>

#include <gtest/gtest.h>

#include "essensor_core.h"

namespace {

std::string fixture_path(const std::string& fixture_name) {
    return std::string(ESSENSOR_FIXTURES_DIR) + "/" + fixture_name;
}

bool fixture_exists(const std::string& fixture_name) {
    std::ifstream file(fixture_path(fixture_name));
    return file.is_open();
}

std::array<uint8_t, 90> hex_to_payload(const std::string& hex) {
    std::array<uint8_t, 90> out{};
    for (int i = 0; i < 90; ++i) {
        out[i] = static_cast<uint8_t>(std::stoi(hex.substr(i * 2, 2), nullptr, 16));
    }
    return out;
}

// Feeds the core with every fixture row with timestamp <= max_ts_ms (or
// the whole file if max_ts_ms < 0), returns the last reading. Caller
// must check fixture_exists() first (see GTEST_SKIP() in each test).
EsCoreReading feed_fixture_until(const std::string& fixture_name, int64_t max_ts_ms = -1) {
    std::ifstream file(fixture_path(fixture_name));
    if (!file.is_open()) {
        ADD_FAILURE() << "could not open fixture: " << fixture_path(fixture_name);
        return EsCoreReading{};
    }

    EsCoreHandle* handle = es_core_create();
    std::string line;
    while (std::getline(file, line)) {
        if (line.empty()) continue;
        const size_t comma = line.find(',');
        const uint64_t ts = std::stoull(line.substr(0, comma));
        if (max_ts_ms >= 0 && static_cast<int64_t>(ts) > max_ts_ms) break;
        const std::array<uint8_t, 90> payload = hex_to_payload(line.substr(comma + 1));
        const int rc = es_core_feed(handle, payload.data(), 90, ts);
        EXPECT_EQ(rc, 0);
    }

    EsCoreReading reading;
    es_core_get_reading(handle, &reading);
    es_core_destroy(handle);
    return reading;
}

// Feeds the whole fixture to a new core and returns it (the caller destroys
// it); *last_ts is the timestamp of the last row. Callers must check
// fixture_exists() first.
EsCoreHandle* feed_whole_fixture(const std::string& fixture_name, uint64_t* last_ts) {
    EsCoreHandle* handle = es_core_create();
    *last_ts = 0;
    std::ifstream file(fixture_path(fixture_name));
    std::string line;
    while (std::getline(file, line)) {
        if (line.empty()) continue;
        const size_t comma = line.find(',');
        *last_ts = std::stoull(line.substr(0, comma));
        const std::array<uint8_t, 90> payload = hex_to_payload(line.substr(comma + 1));
        es_core_feed(handle, payload.data(), 90, *last_ts);
    }
    return handle;
}

double sum_of(const std::vector<double>& values, int count) {
    double sum = 0.0;
    for (int i = 0; i < count; ++i) sum += values[i];
    return sum;
}

} // namespace

// These tests replay real hardware captures (see ../../../research/).
// The fixture files are personal biometric data and are not part of
// this repo -- see research/README.md. On a plain clone without that
// sibling directory, they skip instead of failing.

TEST(SignalProcessorIntegration, QuietCaptureMatchesFlashlightReference) {
    // es_sensor_capture_20260712_194246.csv: cross-checked against an
    // independent flashlight-PPG heart rate app reading (59-63 bpm), no
    // movement in this capture.
    if (!fixture_exists("quiet_59_63bpm.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";
    const EsCoreReading r = feed_fixture_until("quiet_59_63bpm.csv");

    EXPECT_TRUE(r.heart_rate_reliable) << "no movement in this capture, the estimate should be reliable";
    EXPECT_GE(r.heart_rate_bpm, 50.0);
    EXPECT_LE(r.heart_rate_bpm, 70.0);
    EXPECT_FALSE(r.movement_active);
}

TEST(SignalProcessorIntegration, QuietCaptureHasPlausibleHeartRateVariability) {
    if (!fixture_exists("quiet_59_63bpm.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";
    const EsCoreReading r = feed_fixture_until("quiet_59_63bpm.csv");

    ASSERT_TRUE(r.heart_rate_reliable);
    EXPECT_GT(r.heart_rate_variability_ms, 0.0) << "a real, reliable heart signal should yield a nonzero RMSSD-like estimate";
    // Tighter than a naive "under half a second" bound: this fixture's
    // real value is ~175ms after the period-hint fix (was ~315ms with
    // the old max-based-threshold overcounting bug -- see beat_detector.h
    // doc comment). 250ms leaves margin for legitimate variation while
    // still catching a regression back to that overcounting behavior.
    EXPECT_LT(r.heart_rate_variability_ms, 250.0) << "sanity bound: catches a regression to the old beat-overcounting bug";
}

TEST(SignalProcessorIntegration, MovementDuringPositionChangeHasNonzeroIntensity) {
    if (!fixture_exists("apnea_4_positions.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";
    const EsCoreReading r = feed_fixture_until("apnea_4_positions.csv", 95000);

    EXPECT_TRUE(r.movement_active);
    EXPECT_GT(r.movement_intensity, 0.0) << "a flagged movement event should also show up as nonzero peak intensity";
}

TEST(SignalProcessorIntegration, ApneaCaptureStaysReliableDuringQuietSegment) {
    // es_sensor_capture_20260712_192206.csv: "right side" segment
    // (103-180s), well past the 40s suppression window from the
    // ~86-103s transition. The heart-rate estimate should be reliable
    // and plausible.
    if (!fixture_exists("apnea_4_positions.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";
    const EsCoreReading r = feed_fixture_until("apnea_4_positions.csv", 145000);

    EXPECT_FALSE(r.movement_active);
    EXPECT_TRUE(r.heart_rate_reliable);
    EXPECT_GE(r.heart_rate_bpm, 45.0);
    EXPECT_LE(r.heart_rate_bpm, 90.0);
}

TEST(SignalProcessorIntegration, MovementDuringPositionChangeIsFlaggedUnreliable) {
    // es_sensor_capture_20260712_192206.csv: transition to "right side",
    // already identified at 86-103s. Verified directly against raw
    // channel-B samples in this fixture: 46% of samples in this window
    // exceed the threshold (8.0) vs 0.01% during quiet segments -- a
    // clean event, not a borderline case.
    if (!fixture_exists("apnea_4_positions.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";
    const EsCoreReading r = feed_fixture_until("apnea_4_positions.csv", 95000);

    EXPECT_TRUE(r.movement_active) << "the gate should detect the transition to the right side (86-103s)";
    EXPECT_FALSE(r.heart_rate_reliable) << "HR must not be flagged reliable during a movement event";
}

TEST(SignalProcessorIntegration, GentleMovementMayNotTriggerChannelBGate) {
    // es_sensor_capture_20260712_185257.csv (cat + free movement): a
    // direct check of raw channel-B samples in this file shows the
    // deviation from baseline always stays negligible (max ~6, almost
    // certainly just the initial connection settling), even though we
    // know from an earlier analysis in this project (an ungated
    // heart-band filter) that this file contains real movement strong
    // enough to corrupt a naive HR estimate up to 130+ bpm. Channel B
    // alone does NOT catch every disturbance -- a known limitation, not
    // a bug in this test: it only checks that the core doesn't crash and
    // still produces a reading, without falsely asserting the gate fires
    // here.
    if (!fixture_exists("movement_cat.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";
    const EsCoreReading r = feed_fixture_until("movement_cat.csv");
    (void)r; // no assertion on reliable/movement_active: see comment above.
}

TEST(SignalProcessorIntegration, RejectsWrongPayloadLength) {
    EsCoreHandle* handle = es_core_create();
    std::array<uint8_t, 10> bad_payload{};
    const int rc = es_core_feed(handle, bad_payload.data(), static_cast<int>(bad_payload.size()), 0);
    EXPECT_EQ(rc, -2);
    es_core_destroy(handle);
}

TEST(SignalProcessorIntegration, HrvIsAvailableOnACaptureLongEnoughToFillTheWindow) {
    // apnea_4_positions.csv lasts 373s: with movement_cat.csv, the only
    // fixture long enough to fill a 270s window.
    if (!fixture_exists("apnea_4_positions.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";

    EsCoreHandle* handle = es_core_create();
    uint64_t last_ts = 0;
    std::ifstream file(fixture_path("apnea_4_positions.csv"));
    std::string line;
    while (std::getline(file, line)) {
        if (line.empty()) continue;
        const size_t comma = line.find(',');
        last_ts = std::stoull(line.substr(0, comma));
        const std::array<uint8_t, 90> payload = hex_to_payload(line.substr(comma + 1));
        es_core_feed(handle, payload.data(), 90, last_ts);
    }

    EsHrvFeatures hrv;
    es_core_compute_hrv(handle, last_ts, &hrv);
    es_core_destroy(handle);

    EXPECT_EQ(hrv.available, 1) << "beat coverage " << hrv.beat_coverage;
    EXPECT_GE(hrv.hr_mean, 45.0);
    EXPECT_LE(hrv.hr_mean, 90.0) << "consistent with the rate validated on this fixture";
    EXPECT_GT(hrv.beat_coverage, 0.5);
    EXPECT_GT(hrv.wv_hf_energy + hrv.wv_lf_energy + hrv.wv_vlf_energy, 0.9) << "le energie relative sommano a ~1";
}

TEST(SignalProcessorIntegration, HrvIsUnavailableOnACaptureShorterThanTheWindow) {
    if (!fixture_exists("quiet_59_63bpm.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";

    EsCoreHandle* handle = es_core_create();
    uint64_t last_ts = 0;
    std::ifstream file(fixture_path("quiet_59_63bpm.csv"));
    std::string line;
    while (std::getline(file, line)) {
        if (line.empty()) continue;
        const size_t comma = line.find(',');
        last_ts = std::stoull(line.substr(0, comma));
        const std::array<uint8_t, 90> payload = hex_to_payload(line.substr(comma + 1));
        es_core_feed(handle, payload.data(), 90, last_ts);
    }

    EsHrvFeatures hrv;
    es_core_compute_hrv(handle, last_ts, &hrv);
    es_core_destroy(handle);

    EXPECT_EQ(hrv.available, 0) << "36s of capture do not fill a 270s window";
}

// An epoch_end_ms older than the whole buffer (a clock jump,
// a restarted service) must neither crash nor pass.
TEST(SignalProcessorIntegration, HrvIsUnavailableWhenTheEpochEndPredatesTheBuffer) {
    if (!fixture_exists("apnea_4_positions.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";

    EsCoreHandle* handle = es_core_create();
    std::ifstream file(fixture_path("apnea_4_positions.csv"));
    std::string line;
    while (std::getline(file, line)) {
        if (line.empty()) continue;
        const size_t comma = line.find(',');
        const uint64_t ts = std::stoull(line.substr(0, comma));
        const std::array<uint8_t, 90> payload = hex_to_payload(line.substr(comma + 1));
        es_core_feed(handle, payload.data(), 90, ts);
    }

    EsHrvFeatures hrv;
    es_core_compute_hrv(handle, 1000, &hrv); // one second after the start of the capture
    es_core_destroy(handle);

    EXPECT_EQ(hrv.available, 0);
}

TEST(SignalProcessorIntegration, IntervalsAreReadableForDiagnostics) {
    if (!fixture_exists("apnea_4_positions.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";

    EsCoreHandle* handle = es_core_create();
    std::ifstream file(fixture_path("apnea_4_positions.csv"));
    std::string line;
    while (std::getline(file, line)) {
        if (line.empty()) continue;
        const size_t comma = line.find(',');
        const uint64_t ts = std::stoull(line.substr(0, comma));
        const std::array<uint8_t, 90> payload = hex_to_payload(line.substr(comma + 1));
        es_core_feed(handle, payload.data(), 90, ts);
    }

    std::vector<double> intervals(1024), times(1024);
    const int heart = es_core_get_intervals(handle, ES_CORE_SIGNAL_HEART, intervals.data(), times.data(), 1024);
    const int resp = es_core_get_intervals(handle, ES_CORE_SIGNAL_RESP, intervals.data(), times.data(), 1024);
    es_core_destroy(handle);

    EXPECT_GT(heart, 100) << "over 300s of capture must give many heart intervals";
    EXPECT_GT(resp, 10);
}

// Error handling: on a BLE disconnection the interval buffer is cleared, so
// that two segments separated by a gap are not joined. The core sees it as a
// jump between the timestamps of two consecutive frames.
TEST(SignalProcessorIntegration, AJumpBetweenFramesClearsTheIntervals) {
    if (!fixture_exists("apnea_4_positions.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";

    EsCoreHandle* handle = es_core_create();
    std::ifstream file(fixture_path("apnea_4_positions.csv"));
    std::string line;
    uint64_t last_ts = 0;
    while (std::getline(file, line)) {
        if (line.empty()) continue;
        const size_t comma = line.find(',');
        last_ts = std::stoull(line.substr(0, comma));
        const std::array<uint8_t, 90> payload = hex_to_payload(line.substr(comma + 1));
        es_core_feed(handle, payload.data(), 90, last_ts);
    }
    std::vector<double> intervals(1024), times(1024);
    ASSERT_GT(es_core_get_intervals(handle, ES_CORE_SIGNAL_HEART, intervals.data(), times.data(), 1024), 100);

    // One minute after the last frame, the first one of the reconnection arrives.
    const std::array<uint8_t, 90> payload{};
    es_core_feed(handle, payload.data(), 90, last_ts + 60000);

    const int heart = es_core_get_intervals(handle, ES_CORE_SIGNAL_HEART, intervals.data(), times.data(), 1024);
    const int resp = es_core_get_intervals(handle, ES_CORE_SIGNAL_RESP, intervals.data(), times.data(), 1024);
    es_core_destroy(handle);

    EXPECT_EQ(heart, 0);
    EXPECT_EQ(resp, 0);
}

namespace {

/* The core's HRV after a whole fixture has been fed. */
EsHrvFeatures hrv_after_whole_fixture(const std::string& fixture_name) {
    uint64_t last_ts = 0;
    EsCoreHandle* handle = feed_whole_fixture(fixture_name, &last_ts);
    EsHrvFeatures hrv;
    es_core_compute_hrv(handle, last_ts, &hrv);
    es_core_destroy(handle);
    return hrv;
}

} // namespace

// Before interval cleaning these two fixtures gave an RMSSD of 277 and 271 ms,
// non-physiological values (inflated by wrong and missed beats). The test pins
// only the direction: the window stays available and the RMSSD goes down.
TEST(SignalProcessorIntegration, CleaningLowersTheRmssdOnApneaCapture) {
    if (!fixture_exists("apnea_4_positions.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";
    const EsHrvFeatures hrv = hrv_after_whole_fixture("apnea_4_positions.csv");
    EXPECT_EQ(hrv.available, 1) << "coverage " << hrv.beat_coverage;
    EXPECT_LT(hrv.rmssd_ms, 277.0);
}

// movement_cat.csv is a capture with a cat moving on the mattress: about half
// of its intervals deviate more than 20% from the local median (measured on
// 17 October 2026: 124 artefacts out of 321). available = 1 was expected at
// first, but a signal in which one beat in two is wrong is not an HRV
// measurement: cleaning drops it (coverage or gaps), and training leaves the
// epoch out instead of learning from noise.
TEST(SignalProcessorIntegration, CleaningDiscardsTheWindowOfTheNoisyMovementCapture) {
    if (!fixture_exists("movement_cat.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";
    const EsHrvFeatures hrv = hrv_after_whole_fixture("movement_cat.csv");
    EXPECT_EQ(hrv.available, 0) << "coverage " << hrv.beat_coverage;
    EXPECT_DOUBLE_EQ(hrv.rmssd_ms, 0.0) << "an unavailable window reports no features";
}

// Values recorded on apnea_4_positions on 22 October 2026: the 8 fields of
// the reading summed over every frame, and the two interval series. The
// dynamic-programming detector was tried for the heart series and dropped
// (no gain after retraining): this test pins that the core uses the greedy
// detector again, and that nothing else moved.
TEST(SignalProcessorIntegration, ReadingAndIntervalsMatchTheRecordedValues) {
    if (!fixture_exists("apnea_4_positions.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";

    EsCoreHandle* handle = es_core_create();
    std::ifstream file(fixture_path("apnea_4_positions.csv"));
    std::string line;
    uint64_t last_ts = 0;
    double sums[8] = {0};
    while (std::getline(file, line)) {
        if (line.empty()) continue;
        const size_t comma = line.find(',');
        last_ts = std::stoull(line.substr(0, comma));
        const std::array<uint8_t, 90> payload = hex_to_payload(line.substr(comma + 1));
        es_core_feed(handle, payload.data(), 90, last_ts);
        EsCoreReading r;
        es_core_get_reading(handle, &r);
        sums[0] += r.heart_rate_bpm;
        sums[1] += r.heart_rate_reliable;
        sums[2] += r.resp_rate_bpm;
        sums[3] += r.resp_rate_reliable;
        sums[4] += r.movement_active;
        sums[5] += r.heart_rate_variability_ms;
        sums[6] += r.resp_rate_variability_ms;
        sums[7] += r.movement_intensity;
    }
    EsHrvFeatures hrv;
    es_core_compute_hrv(handle, last_ts, &hrv);
    std::vector<double> intervals(4096), times(4096);
    const int heart = es_core_get_intervals(handle, ES_CORE_SIGNAL_HEART, intervals.data(), times.data(), 4096);
    const double heart_sum = sum_of(intervals, heart);
    const int resp = es_core_get_intervals(handle, ES_CORE_SIGNAL_RESP, intervals.data(), times.data(), 4096);
    const double resp_sum = sum_of(intervals, resp);
    es_core_destroy(handle);

    // Exact counts; sums of decimals with a relative tolerance of 1e-9, because
    // a change of compiler or flags (FMA) moves the last digit without the
    // behaviour changing.
    const auto near = [](double actual, double expected) {
        EXPECT_NEAR(actual, expected, 1e-9 * std::fabs(expected));
    };
    near(sums[0], 172548.62196999841);
    EXPECT_EQ(sums[1], 807);
    near(sums[2], 33918.189288629779);
    EXPECT_EQ(sums[3], 563);
    EXPECT_EQ(sums[4], 1795);
    near(sums[5], 669681.25270911132);
    near(sums[6], 349184.80461317569);
    // 40160.818577155558 until 5 December 2026: the fix for out-of-order
    // channel-B samples (they no longer make the baseline jump) lowers the
    // intensity by 2.5%; the count of frames in movement does not change.
    near(sums[7], 39143.201123572791);
    EXPECT_EQ(resp, 50);
    near(resp_sum, 256124.0);
    EXPECT_EQ(heart, 336);
    near(heart_sum, 290365.00000000006);
    near(hrv.rmssd_ms, 136.92126138106721);
}

// Plausibility check on the piezo: the heart intervals follow the heart's
// rhythm. The independent reference is PeriodicityEstimator's period on the
// reliable frames; the median interval stays within 10% of it (22 October
// 2026: 856 ms against 918). The number of beats over the whole span is not
// a good reference: changes of position produce no beats by design (the
// reading is not reliable), and 17% were already missing with the old one.
TEST(SignalProcessorIntegration, HeartIntervalsFollowThePeriod) {
    if (!fixture_exists("apnea_4_positions.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";

    EsCoreHandle* handle = es_core_create();
    std::ifstream file(fixture_path("apnea_4_positions.csv"));
    std::string line;
    double bpm_sum = 0.0;
    int reliable_frames = 0;
    while (std::getline(file, line)) {
        if (line.empty()) continue;
        const size_t comma = line.find(',');
        const uint64_t ts = std::stoull(line.substr(0, comma));
        const std::array<uint8_t, 90> payload = hex_to_payload(line.substr(comma + 1));
        es_core_feed(handle, payload.data(), 90, ts);
        EsCoreReading r;
        es_core_get_reading(handle, &r);
        if (!r.heart_rate_reliable) continue;
        bpm_sum += r.heart_rate_bpm;
        ++reliable_frames;
    }
    std::vector<double> intervals(4096), times(4096);
    const int heart = es_core_get_intervals(handle, ES_CORE_SIGNAL_HEART, intervals.data(), times.data(), 4096);
    es_core_destroy(handle);

    ASSERT_GT(reliable_frames, 0);
    ASSERT_GT(heart, 0);
    intervals.resize(heart);
    std::sort(intervals.begin(), intervals.end());
    const double median_ms = intervals[intervals.size() / 2];
    const double period_ms = 60000.0 / (bpm_sum / reliable_frames);
    EXPECT_LE(std::fabs(median_ms - period_ms) / period_ms, 0.10)
        << "mediana " << median_ms << " ms contro periodo " << period_ms << " ms";
}

// After a gap the buffers are cleared and the window has to fill again
// (12 s) before recompute() reaches the reliability checks. Until then the
// reading must not keep claiming the pre-gap values are reliable.
TEST(SignalProcessorIntegration, AJumpBetweenFramesDropsTheReliability) {
    if (!fixture_exists("quiet_59_63bpm.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";

    uint64_t last_ts = 0;
    EsCoreHandle* handle = feed_whole_fixture("quiet_59_63bpm.csv", &last_ts);
    EsCoreReading before;
    es_core_get_reading(handle, &before);
    ASSERT_TRUE(before.heart_rate_reliable || before.resp_rate_reliable);

    // Reconnection one minute later, then a few seconds of frames: past the
    // 5 s recompute cadence, well short of a full 12 s window.
    const std::array<uint8_t, 90> payload{};
    for (uint64_t ts = last_ts + 60000; ts <= last_ts + 67000; ts += 120) {
        es_core_feed(handle, payload.data(), 90, ts);
    }
    EsCoreReading after;
    es_core_get_reading(handle, &after);
    es_core_destroy(handle);

    EXPECT_FALSE(after.heart_rate_reliable);
    EXPECT_FALSE(after.resp_rate_reliable);
}

// A wall clock set back (time zone fix, manual change, network time)
// must not stop the recomputes until the clock catches up again. Synthetic
// frames: only the reading's timestamp is checked, which every recompute sets.
TEST(SignalProcessorIntegration, AClockSetBackKeepsRecomputing) {
    EsCoreHandle* handle = es_core_create();
    const std::array<uint8_t, 90> payload{};
    const uint64_t t0 = 10'000'000;
    for (uint64_t ts = t0; ts <= t0 + 20000; ts += 120) es_core_feed(handle, payload.data(), 90, ts);

    // One hour back, also before the first frame ever seen.
    const uint64_t back = t0 - 3'600'000;
    uint64_t last = back;
    for (uint64_t ts = back; ts <= back + 20000; ts += 120) {
        es_core_feed(handle, payload.data(), 90, ts);
        last = ts;
    }
    EsCoreReading r;
    es_core_get_reading(handle, &r);
    es_core_destroy(handle);

    EXPECT_GE(r.timestamp_ms, back);
    EXPECT_LE(r.timestamp_ms, last);
}

// After a clock set back the window fills again from the new time and
// the reading becomes reliable again (the capture is 32 s: no HRV window).
TEST(SignalProcessorIntegration, AClockSetBackBecomesReliableAgain) {
    if (!fixture_exists("quiet_59_63bpm.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";

    EsCoreHandle* handle = es_core_create();
    const auto feed_at = [&](uint64_t offset_ms) {
        std::ifstream file(fixture_path("quiet_59_63bpm.csv"));
        std::string line;
        uint64_t last = 0;
        while (std::getline(file, line)) {
            if (line.empty()) continue;
            const size_t comma = line.find(',');
            last = offset_ms + std::stoull(line.substr(0, comma));
            const std::array<uint8_t, 90> payload = hex_to_payload(line.substr(comma + 1));
            es_core_feed(handle, payload.data(), 90, last);
        }
        return last;
    };
    feed_at(7'200'000);
    // The same capture again, one hour earlier on the clock.
    const uint64_t last = feed_at(3'600'000);
    EsCoreReading r;
    es_core_get_reading(handle, &r);
    es_core_destroy(handle);

    EXPECT_GE(r.timestamp_ms, 3'600'000u);
    EXPECT_LE(r.timestamp_ms, last);
    EXPECT_TRUE(r.heart_rate_reliable);
}

// The header promises the most recent samples when capacity is short.
TEST(SignalProcessorIntegration, ShortFilteredSignalCopyKeepsTheNewestSamples) {
    if (!fixture_exists("apnea_4_positions.csv")) GTEST_SKIP() << "fixture not present, see research/README.md";

    uint64_t last_ts = 0;
    EsCoreHandle* handle = feed_whole_fixture("apnea_4_positions.csv", &last_ts);
    std::vector<double> full(20000), tail(10);
    const int n = es_core_get_filtered_signal(handle, ES_CORE_SIGNAL_HEART, full.data(), 20000);
    const int m = es_core_get_filtered_signal(handle, ES_CORE_SIGNAL_HEART, tail.data(), 10);
    es_core_destroy(handle);

    ASSERT_GT(n, 10);
    ASSERT_EQ(m, 10);
    for (int i = 0; i < 10; ++i) EXPECT_EQ(tail[i], full[n - 10 + i]);
}

// A null payload is rejected, not dereferenced.
TEST(SignalProcessorIntegration, RejectsNullPayload) {
    EsCoreHandle* handle = es_core_create();
    EXPECT_NE(es_core_feed(handle, nullptr, 90, 0), 0);
    es_core_destroy(handle);
}
