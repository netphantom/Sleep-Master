#include "interval_cleaner.h"

#include <algorithm>
#include <cmath>
#include <vector>

namespace essensor {

size_t mark_valid_intervals(const double* interval_ms, size_t count, size_t neighbours,
                            double max_deviation, uint8_t* valid_out) {
    if (!interval_ms || !valid_out || count == 0) return 0;

    const size_t half = neighbours / 2;
    std::vector<double> window;
    window.reserve(2 * half + 1);
    size_t valid_count = 0;
    for (size_t i = 0; i < count; ++i) {
        const size_t lo = i > half ? i - half : 0;
        const size_t hi = std::min(count, i + half + 1);
        window.assign(interval_ms + lo, interval_ms + hi);
        const size_t mid = window.size() / 2;
        std::nth_element(window.begin(), window.begin() + static_cast<std::ptrdiff_t>(mid), window.end());
        double median = window[mid];
        if (window.size() % 2 == 0) {
            // Even window (near an edge): the median is the mean of the two middle values.
            const double lower = *std::max_element(window.begin(), window.begin() + static_cast<std::ptrdiff_t>(mid));
            median = 0.5 * (median + lower);
        }
        const bool ok = interval_ms[i] > 0.0 && median > 0.0
                        && std::fabs(interval_ms[i] - median) <= max_deviation * median;
        valid_out[i] = ok ? 1 : 0;
        if (ok) ++valid_count;
    }
    return valid_count;
}

} // namespace essensor
