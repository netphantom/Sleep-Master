#include <gtest/gtest.h>

#include <vector>

#include "beat_interval_buffer.h"

// 1e9 as the upper bound means "no bound": the instants are seconds from the
// start of the session, so they stay many orders of magnitude below it.

TEST(BeatIntervalBuffer, ProducesIntervalsBetweenConsecutivePeaks) {
    essensor::BeatIntervalBuffer buffer(16, 0.35, 1.3);
    buffer.push(10.0);
    buffer.push(11.0);
    buffer.push(11.8);

    std::vector<double> intervals(8, -1.0), times(8, -1.0);
    const size_t n = buffer.snapshot(intervals.data(), times.data(), intervals.size(), 0.0, 1e9);

    ASSERT_EQ(n, 2u);
    EXPECT_NEAR(intervals[0], 1000.0, 1e-9);
    EXPECT_NEAR(intervals[1], 800.0, 1e-9);
    EXPECT_NEAR(times[0], 11.0, 1e-9) << "the instant is the one of the peak that closes the interval";
    EXPECT_NEAR(times[1], 11.8, 1e-9);
}

TEST(BeatIntervalBuffer, DropsIntervalsOutsideThePhysiologicalBand) {
    essensor::BeatIntervalBuffer buffer(16, 0.35, 1.3);
    buffer.push(10.0);
    buffer.push(10.1);   // 100ms: a spurious beat, too close
    buffer.push(12.5);   // 2.4s after 10.1: a missed beat
    buffer.push(13.5);   // 1.0s: valido

    std::vector<double> intervals(8, -1.0), times(8, -1.0);
    const size_t n = buffer.snapshot(intervals.data(), times.data(), intervals.size(), 0.0, 1e9);

    ASSERT_EQ(n, 1u) << "only the last interval is in band";
    EXPECT_NEAR(intervals[0], 1000.0, 1e-9);
}

TEST(BeatIntervalBuffer, IgnoresPeaksThatAreNotNewerThanTheLastOne) {
    // The recompute windows overlap, so the same peak arrives several
    // times: counting it twice would create zero-length intervals.
    essensor::BeatIntervalBuffer buffer(16, 0.35, 1.3);
    buffer.push(10.0);
    buffer.push(11.0);
    buffer.push(11.0);
    buffer.push(10.5);

    std::vector<double> intervals(8, -1.0), times(8, -1.0);
    EXPECT_EQ(buffer.snapshot(intervals.data(), times.data(), intervals.size(), 0.0, 1e9), 1u);
}

TEST(BeatIntervalBuffer, SnapshotHonoursTheFromBound) {
    essensor::BeatIntervalBuffer buffer(16, 0.35, 1.3);
    for (int i = 0; i < 10; ++i) buffer.push(100.0 + i * 1.0);

    std::vector<double> intervals(16, -1.0), times(16, -1.0);
    const size_t n = buffer.snapshot(intervals.data(), times.data(), intervals.size(), 105.0, 1e9);

    // from_s is inclusive ("instant >= from_s"), so the interval that
    // closes exactly at 105.0 is in.
    ASSERT_EQ(n, 5u) << "intervals closing at 105, 106, 107, 108, 109";
    EXPECT_NEAR(times[0], 105.0, 1e-9);
    EXPECT_NEAR(times[4], 109.0, 1e-9);
}

TEST(BeatIntervalBuffer, OverwritesTheOldestOnceFull) {
    essensor::BeatIntervalBuffer buffer(4, 0.35, 1.3);
    for (int i = 0; i < 10; ++i) buffer.push(100.0 + i * 1.0);

    std::vector<double> intervals(8, -1.0), times(8, -1.0);
    const size_t n = buffer.snapshot(intervals.data(), times.data(), intervals.size(), 0.0, 1e9);

    ASSERT_EQ(n, 4u);
    EXPECT_NEAR(times[3], 109.0, 1e-9) << "the most recent ones survive";
    EXPECT_NEAR(times[0], 106.0, 1e-9);
}

TEST(BeatIntervalBuffer, ResetEmptiesEverything) {
    essensor::BeatIntervalBuffer buffer(16, 0.35, 1.3);
    buffer.push(10.0);
    buffer.push(11.0);
    buffer.reset();

    std::vector<double> intervals(8, -1.0), times(8, -1.0);
    EXPECT_EQ(buffer.snapshot(intervals.data(), times.data(), intervals.size(), 0.0, 1e9), 0u);
    EXPECT_EQ(buffer.size(), 0u);
}

TEST(BeatIntervalBuffer, SnapshotHonoursTheUpperBoundToo) {
    // Without an upper bound, asking for the window of an old epoch would
    // pull in every later interval: after a clock jump or a service
    // restart that would be data from the future.
    essensor::BeatIntervalBuffer buffer(16, 0.35, 1.3);
    for (int i = 0; i < 10; ++i) buffer.push(100.0 + i * 1.0);

    std::vector<double> intervals(16, -1.0), times(16, -1.0);
    const size_t n = buffer.snapshot(intervals.data(), times.data(), intervals.size(), 103.0, 106.0);

    ASSERT_EQ(n, 4u) << "intervals closing at 103, 104, 105, 106";
    EXPECT_NEAR(times[0], 103.0, 1e-9);
    EXPECT_NEAR(times[3], 106.0, 1e-9);
}
