#include <gtest/gtest.h>

#include <cmath>
#include <cstdint>
#include <vector>

#include "essensor_core.h"
#include "interval_cleaner.h"

namespace {

using essensor::kIntervalCleanMaxDeviation;
using essensor::kIntervalCleanNeighbours;
using essensor::mark_valid_intervals;

std::vector<uint8_t> clean(const std::vector<double>& intervals) {
    std::vector<uint8_t> valid(intervals.size(), 2); // 2 = never written
    mark_valid_intervals(intervals.data(), intervals.size(), kIntervalCleanNeighbours,
                         kIntervalCleanMaxDeviation, valid.data());
    return valid;
}

} // namespace

TEST(IntervalCleaner, ConstantSeriesIsAllValid) {
    const std::vector<double> intervals(40, 1000.0);
    std::vector<uint8_t> valid(intervals.size());
    const size_t count = mark_valid_intervals(intervals.data(), intervals.size(), kIntervalCleanNeighbours,
                                              kIntervalCleanMaxDeviation, valid.data());
    EXPECT_EQ(count, intervals.size());
    for (uint8_t v : valid) EXPECT_EQ(v, 1);
}

TEST(IntervalCleaner, AnExtraBeatMarksBothHalvesOfTheSplitInterval) {
    // An extra peak splits a 1000 ms interval into two of 500 ms.
    std::vector<double> intervals(30, 1000.0);
    intervals[15] = 500.0;
    intervals.insert(intervals.begin() + 16, 500.0);
    const std::vector<uint8_t> valid = clean(intervals);
    EXPECT_EQ(valid[15], 0);
    EXPECT_EQ(valid[16], 0);
    for (size_t i = 0; i < valid.size(); ++i) {
        if (i != 15 && i != 16) EXPECT_EQ(valid[i], 1) << "indice " << i;
    }
}

TEST(IntervalCleaner, AMissedBeatMarksTheDoubledInterval) {
    std::vector<double> intervals(30, 1000.0);
    intervals[15] = 2000.0;
    const std::vector<uint8_t> valid = clean(intervals);
    EXPECT_EQ(valid[15], 0);
    EXPECT_EQ(valid[14], 1);
    EXPECT_EQ(valid[16], 1);
}

TEST(IntervalCleaner, AnEctopicShortLongPairMarksBoth) {
    std::vector<double> intervals(30, 1000.0);
    intervals[15] = 600.0;
    intervals[16] = 1400.0;
    const std::vector<uint8_t> valid = clean(intervals);
    EXPECT_EQ(valid[15], 0);
    EXPECT_EQ(valid[16], 0);
    EXPECT_EQ(valid[14], 1);
    EXPECT_EQ(valid[17], 1);
}

TEST(IntervalCleaner, PhysiologicalVariabilityMarksNothing) {
    // A +-5% modulation: true variability, not an artefact.
    std::vector<double> intervals;
    for (int i = 0; i < 60; ++i) intervals.push_back(1000.0 + 50.0 * std::sin(0.7 * i));
    const std::vector<uint8_t> valid = clean(intervals);
    for (size_t i = 0; i < valid.size(); ++i) EXPECT_EQ(valid[i], 1) << "indice " << i;
}

TEST(IntervalCleaner, EdgesUseTheNeighboursAvailable) {
    // Fewer than 11 intervals in all, and the anomalous one is the last.
    const std::vector<double> intervals = {1000.0, 1000.0, 2000.0};
    const std::vector<uint8_t> valid = clean(intervals);
    EXPECT_EQ(valid[0], 1);
    EXPECT_EQ(valid[1], 1);
    EXPECT_EQ(valid[2], 0);
}

TEST(IntervalCleaner, ReturnsTheNumberOfValidIntervals) {
    std::vector<double> intervals(30, 1000.0);
    intervals[10] = 2000.0;
    std::vector<uint8_t> valid(intervals.size());
    const size_t count = mark_valid_intervals(intervals.data(), intervals.size(), kIntervalCleanNeighbours,
                                              kIntervalCleanMaxDeviation, valid.data());
    EXPECT_EQ(count, 29u);
}

TEST(IntervalCleaner, AWiderDeviationLetsAMildOutlierThrough) {
    std::vector<double> intervals(30, 1000.0);
    intervals[10] = 1150.0; // +15%
    std::vector<uint8_t> narrow(intervals.size()), wide(intervals.size());
    mark_valid_intervals(intervals.data(), intervals.size(), kIntervalCleanNeighbours, 0.10, narrow.data());
    mark_valid_intervals(intervals.data(), intervals.size(), kIntervalCleanNeighbours, 0.20, wide.data());
    EXPECT_EQ(narrow[10], 0);
    EXPECT_EQ(wide[10], 1);
}

TEST(IntervalCleaner, ANonPositiveIntervalIsAnArtifactNotAMedian) {
    // Es_hrv_analyze is public and its caller can pass garbage.
    // A series of zeros only has no usable median.
    const std::vector<double> zeros(20, 0.0);
    const std::vector<uint8_t> valid = clean(zeros);
    for (uint8_t v : valid) EXPECT_EQ(v, 0);
    std::vector<double> mixed(20, 1000.0);
    mixed[7] = -5.0;
    EXPECT_EQ(clean(mixed)[7], 0);
}

TEST(IntervalCleaner, EmptyAndNullInputsDoNothing) {
    uint8_t valid[1] = {2};
    const double interval = 1000.0;
    EXPECT_EQ(mark_valid_intervals(&interval, 0, kIntervalCleanNeighbours, kIntervalCleanMaxDeviation, valid), 0u);
    EXPECT_EQ(valid[0], 2) << "with count 0 nothing is written";
    EXPECT_EQ(mark_valid_intervals(nullptr, 5, kIntervalCleanNeighbours, kIntervalCleanMaxDeviation, valid), 0u);
    EXPECT_EQ(mark_valid_intervals(&interval, 1, kIntervalCleanNeighbours, kIntervalCleanMaxDeviation, nullptr), 0u);
}

TEST(IntervalCleanerCApi, MatchesTheCppFunctionAndExposesTheDefaults) {
    EXPECT_EQ(es_interval_clean_neighbours(), static_cast<int>(kIntervalCleanNeighbours));
    EXPECT_DOUBLE_EQ(es_interval_clean_max_deviation(), kIntervalCleanMaxDeviation);

    // A case worked out by hand: two 500 ms intervals (an extra beat) in a
    // 1000 ms series; the median of every window is 1000 ms.
    const double intervals[12] = {1000, 1000, 1000, 1000, 1000, 500, 500, 1000, 1000, 1000, 1000, 1000};
    uint8_t valid[12];
    const int count = es_mark_valid_intervals(intervals, 12, es_interval_clean_neighbours(),
                                              es_interval_clean_max_deviation(), valid);
    EXPECT_EQ(count, 10);
    for (int i = 0; i < 12; ++i) EXPECT_EQ(valid[i], (i == 5 || i == 6) ? 0 : 1) << "indice " << i;
}

TEST(IntervalCleanerCApi, RejectsNegativeCountAndNullPointers) {
    uint8_t valid[1] = {2};
    const double interval = 1000.0;
    EXPECT_EQ(es_mark_valid_intervals(&interval, -3, 11, 0.2, valid), 0);
    EXPECT_EQ(es_mark_valid_intervals(nullptr, 1, 11, 0.2, valid), 0);
    EXPECT_EQ(es_mark_valid_intervals(&interval, 1, 11, 0.2, nullptr), 0);
    EXPECT_EQ(valid[0], 2);
}
