#include "fft.h"

#include <algorithm>
#include <cmath>

namespace essensor {

namespace {

constexpr double kPi = 3.14159265358979323846;

bool is_power_of_two(size_t n) { return n >= 1 && (n & (n - 1)) == 0; }

/* The twiddle sines and cosines are computed inline: for n = 1024 that is
 * ~5000 trigonometric calls per transform, under a millisecond, and the
 * transform runs once per 30s epoch. A precomputed table is worth
 * introducing when a profile says so, not before. */
void transform(double* re, double* im, size_t n, bool inverse) {
    // Bit-reversal permutation.
    for (size_t i = 1, j = 0; i < n; ++i) {
        size_t bit = n >> 1;
        for (; j & bit; bit >>= 1) j ^= bit;
        j ^= bit;
        if (i < j) {
            std::swap(re[i], re[j]);
            std::swap(im[i], im[j]);
        }
    }
    const double sign = inverse ? 1.0 : -1.0;
    for (size_t len = 2; len <= n; len <<= 1) {
        const size_t half = len / 2;
        const size_t stride = n / len;
        for (size_t i = 0; i < n; i += len) {
            for (size_t k = 0; k < half; ++k) {
                const double angle = sign * 2.0 * kPi * static_cast<double>(k * stride) / static_cast<double>(n);
                const double wr = std::cos(angle);
                const double wi = std::sin(angle);
                const size_t a = i + k;
                const size_t b = a + half;
                const double xr = re[b] * wr - im[b] * wi;
                const double xi = re[b] * wi + im[b] * wr;
                re[b] = re[a] - xr;
                im[b] = im[a] - xi;
                re[a] += xr;
                im[a] += xi;
            }
        }
    }
}

} // namespace

bool fft_forward(double* re, double* im, size_t n) {
    if (!re || !im || !is_power_of_two(n) || n < 2) return false;
    transform(re, im, n, false);
    return true;
}

bool fft_inverse(double* re, double* im, size_t n) {
    if (!re || !im || !is_power_of_two(n) || n < 2) return false;
    transform(re, im, n, true);
    const double scale = 1.0 / static_cast<double>(n);
    for (size_t i = 0; i < n; ++i) {
        re[i] *= scale;
        im[i] *= scale;
    }
    return true;
}

size_t fft_next_power_of_two(size_t n) {
    size_t p = 1;
    while (p < n) p <<= 1;
    return p;
}

} // namespace essensor
