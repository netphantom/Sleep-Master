#ifndef ESSENSOR_CORE_FFT_H
#define ESSENSOR_CORE_FFT_H

#include <cstddef>

namespace essensor {

/* In-place radix-2 FFT (Cooley-Tukey, decimation in time).
 *
 * 're' and 'im' must both hold 'n' doubles and 'n' must be a power of two:
 * they return false without touching the buffers otherwise. They do not
 * allocate. Like the rest of the core, they are not thread-safe. */
bool fft_forward(double* re, double* im, size_t n);
bool fft_inverse(double* re, double* im, size_t n);

/* The power of two >= n, to size the caller's buffers. */
size_t fft_next_power_of_two(size_t n);

} // namespace essensor

#endif // ESSENSOR_CORE_FFT_H
