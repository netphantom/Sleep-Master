#include <cmath>
#include <vector>

#include <gtest/gtest.h>

#include "biquad.h"

using essensor::CascadedFilter;
using essensor::make_heart_band_filter;
using essensor::make_resp_band_filter;

namespace {

constexpr double kFs = 500.0;

// RMS of the second half of the output, to ignore the filter's initial
// transient (steady-state, not filtfilt -- the real filtfilt is tested
// in test_signal_processor_integration.cpp).
double steady_state_rms_response(CascadedFilter filter, double freq_hz, double duration_s) {
    const size_t n = static_cast<size_t>(duration_s * kFs);
    std::vector<double> y(n);
    for (size_t i = 0; i < n; ++i) {
        const double t = static_cast<double>(i) / kFs;
        const double x = std::sin(2.0 * M_PI * freq_hz * t);
        y[i] = filter.process(x);
    }
    const size_t half = n / 2;
    double sum_sq = 0.0;
    for (size_t i = half; i < n; ++i) sum_sq += y[i] * y[i];
    return std::sqrt(sum_sq / static_cast<double>(n - half));
}

} // namespace

TEST(Biquad, RespBandPassesInBandTone) {
    // 0.3 Hz is inside the 0.12-0.6 Hz band.
    const double rms = steady_state_rms_response(make_resp_band_filter(), 0.3, 20.0);
    const double input_rms = 1.0 / std::sqrt(2.0); // RMS of a unit-amplitude sine
    EXPECT_GT(rms, 0.3 * input_rms) << "an in-band tone should not be attenuated this much";
}

TEST(Biquad, RespBandAttenuatesOutOfBandTone) {
    // 5 Hz is well outside the 0.12-0.6 Hz band (and close to the heart band).
    const double rms = steady_state_rms_response(make_resp_band_filter(), 5.0, 5.0);
    const double input_rms = 1.0 / std::sqrt(2.0);
    EXPECT_LT(rms, 0.1 * input_rms) << "an out-of-band tone should be strongly attenuated";
}

TEST(Biquad, HeartBandPassesInBandTone) {
    // 1.2 Hz (~72 bpm) is inside the 0.8-3.0 Hz band.
    const double rms = steady_state_rms_response(make_heart_band_filter(), 1.2, 5.0);
    const double input_rms = 1.0 / std::sqrt(2.0);
    EXPECT_GT(rms, 0.3 * input_rms);
}

TEST(Biquad, HeartBandAttenuatesRespFrequency) {
    // 0.25 Hz (~15 breaths/min) should be strongly attenuated by the heart filter.
    const double rms = steady_state_rms_response(make_heart_band_filter(), 0.25, 20.0);
    const double input_rms = 1.0 / std::sqrt(2.0);
    EXPECT_LT(rms, 0.1 * input_rms);
}
