#ifndef ESSENSOR_CORE_RING_BUFFER_H
#define ESSENSOR_CORE_RING_BUFFER_H

#include <cstddef>
#include <cstdint>
#include <vector>

namespace essensor {

/* Fixed-capacity circular buffer, with a timestamp attached to each
 * sample. No allocation after construction. Once full, writing a new
 * sample overwrites the oldest one. */
template <typename T>
class RingBuffer {
public:
    explicit RingBuffer(size_t capacity)
        : capacity_(capacity), values_(capacity), timestamps_ms_(capacity) {}

    void push(T value, uint64_t timestamp_ms) {
        values_[write_idx_] = value;
        timestamps_ms_[write_idx_] = timestamp_ms;
        write_idx_ = (write_idx_ + 1) % capacity_;
        if (size_ < capacity_) ++size_;
    }

    void clear() {
        write_idx_ = 0;
        size_ = 0;
    }

    size_t size() const { return size_; }
    size_t capacity() const { return capacity_; }
    bool full() const { return size_ == capacity_; }

    /* index 0 = oldest available sample, size()-1 = most recent. */
    T value_at(size_t index) const {
        return values_[physical_index(index)];
    }

    uint64_t timestamp_at(size_t index) const {
        return timestamps_ms_[physical_index(index)];
    }

    /* Copies the last 'count' samples (or fewer if not available) into
     * 'out', oldest to newest. Returns how many were written. */
    size_t copy_last(size_t count, T* out) const {
        const size_t n = count < size_ ? count : size_;
        const size_t start = size_ - n;
        for (size_t i = 0; i < n; ++i) {
            out[i] = value_at(start + i);
        }
        return n;
    }

private:
    size_t physical_index(size_t logical_index) const {
        // logical_index 0 == oldest sample.
        const size_t oldest_physical = full() ? write_idx_ : 0;
        return (oldest_physical + logical_index) % capacity_;
    }

    size_t capacity_;
    std::vector<T> values_;
    std::vector<uint64_t> timestamps_ms_;
    size_t write_idx_ = 0;
    size_t size_ = 0;
};

} // namespace essensor

#endif // ESSENSOR_CORE_RING_BUFFER_H
