#ifndef ESSENSOR_CORE_BEAT_INTERVAL_BUFFER_H
#define ESSENSOR_CORE_BEAT_INTERVAL_BUFFER_H

#include <cstddef>
#include <vector>

namespace essensor {

/* Accumulates the intervals between consecutive peaks over a window far
 * longer than the one SignalProcessor keeps of the signal itself:
 * frequency-domain HRV needs minutes of intervals, not 12 seconds of
 * samples.
 *
 * The buffer knows nothing about epochs or windows: it takes peak times
 * and returns the intervals newer than a given instant. It drops
 * intervals outside the physiological band, because an out-of-band
 * interval is a missed or spurious peak rather than a measurement, and it
 * ignores peaks no newer than the last one, because the recompute windows
 * overlap and the same peak arrives several times.
 *
 * One class, two instances in the core: heart (0.35-1.3s band) and
 * respiration (1.67-8.33s). */
class BeatIntervalBuffer {
public:
    BeatIntervalBuffer(size_t capacity, double min_interval_s, double max_interval_s);

    void push(double time_s);
    void reset();

    size_t size() const { return size_; }

    /* Copies the intervals whose closing instant is in [from_s, to_s],
     * oldest to newest, into two parallel caller-owned arrays. Returns how
     * many it wrote. Both bounds are inclusive. The upper bound matters: a
     * window asked for a stale epoch must not pull in the intervals that
     * came after it, which a clock jump or a service restart would
     * otherwise make look like data from the future. */
    size_t snapshot(double* interval_ms, double* time_s, size_t capacity,
                    double from_s, double to_s) const;

private:
    size_t physical_index(size_t logical_index) const;

    size_t capacity_;
    double min_interval_s_;
    double max_interval_s_;
    std::vector<double> interval_ms_;
    std::vector<double> time_s_;
    size_t write_idx_ = 0;
    size_t size_ = 0;
    double last_time_s_ = 0.0;
    bool has_last_ = false;
};

} // namespace essensor

#endif // ESSENSOR_CORE_BEAT_INTERVAL_BUFFER_H
