#include <gtest/gtest.h>

#include <cmath>
#include <vector>

#include "fft.h"

namespace {

constexpr double kPi = 3.14159265358979323846;

// Direct O(n^2) DFT: slow but obviously correct, used as the reference.
void naive_dft(const std::vector<double>& in_re, std::vector<double>& out_re, std::vector<double>& out_im) {
    const size_t n = in_re.size();
    out_re.assign(n, 0.0);
    out_im.assign(n, 0.0);
    for (size_t k = 0; k < n; ++k) {
        for (size_t t = 0; t < n; ++t) {
            const double angle = -2.0 * kPi * static_cast<double>(k * t) / static_cast<double>(n);
            out_re[k] += in_re[t] * std::cos(angle);
            out_im[k] += in_re[t] * std::sin(angle);
        }
    }
}

} // namespace

TEST(Fft, MatchesNaiveDftOnAKnownSignal) {
    const size_t n = 64;
    std::vector<double> re(n), im(n, 0.0);
    for (size_t i = 0; i < n; ++i) {
        const double t = static_cast<double>(i);
        re[i] = std::sin(2.0 * kPi * 5.0 * t / static_cast<double>(n)) + 0.3 * std::cos(2.0 * kPi * 11.0 * t / static_cast<double>(n));
    }
    std::vector<double> expected_re, expected_im;
    naive_dft(re, expected_re, expected_im);

    ASSERT_TRUE(essensor::fft_forward(re.data(), im.data(), n));

    for (size_t k = 0; k < n; ++k) {
        EXPECT_NEAR(re[k], expected_re[k], 1e-9) << "bin " << k;
        EXPECT_NEAR(im[k], expected_im[k], 1e-9) << "bin " << k;
    }
}

TEST(Fft, InverseOfForwardReturnsTheInput) {
    const size_t n = 1024;
    std::vector<double> re(n), im(n, 0.0), original(n);
    for (size_t i = 0; i < n; ++i) {
        re[i] = std::sin(0.01 * static_cast<double>(i)) + 0.5 * std::cos(0.13 * static_cast<double>(i));
        original[i] = re[i];
    }

    ASSERT_TRUE(essensor::fft_forward(re.data(), im.data(), n));
    ASSERT_TRUE(essensor::fft_inverse(re.data(), im.data(), n));

    for (size_t i = 0; i < n; ++i) {
        EXPECT_NEAR(re[i], original[i], 1e-9) << "campione " << i;
        EXPECT_NEAR(im[i], 0.0, 1e-9) << "campione " << i;
    }
}

// A size that is not a power of two must be refused,
// not read out of bounds.
TEST(Fft, RejectsSizesThatAreNotPowersOfTwo) {
    std::vector<double> re(100, 1.0), im(100, 0.0);

    EXPECT_FALSE(essensor::fft_forward(re.data(), im.data(), 100));
    EXPECT_FALSE(essensor::fft_inverse(re.data(), im.data(), 100));
    EXPECT_FALSE(essensor::fft_forward(re.data(), im.data(), 0));
    EXPECT_FALSE(essensor::fft_forward(nullptr, im.data(), 64));
    EXPECT_DOUBLE_EQ(re[0], 1.0) << "a refusal must not touch the buffers";
}

TEST(Fft, NextPowerOfTwoCoversTheWindowSizeWeUse) {
    EXPECT_EQ(essensor::fft_next_power_of_two(1), 1u);
    EXPECT_EQ(essensor::fft_next_power_of_two(1000), 1024u);
    EXPECT_EQ(essensor::fft_next_power_of_two(1024), 1024u);
    EXPECT_EQ(essensor::fft_next_power_of_two(1025), 2048u);
}
