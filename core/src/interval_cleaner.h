#ifndef ESSENSOR_CORE_INTERVAL_CLEANER_H
#define ESSENSOR_CORE_INTERVAL_CLEANER_H

#include <cstddef>
#include <cstdint>

namespace essensor {

/* Marks each interval as valid (1) or artifact (0). An interval deviating
 * more than max_deviation (fraction) from the median of the `neighbours`
 * intervals centred on it is an artifact: an extra beat splits one interval
 * in two short ones, a missed beat makes one twice as long, an ectopic beat
 * gives a short-long pair. Near the edges the median uses the neighbours
 * available. An interval that is not positive is always an artifact. Returns
 * the number of valid intervals; with a null pointer or count 0 it writes
 * nothing and returns 0. */
size_t mark_valid_intervals(const double* interval_ms, size_t count, size_t neighbours,
                            double max_deviation, uint8_t* valid_out);

/* Measured on 20 MESA subjects (ml/src/sleepstage/beat_accuracy.py). */
constexpr size_t kIntervalCleanNeighbours = 11;
constexpr double kIntervalCleanMaxDeviation = 0.20;

} // namespace essensor

#endif // ESSENSOR_CORE_INTERVAL_CLEANER_H
