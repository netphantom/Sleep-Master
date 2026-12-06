#include "beat_detector.h"

#include <algorithm>
#include <cmath>
#include <vector>

namespace essensor {

BeatDetector::BeatDetector(double sample_rate_hz, double min_interval_s, double max_interval_s)
    : fs_(sample_rate_hz), min_interval_s_(min_interval_s), max_interval_s_(max_interval_s) {}

double BeatDetector::local_maxima(const double* samples, size_t count, std::vector<size_t>& indices,
                                  std::vector<double>& values) const {
    // Pass 1: collect every local maximum's index and value. A threshold
    // relative to the single tallest sample in the window is not robust
    // on real physiological signals -- one unusually tall beat (or a
    // brief artifact) inflates that single max and pushes every normal
    // beat below it, undercounting real peaks. The median of all local
    // maxima is a much more stable reference: half of them are above it
    // by construction, regardless of one or two outliers.
    indices.clear();
    values.clear();
    for (size_t i = 1; i + 1 < count; ++i) {
        const bool is_local_max = samples[i] > samples[i - 1] && samples[i] >= samples[i + 1];
        if (!is_local_max) continue;
        indices.push_back(i);
        values.push_back(samples[i]);
    }
    if (values.empty()) return 0.0;

    std::vector<double> sorted_values = values;
    std::sort(sorted_values.begin(), sorted_values.end());
    return sorted_values[sorted_values.size() / 2];
}

void BeatDetector::collect_peaks(const double* samples, size_t count, double expected_interval_s,
                                 std::vector<size_t>& out_indices) const {
    out_indices.clear();
    if (count < 2) return;

    const double refractory_s = expected_interval_s > 0.0 ? 0.6 * expected_interval_s : min_interval_s_;

    std::vector<size_t> local_max_indices;
    std::vector<double> local_max_values;
    const double median = local_maxima(samples, count, local_max_indices, local_max_values);
    // Flat or monotonic signal (no local maxima, or all of them at the noise floor).
    if (median <= 1e-9) return;

    const double amplitude_threshold = 0.5 * median;
    const size_t refractory_samples = static_cast<size_t>(refractory_s * fs_);

    // Pass 2: apply the amplitude threshold and refractory period over
    // the same local maxima (already found in pass 1, no need to
    // re-scan the raw samples).
    size_t last_peak_index = 0;
    bool has_last_peak = false;
    for (size_t k = 0; k < local_max_indices.size(); ++k) {
        if (local_max_values[k] < amplitude_threshold) continue;
        const size_t i = local_max_indices[k];
        if (has_last_peak && (i - last_peak_index) < refractory_samples) continue;
        out_indices.push_back(i);
        last_peak_index = i;
        has_last_peak = true;
    }

}

size_t BeatDetector::peaks(const double* samples, size_t count, double expected_interval_s,
                           double* out_time_s, size_t capacity) const {
    if (!samples || !out_time_s || capacity == 0) return 0;
    std::vector<size_t> peak_indices;
    collect_peaks(samples, count, expected_interval_s, peak_indices);
    const size_t n = peak_indices.size() < capacity ? peak_indices.size() : capacity;
    for (size_t i = 0; i < n; ++i) {
        out_time_s[i] = static_cast<double>(peak_indices[i]) / fs_;
    }
    return n;
}

size_t BeatDetector::tracked_peaks(const double* samples, size_t count, double expected_interval_s,
                                   double* out_time_s, size_t capacity,
                                   const TrackedPeakParams* params) const {
    if (!samples || !out_time_s || capacity == 0) return 0;
    if (expected_interval_s <= 0.0) return peaks(samples, count, expected_interval_s, out_time_s, capacity);
    const TrackedPeakParams p = params ? *params : TrackedPeakParams{};

    std::vector<size_t> local_max_indices;
    std::vector<double> local_max_values;
    const double median = local_maxima(samples, count, local_max_indices, local_max_values);
    if (median <= 1e-9) return 0;

    // Candidates: every local maximum above a floor lower than peaks()'s
    // threshold, so a weak but real beat stays in the running; its score is
    // its height relative to the median.
    std::vector<size_t> cand;
    std::vector<double> score;
    for (size_t k = 0; k < local_max_indices.size(); ++k) {
        if (local_max_values[k] < p.candidate_floor * median) continue;
        cand.push_back(local_max_indices[k]);
        score.push_back(local_max_values[k] / median);
    }
    if (cand.size() < 2) return 0;

    // Distances in samples: exact for the integer sample grid, so equal
    // deviations give equal costs and ties resolve the same way every time.
    const double period = expected_interval_s * fs_;
    const double max_back = 2.8 * period; // the k = 2 limit
    constexpr size_t kNone = static_cast<size_t>(-1);
    std::vector<double> best(cand.size());
    std::vector<size_t> prev(cand.size(), kNone);
    size_t first = 0;
    for (size_t j = 0; j < cand.size(); ++j) {
        while (static_cast<double>(cand[j] - cand[first]) > max_back) ++first;
        double gain_max = 0.0; // max(0, ...): a chain may start here
        // Ascending i with a strict '>' : on a tie the earlier candidate wins.
        for (size_t i = first; i < j; ++i) {
            const double delta = static_cast<double>(cand[j] - cand[i]);
            for (int k = 1; k <= 2; ++k) {
                const double dev = (delta - k * period) / (k * period);
                if (std::fabs(dev) > 0.4) continue;
                const double gain = best[i] - p.tightness * dev * dev - p.miss_penalty * (k - 1);
                if (gain > gain_max) {
                    gain_max = gain;
                    prev[j] = i;
                }
            }
        }
        best[j] = score[j] + gain_max;
    }

    size_t end = 0;
    for (size_t j = 1; j < cand.size(); ++j) {
        if (best[j] > best[end]) end = j;
    }
    std::vector<size_t> chain;
    for (size_t j = end; j != kNone; j = prev[j]) chain.push_back(cand[j]);
    std::reverse(chain.begin(), chain.end());

    const size_t n = chain.size() < capacity ? chain.size() : capacity;
    for (size_t i = 0; i < n; ++i) out_time_s[i] = static_cast<double>(chain[i]) / fs_;
    return n;
}

BeatDetectorResult BeatDetector::analyze(const double* samples, size_t count, double expected_interval_s) const {
    BeatDetectorResult result;
    if (count < 2) return result;

    // When a period hint is available, work in a tight band around it
    // (rejects same-cycle secondary maxima); otherwise fall back to the
    // broad physiological band.
    const double band_min_s = expected_interval_s > 0.0 ? 0.5 * expected_interval_s : min_interval_s_;
    const double band_max_s = expected_interval_s > 0.0 ? 1.8 * expected_interval_s : max_interval_s_;
    std::vector<size_t> peak_indices;
    collect_peaks(samples, count, expected_interval_s, peak_indices);

    result.beat_count = static_cast<int>(peak_indices.size());
    if (peak_indices.size() < 3) return result;

    // One entry per gap between consecutive accepted peaks; "valid"
    // means the gap's duration falls inside the accepted band. Kept
    // positionally aligned (not compacted) so successive differences
    // below are only ever taken between truly adjacent peak-to-peak
    // intervals -- an interval dropped for being out of band must not
    // let its neighbors be diffed against each other as if adjacent.
    std::vector<double> intervals_ms(peak_indices.size() - 1, 0.0);
    std::vector<bool> interval_valid(peak_indices.size() - 1, false);
    for (size_t k = 1; k < peak_indices.size(); ++k) {
        const double interval_s = static_cast<double>(peak_indices[k] - peak_indices[k - 1]) / fs_;
        if (interval_s < band_min_s || interval_s > band_max_s) continue;
        intervals_ms[k - 1] = interval_s * 1000.0;
        interval_valid[k - 1] = true;
    }

    double sum_sq_diff = 0.0;
    int diff_count = 0;
    for (size_t k = 1; k < intervals_ms.size(); ++k) {
        if (!interval_valid[k] || !interval_valid[k - 1]) continue;
        const double diff = intervals_ms[k] - intervals_ms[k - 1];
        sum_sq_diff += diff * diff;
        ++diff_count;
    }
    if (diff_count < 1) return result;

    result.variability_ms = std::sqrt(sum_sq_diff / static_cast<double>(diff_count));
    result.found = true;
    return result;
}

} // namespace essensor
