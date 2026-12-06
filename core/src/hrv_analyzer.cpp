#include "hrv_analyzer.h"

#include "fft.h"
#include "interval_cleaner.h"

#include <algorithm>
#include <cmath>
#include <vector>

namespace essensor {

namespace {

constexpr double kPi = 3.14159265358979323846;
constexpr double kResampleHz = 4.0;
constexpr double kMorletW0 = 6.0;
constexpr size_t kScaleCount = 24;
constexpr double kScaleMinHz = 0.01;
constexpr double kScaleMaxHz = 0.45;
constexpr double kVlfLoHz = 0.003, kVlfHiHz = 0.04;
constexpr double kLfLoHz = 0.04, kLfHiHz = 0.15;
constexpr double kHfLoHz = 0.15, kHfHiHz = 0.4;
/* Keeps divisions finite on a perfectly regular series, where a band's
 * power is legitimately zero. */
constexpr double kEpsilon = 1e-12;
/* Below this many resampled samples the window is too short for the
 * lowest scales to mean anything. */
constexpr size_t kMinResampled = 64;
/* Two intervals are consecutive when the second one starts at the instant the
 * first one ended, give or take the rounding of the timestamps. */
constexpr double kHrvConsecutiveToleranceS = 0.001;

double percentile(std::vector<double> sorted, double fraction) {
    if (sorted.empty()) return 0.0;
    const double pos = fraction * static_cast<double>(sorted.size() - 1);
    const size_t low = static_cast<size_t>(pos);
    const size_t high = low + 1 < sorted.size() ? low + 1 : low;
    const double weight = pos - static_cast<double>(low);
    return sorted[low] * (1.0 - weight) + sorted[high] * weight;
}

/* Interval series resampled at 4Hz with linear interpolation and the mean
 * removed: the DC component dominates the VLF band and carries no stage
 * information. */
std::vector<double> resample(const double* interval_ms, const double* time_s, size_t count) {
    const double start = time_s[0];
    const double end = time_s[count - 1];
    std::vector<double> series;
    const size_t n = static_cast<size_t>((end - start) * kResampleHz);
    if (n < 2) return series;
    series.resize(n);
    size_t j = 0;
    for (size_t i = 0; i < n; ++i) {
        const double t = start + static_cast<double>(i) / kResampleHz;
        while (j + 2 < count && time_s[j + 1] < t) ++j;
        const size_t next = j + 1 < count ? j + 1 : j;
        const double t0 = time_s[j], t1 = time_s[next];
        const double v0 = interval_ms[j], v1 = interval_ms[next];
        series[i] = (t1 > t0) ? v0 + (v1 - v0) * (t - t0) / (t1 - t0) : v0;
    }
    double sum = 0.0;
    for (double v : series) sum += v;
    const double mean = sum / static_cast<double>(series.size());
    for (double& v : series) v -= mean;
    return series;
}

/* Time-average and coefficient of variation of the power envelope over the
 * scales falling in [lo_hz, hi_hz). */
void band_statistics(const std::vector<std::vector<double>>& power, const std::vector<double>& freqs,
                     double lo_hz, double hi_hz, double* mean_out, double* cv_out,
                     std::vector<double>* envelope_out) {
    const size_t n = power.empty() ? 0 : power[0].size();
    std::vector<double> envelope(n, 0.0);
    size_t used = 0;
    for (size_t s = 0; s < freqs.size(); ++s) {
        if (freqs[s] < lo_hz || freqs[s] >= hi_hz) continue;
        for (size_t i = 0; i < n; ++i) envelope[i] += power[s][i];
        ++used;
    }
    if (used > 0) {
        for (size_t i = 0; i < n; ++i) envelope[i] /= static_cast<double>(used);
    }
    double sum = 0.0;
    for (double v : envelope) sum += v;
    const double mean = n > 0 ? sum / static_cast<double>(n) : 0.0;
    double sq_dev = 0.0;
    for (double v : envelope) sq_dev += (v - mean) * (v - mean);
    const double sd = n > 0 ? std::sqrt(sq_dev / static_cast<double>(n)) : 0.0;
    *mean_out = mean;
    *cv_out = sd / (mean + kEpsilon);
    if (envelope_out) *envelope_out = envelope;
}

} // namespace

void analyze_hrv(const double* heart_interval_ms, const double* heart_time_s, size_t heart_count,
                 const double* breath_interval_ms, size_t breath_count,
                 double window_seconds, HrvFeatures* out) {
    if (!out) return;
    *out = HrvFeatures{};
    if (!heart_interval_ms || !heart_time_s || heart_count < kHrvMinIntervals) return;
    if (window_seconds <= 0.0) return;

    // Clean the series first: from here on only valid intervals exist. An
    // artifact is not a short beat, it is a beat the detector got wrong, so
    // it must not enter the time-domain features, the successive differences
    // or the resampled series.
    std::vector<uint8_t> valid(heart_count);
    mark_valid_intervals(heart_interval_ms, heart_count, kIntervalCleanNeighbours,
                         kIntervalCleanMaxDeviation, valid.data());
    std::vector<double> intervals, times;
    intervals.reserve(heart_count);
    times.reserve(heart_count);
    for (size_t i = 0; i < heart_count; ++i) {
        if (!valid[i]) continue;
        intervals.push_back(heart_interval_ms[i]);
        times.push_back(heart_time_s[i]);
    }
    const size_t n = intervals.size();
    if (n < kHrvMinIntervals) return;

    // Coverage: how much of the observed window is actually spanned by valid
    // intervals. A series bunched into one corner of the window, with a hole
    // in the middle, is not a measurement of the window.
    double covered_s = 0.0;
    for (size_t i = 0; i < n; ++i) covered_s += intervals[i] / 1000.0;
    out->beat_coverage = covered_s / window_seconds;
    if (out->beat_coverage < kHrvMinCoverage) return;

    // Holes: coverage is a sum, so it cannot tell a window with one long hole
    // from one with many missed beats. Each interval spans from the previous
    // beat to its closing instant; time not spanned by any valid interval,
    // inside the window or at its edges, must stay short. An artifact leaves
    // exactly such a stretch, so a burst of them makes the window unavailable.
    const double first_open_s = times[0] - intervals[0] / 1000.0;
    if (times[n - 1] - first_open_s < window_seconds - kHrvMaxGapSeconds) return;
    for (size_t i = 1; i < n; ++i) {
        const double unspanned_s = times[i] - times[i - 1] - intervals[i] / 1000.0;
        if (unspanned_s > kHrvMaxGapSeconds) return;
    }

    double sum = 0.0;
    for (double v : intervals) sum += v;
    const double mean_ms = sum / static_cast<double>(n);

    double sum_sq_dev = 0.0;
    for (double v : intervals) sum_sq_dev += (v - mean_ms) * (v - mean_ms);

    // Successive differences only between intervals that really are neighbours
    // in time: the second one must start where the first ended. Neither the
    // position in the input nor the cleaning is enough, because the interval
    // buffer has already dropped the out-of-band ones -- a missed beat
    // doubles an interval past the band -- and the two intervals around that
    // hole sit next to each other with three beats between them.
    double sum_sq_diff = 0.0;
    size_t pairs = 0;
    size_t beyond_50ms = 0;
    for (size_t i = 1; i < n; ++i) {
        if (std::fabs(times[i] - times[i - 1] - intervals[i] / 1000.0) > kHrvConsecutiveToleranceS) continue;
        const double diff = intervals[i] - intervals[i - 1];
        sum_sq_diff += diff * diff;
        if (std::fabs(diff) > 50.0) ++beyond_50ms;
        ++pairs;
    }

    std::vector<double> rates(n);
    for (size_t i = 0; i < n; ++i) rates[i] = 60000.0 / intervals[i];
    double rate_sum = 0.0;
    for (double r : rates) rate_sum += r;
    const double rate_mean = rate_sum / static_cast<double>(n);
    double rate_sq_dev = 0.0;
    for (double r : rates) rate_sq_dev += (r - rate_mean) * (r - rate_mean);

    std::vector<double> sorted = intervals;
    std::sort(sorted.begin(), sorted.end());

    out->hr_mean = rate_mean;
    out->hr_std = std::sqrt(rate_sq_dev / static_cast<double>(n));
    out->sdnn_ms = std::sqrt(sum_sq_dev / static_cast<double>(n));
    // With no usable pair there is nothing to measure: 0, not a division by zero.
    out->rmssd_ms = pairs > 0 ? std::sqrt(sum_sq_diff / static_cast<double>(pairs)) : 0.0;
    out->pnn50 = pairs > 0 ? static_cast<double>(beyond_50ms) / static_cast<double>(pairs) : 0.0;
    out->ibi_p10_ms = percentile(sorted, 0.10);
    out->ibi_p90_ms = percentile(sorted, 0.90);
    out->ibi_range_ms = sorted.back() - sorted.front();

    // --- frequency bands through a Morlet CWT ---
    const std::vector<double> series = resample(intervals.data(), times.data(), n);
    if (series.size() >= kMinResampled) {
        const size_t n = fft_next_power_of_two(series.size());
        std::vector<double> re(n, 0.0), im(n, 0.0);
        for (size_t i = 0; i < series.size(); ++i) re[i] = series[i];
        fft_forward(re.data(), im.data(), n);
        const std::vector<double> base_re = re, base_im = im;

        std::vector<double> freqs(kScaleCount);
        const double ratio = std::pow(kScaleMaxHz / kScaleMinHz, 1.0 / static_cast<double>(kScaleCount - 1));
        for (size_t s = 0; s < kScaleCount; ++s) freqs[s] = kScaleMinHz * std::pow(ratio, static_cast<double>(s));

        std::vector<std::vector<double>> power(kScaleCount);
        std::vector<double> work_re(n), work_im(n);
        for (size_t s = 0; s < kScaleCount; ++s) {
            const double scale = kMorletW0 / (2.0 * kPi * freqs[s]);
            for (size_t k = 0; k < n; ++k) {
                // Angular frequency of bin k, with the bins past n/2 negative.
                const double f = (k <= n / 2 ? static_cast<double>(k)
                                             : static_cast<double>(k) - static_cast<double>(n))
                                 * kResampleHz / static_cast<double>(n);
                const double omega = 2.0 * kPi * f;
                const double arg = scale * omega - kMorletW0;
                const double psi = std::sqrt(2.0 * kPi * scale * kResampleHz) * std::pow(kPi, -0.25)
                                   * std::exp(-0.5 * arg * arg);
                work_re[k] = base_re[k] * psi;
                work_im[k] = base_im[k] * psi;
            }
            fft_inverse(work_re.data(), work_im.data(), n);
            power[s].resize(series.size());
            for (size_t i = 0; i < series.size(); ++i) {
                power[s][i] = work_re[i] * work_re[i] + work_im[i] * work_im[i];
            }
        }

        std::vector<double> lf_envelope, hf_envelope;
        double vlf_mean = 0.0, lf_mean = 0.0, hf_mean = 0.0;
        band_statistics(power, freqs, kVlfLoHz, kVlfHiHz, &vlf_mean, &out->wv_vlf_cv, nullptr);
        band_statistics(power, freqs, kLfLoHz, kLfHiHz, &lf_mean, &out->wv_lf_cv, &lf_envelope);
        band_statistics(power, freqs, kHfLoHz, kHfHiHz, &hf_mean, &out->wv_hf_cv, &hf_envelope);

        const double total = vlf_mean + lf_mean + hf_mean + kEpsilon;
        out->wv_vlf_energy = vlf_mean / total;
        out->wv_lf_energy = lf_mean / total;
        out->wv_hf_energy = hf_mean / total;

        // log(LF/HF) sample by sample: the logarithmic scale removes the heavy
        // tail that dividing by a near-zero HF produces.
        std::vector<double> ratio_log(lf_envelope.size());
        for (size_t i = 0; i < ratio_log.size(); ++i) {
            ratio_log[i] = std::log((lf_envelope[i] + kEpsilon) / (hf_envelope[i] + kEpsilon));
        }
        if (!ratio_log.empty()) {
            std::vector<double> sorted_ratio = ratio_log;
            std::sort(sorted_ratio.begin(), sorted_ratio.end());
            out->wv_lfhf_log_median = percentile(sorted_ratio, 0.5);
            double r_sum = 0.0;
            for (double v : ratio_log) r_sum += v;
            const double r_mean = r_sum / static_cast<double>(ratio_log.size());
            double r_sq = 0.0;
            for (double v : ratio_log) r_sq += (v - r_mean) * (v - r_mean);
            out->wv_lfhf_log_std = std::sqrt(r_sq / static_cast<double>(ratio_log.size()));
            double drift = 0.0;
            for (size_t i = 1; i < ratio_log.size(); ++i) drift += std::fabs(ratio_log[i] - ratio_log[i - 1]);
            out->wv_lfhf_log_drift = ratio_log.size() > 1
                ? drift / static_cast<double>(ratio_log.size() - 1) : 0.0;
        }
    }

    out->available = 1;

    if (breath_interval_ms && breath_count > 0) {
        double breath_sum = 0.0;
        for (size_t i = 0; i < breath_count; ++i) breath_sum += breath_interval_ms[i];
        const double breath_mean_ms = breath_sum / static_cast<double>(breath_count);
        out->resp_rate_mean = breath_mean_ms > 0.0 ? 60000.0 / breath_mean_ms : 0.0;
        if (breath_count > 1) {
            double breath_sq_dev = 0.0;
            for (size_t i = 0; i < breath_count; ++i) {
                const double dev = breath_interval_ms[i] - breath_mean_ms;
                breath_sq_dev += dev * dev;
            }
            out->resp_rate_std_ms = std::sqrt(breath_sq_dev / static_cast<double>(breath_count));
        }
    }
}

} // namespace essensor
