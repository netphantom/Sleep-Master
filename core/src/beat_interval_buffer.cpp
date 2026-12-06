#include "beat_interval_buffer.h"

namespace essensor {

BeatIntervalBuffer::BeatIntervalBuffer(size_t capacity, double min_interval_s, double max_interval_s)
    : capacity_(capacity == 0 ? 1 : capacity),
      min_interval_s_(min_interval_s),
      max_interval_s_(max_interval_s),
      interval_ms_(capacity == 0 ? 1 : capacity),
      time_s_(capacity == 0 ? 1 : capacity) {}

void BeatIntervalBuffer::push(double time_s) {
    if (!has_last_) {
        last_time_s_ = time_s;
        has_last_ = true;
        return;
    }
    const double interval_s = time_s - last_time_s_;
    if (interval_s <= 0.0) return; // peak an earlier window already reported
    last_time_s_ = time_s;
    if (interval_s < min_interval_s_ || interval_s > max_interval_s_) return;

    interval_ms_[write_idx_] = interval_s * 1000.0;
    time_s_[write_idx_] = time_s;
    write_idx_ = (write_idx_ + 1) % capacity_;
    if (size_ < capacity_) ++size_;
}

void BeatIntervalBuffer::reset() {
    write_idx_ = 0;
    size_ = 0;
    has_last_ = false;
    last_time_s_ = 0.0;
}

size_t BeatIntervalBuffer::physical_index(size_t logical_index) const {
    const size_t oldest = size_ == capacity_ ? write_idx_ : 0;
    return (oldest + logical_index) % capacity_;
}

size_t BeatIntervalBuffer::snapshot(double* interval_ms, double* time_s, size_t capacity,
                                    double from_s, double to_s) const {
    if (!interval_ms || !time_s || capacity == 0) return 0;
    size_t written = 0;
    for (size_t i = 0; i < size_ && written < capacity; ++i) {
        const size_t p = physical_index(i);
        if (time_s_[p] < from_s || time_s_[p] > to_s) continue;
        interval_ms[written] = interval_ms_[p];
        time_s[written] = time_s_[p];
        ++written;
    }
    return written;
}

} // namespace essensor
