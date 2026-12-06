#include <gtest/gtest.h>

#include "movement_gate.h"

using essensor::MovementGate;

namespace {
constexpr double kThreshold = 8.0;
constexpr double kSuppressionS = 40.0;
constexpr double kBaselineTauS = 5.0;
}

TEST(MovementGate, QuietStaysNotActive) {
    MovementGate gate(kThreshold, kSuppressionS, kBaselineTauS);
    uint64_t t = 0;
    for (int i = 0; i < 100; ++i) {
        gate.update(128.0, t);
        t += 4; // ~250 Hz
    }
    EXPECT_FALSE(gate.movement_active(t));
}

TEST(MovementGate, EventTriggersSuppressionWindow) {
    MovementGate gate(kThreshold, kSuppressionS, kBaselineTauS);
    uint64_t t = 0;
    for (int i = 0; i < 100; ++i) {
        gate.update(128.0, t);
        t += 4;
    }
    ASSERT_FALSE(gate.movement_active(t));

    // Event: a clear deviation from the baseline.
    gate.update(200.0, t);
    EXPECT_TRUE(gate.movement_active(t));

    // Right after the event starts, still inside the suppression window.
    EXPECT_TRUE(gate.movement_active(t + static_cast<uint64_t>(kSuppressionS * 1000.0) - 1000));

    // After the suppression window ends (and no other event in between).
    EXPECT_FALSE(gate.movement_active(t + static_cast<uint64_t>(kSuppressionS * 1000.0) + 1000));
}

TEST(MovementGate, RepeatedEventsExtendSuppressionWindow) {
    MovementGate gate(kThreshold, kSuppressionS, kBaselineTauS);
    uint64_t t = 0;
    for (int i = 0; i < 100; ++i) {
        gate.update(128.0, t);
        t += 4;
    }
    const uint64_t first_event_t = t;
    gate.update(200.0, first_event_t);

    // A second event halfway through the first event's suppression
    // window: it should restart the window from this new instant.
    const uint64_t second_event_t = first_event_t + static_cast<uint64_t>(kSuppressionS * 1000.0 / 2);
    gate.update(210.0, second_event_t);

    const uint64_t just_after_first_window = first_event_t + static_cast<uint64_t>(kSuppressionS * 1000.0) + 500;
    EXPECT_TRUE(gate.movement_active(just_after_first_window))
        << "the second event should have extended suppression past the end of the first window";

    const uint64_t after_second_window = second_event_t + static_cast<uint64_t>(kSuppressionS * 1000.0) + 1000;
    EXPECT_FALSE(gate.movement_active(after_second_window));
}

TEST(MovementGate, BaselineDoesNotDriftDuringEvent) {
    MovementGate gate(kThreshold, kSuppressionS, kBaselineTauS);
    uint64_t t = 0;
    for (int i = 0; i < 100; ++i) {
        gate.update(128.0, t);
        t += 4;
    }
    // A sustained event (not just one sample) must not drag the baseline
    // toward the new value while the event is active: if it did, a long
    // enough event would stop being detected as a deviation. Verified
    // indirectly: after the event, returning to the original resting
    // value (128) must not be seen as a NEW event (which would indicate
    // the baseline had shifted toward the event's value).
    for (int i = 0; i < 50; ++i) {
        gate.update(200.0, t); // stays inside the suppression window, still "event"
        t += 4;
    }
    const uint64_t after_suppression = t + static_cast<uint64_t>(kSuppressionS * 1000.0) + 1000;
    gate.update(128.0, after_suppression); // back to the original resting value
    EXPECT_FALSE(gate.movement_active(after_suppression))
        << "returning to the original resting value must not be seen as a new event";
}

TEST(MovementGate, PeakDeviationTracksLargestDeviationSinceReset) {
    MovementGate gate(kThreshold, kSuppressionS, kBaselineTauS);
    uint64_t t = 0;
    for (int i = 0; i < 100; ++i) {
        gate.update(128.0, t);
        t += 4;
    }
    EXPECT_NEAR(gate.peak_deviation(), 0.0, 0.5) << "quiet baseline: peak deviation should stay near zero";

    gate.update(140.0, t); // deviation ~12
    t += 4;
    gate.update(200.0, t); // deviation ~72, should become the new peak
    t += 4;
    gate.update(150.0, t); // deviation ~22, smaller than the peak already seen

    EXPECT_GT(gate.peak_deviation(), 60.0) << "peak should reflect the largest deviation seen, not the latest sample";
}

TEST(MovementGate, ResetPeakClearsAccumulatedPeak) {
    MovementGate gate(kThreshold, kSuppressionS, kBaselineTauS);
    uint64_t t = 0;
    for (int i = 0; i < 100; ++i) {
        gate.update(128.0, t);
        t += 4;
    }
    gate.update(200.0, t);
    ASSERT_GT(gate.peak_deviation(), 60.0);

    gate.reset_peak();
    EXPECT_EQ(gate.peak_deviation(), 0.0);

    t += 4;
    gate.update(128.0, t); // back to baseline, small deviation
    EXPECT_LT(gate.peak_deviation(), 5.0) << "after reset, peak should only reflect samples since the reset";
}

// Channel-B samples of one frame are stamped up to ~116 ms after its
// arrival, so the next frame's first samples can carry an earlier timestamp.
// An out-of-order sample must not snap the baseline onto itself (the
// unsigned dt used to wrap around and make alpha = 1).
TEST(MovementGate, OutOfOrderSampleDoesNotSnapTheBaseline) {
    MovementGate gate(kThreshold, kSuppressionS, kBaselineTauS);
    uint64_t t = 0;
    for (int i = 0; i < 100; ++i) {
        gate.update(128.0, t);
        t += 4;
    }
    gate.update(132.0, t);        // small deviation, baseline barely moves
    gate.update(132.0, t - 50);   // earlier than the previous sample
    // Still ~11 above a ~128 baseline: an event. A snapped baseline (132)
    // would see only 7 and miss it.
    gate.update(139.0, t + 4);
    EXPECT_TRUE(gate.movement_active(t + 4));
}

// A wall clock set back (NTP, manual change) must not leave the suppression
// window and the last update in the future.
TEST(MovementGate, ClockSetBackDoesNotFreezeTheGate) {
    MovementGate gate(kThreshold, kSuppressionS, kBaselineTauS);
    const uint64_t t0 = 10'000'000;
    gate.update(128.0, t0);
    gate.update(200.0, t0 + 4);   // event: suppressed until t0 + 40 s
    ASSERT_TRUE(gate.movement_active(t0 + 1000));

    const uint64_t back = t0 - 3'600'000;  // clock one hour back
    gate.update(128.0, back);
    EXPECT_FALSE(gate.movement_active(back + 1000));
}
