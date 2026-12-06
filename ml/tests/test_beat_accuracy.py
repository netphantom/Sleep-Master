import numpy as np
import pytest

from sleepstage import beat_accuracy
from sleepstage.beat_accuracy import (
    Alignment,
    HeartSegment,
    align,
    detect_heart_beats,
    measure_segment,
    paired_gate,
    reference_r_peaks,
    windowed_rmssd_ms,
)
from sleepstage.beat_detector_ffi import TrackedPeakParams
from sleepstage.features import HEART_BAND_HZ, _bandpass


def synthetic_detection():
    """500 reference beats every 0.8 s; the detector sits 0.2 s after the R
    peak, misses one in ten and invents 25 halfway between two beats."""
    reference = np.arange(500) * 0.8 + 5.0
    detected = []
    for i, r in enumerate(reference):
        if i % 10 != 0:
            detected.append(r + 0.2)
        if i % 20 == 5:
            detected.append(r + 0.2 + 0.4)
    return reference, np.array(detected)


def test_align_recovers_the_offset_ppv_and_sensitivity():
    reference, detected = synthetic_detection()
    assert len(detected) == 475  # 450 giusti + 25 inventati
    result = align(detected, reference)
    assert result.offset_s == pytest.approx(-0.2, abs=0.01), "riferimento - rilevato"
    assert result.ppv == pytest.approx(450 / 475, abs=1e-9)
    assert result.sensitivity == pytest.approx(450 / 500, abs=1e-9)
    assert result.jitter_s < 0.01


def test_align_holds_a_lag_longer_than_half_the_rr_interval():
    # The detector can lock onto a phase far from the R wave (MESA 0084: 480 ms
    # after it, with an RR of 934 ms). Assigning every peak to the nearest R
    # wave puts the peaks with a short RR on the next wave, with an error that
    # varies with the RR: a perfect detector came out at 18%.
    rng = np.random.default_rng(84)
    reference = 5.0 + np.cumsum(rng.uniform(0.88, 0.98, 500))
    detected = reference + 0.48

    result = align(detected, reference)

    assert result.offset_s == pytest.approx(-0.48, abs=0.01)
    assert result.sensitivity == pytest.approx(1.0, abs=0.01)
    assert result.ppv == pytest.approx(1.0, abs=0.01)


def test_align_of_nothing_is_all_zero():
    assert align(np.array([]), np.arange(10.0)) == Alignment(0.0, 0.0, 0.0, 0.0)
    assert align(np.array([1.0]), np.array([])) == Alignment(0.0, 0.0, 0.0, 0.0)


def test_align_of_a_single_reference_beat():
    result = align(np.array([1.0]), np.array([1.0]))
    assert result.ppv == 1.0
    assert result.sensitivity == 1.0


def test_align_counts_only_one_detection_per_reference_beat_as_right():
    # Two peaks on the same beat (at -0.10 and -0.12 s from the R wave): one is
    # right, the other is a duplicate and must not raise the PPV.
    reference = np.arange(200) * 0.9 + 5.0
    detected = np.sort(np.concatenate([reference - 0.10, reference - 0.12]))

    result = align(detected, reference)

    assert result.sensitivity == pytest.approx(1.0)
    assert result.ppv == pytest.approx(0.5)


def test_gate_deviations_always_include_the_production_one():
    from sleepstage.beat_accuracy import deviations_to_measure
    from sleepstage.beat_detector_ffi import INTERVAL_CLEAN_MAX_DEVIATION

    assert deviations_to_measure([0.15, 0.25], with_gate=True) == [0.15, 0.25, INTERVAL_CLEAN_MAX_DEVIATION]
    assert deviations_to_measure([0.15, 0.25], with_gate=False) == [0.15, 0.25]
    assert deviations_to_measure([INTERVAL_CLEAN_MAX_DEVIATION], with_gate=True) == [INTERVAL_CLEAN_MAX_DEVIATION]


def alternating(n):
    intervals = np.array([1000.0 if i % 2 == 0 else 900.0 for i in range(n)])
    return np.cumsum(intervals) / 1000.0, intervals


def test_windowed_rmssd_of_an_alternating_series_is_100ms():
    times, intervals = alternating(600)
    valid = np.ones(len(intervals), bool)
    assert windowed_rmssd_ms(times, intervals, valid, duration_s=float(times[-1])) == pytest.approx(100.0, abs=0.5)


def test_windowed_rmssd_skips_pairs_touching_an_invalid_interval():
    times, intervals = alternating(600)
    intervals[200] = 2000.0
    valid = np.ones(len(intervals), bool)
    valid[200] = False
    cleaned = windowed_rmssd_ms(times, intervals, valid, duration_s=float(times[-1]))
    assert cleaned == pytest.approx(100.0, abs=0.5)
    raw = windowed_rmssd_ms(times, intervals, np.ones(len(intervals), bool), duration_s=float(times[-1]))
    assert raw > cleaned, "without the mask the artefact inflates the RMSSD"


def test_windowed_rmssd_without_a_full_window_is_nan():
    times, intervals = alternating(40)
    assert np.isnan(windowed_rmssd_ms(times, intervals, np.ones(40, bool), duration_s=float(times[-1])))


def test_reference_r_peaks_finds_a_regular_ecg():
    fs = 256.0
    t = np.arange(int(60 * fs)) / fs
    ecg = np.zeros_like(t)
    for beat in np.arange(0.5, 60.0, 0.8):
        ecg += np.exp(-0.5 * ((t - beat) / 0.01) ** 2)
    peaks = reference_r_peaks(ecg, fs)
    assert len(peaks) == pytest.approx(75, abs=2)
    assert np.median(np.diff(peaks)) == pytest.approx(0.8, abs=0.01)


def test_detect_heart_beats_on_a_regular_signal_matches_the_beat_rate():
    fs = 250.0
    t = np.arange(int(60 * fs)) / fs
    raw = sum(np.exp(-0.5 * ((t - beat) / 0.15) ** 2) for beat in np.arange(0.0, 60.0, 1.0))
    beats = detect_heart_beats(_bandpass(raw, fs, HEART_BAND_HZ), fs)
    assert len(beats) >= 45
    assert np.median(np.diff(beats)) == pytest.approx(1.0, abs=0.05)
    assert np.all(np.diff(beats) > 0), "strettamente crescenti"


def test_windowed_rmssd_skips_the_pair_across_a_dropped_interval():
    # _intervals_in_band drops out-of-band intervals (a missed
    # beat), so the two on either side are adjacent in the array but three
    # beats apart. A 1000 ms series with 1100 and 900 either side of the gap:
    # only 1000->1100 and 900->1000 are true differences (sum of squares 20000).
    intervals, times, t = [], [], 0.0
    for i in range(300):
        interval = 1100.0 if i == 99 else 900.0 if i == 101 else 1000.0
        t += interval / 1000.0
        if i == 100:
            continue
        intervals.append(interval)
        times.append(t)
    intervals, times = np.array(intervals), np.array(times)
    valid = np.ones(len(intervals), bool)
    result = windowed_rmssd_ms(times, intervals, valid, duration_s=float(times[-1]), window_s=270.0)
    # With a 299 s duration the only window is (0, 270], and it holds the gap (at ~100 s).
    in_window = times <= 270.0
    pairs = in_window.sum() - 1 - 1  # n-1 pairs, minus the one across the gap
    assert result == pytest.approx(np.sqrt(20000.0 / pairs), abs=0.05)


def _run(**subjects: tuple[float, float, float]) -> dict[str, dict]:
    """A reduced beat_accuracy run: subject -> (ppv, sensitivity, RMSSD error at 0.2)."""
    return {
        name: {"ppv": ppv, "sensitivity": sens, "by_max_deviation": {"0.2": {"rmssd_error_ms": error}}}
        for name, (ppv, sens, error) in subjects.items()
    }


def test_paired_gate_passes_on_a_clear_gain():
    baseline = _run(a=(0.80, 0.70, 10.0), b=(0.90, 0.80, 8.0), c=(0.60, 0.50, 20.0))
    candidate = _run(a=(0.79, 0.80, 9.0), b=(0.89, 0.90, 7.0), c=(0.59, 0.60, 19.0))

    gate = paired_gate(baseline, candidate, 0.2)

    assert gate["subjects"] == 3
    assert gate["sensitivity_gain"] == pytest.approx(0.10)
    assert gate["ppv_change"] == pytest.approx(-0.01)
    assert gate["rmssd_error_change_ms"] == pytest.approx(-1.0)
    assert gate["passed"] is True


def test_paired_gate_passes_exactly_at_the_thresholds():
    gate = paired_gate(_run(a=(0.80, 0.70, 10.0)), _run(a=(0.78, 0.78, 10.0)), 0.2)
    assert gate["passed"] is True


def test_paired_gate_fails_on_a_ppv_loss():
    gate = paired_gate(_run(a=(0.80, 0.70, 10.0)), _run(a=(0.75, 0.80, 9.0)), 0.2)
    assert gate["passed"] is False


def test_paired_gate_fails_when_rmssd_error_grows():
    gate = paired_gate(_run(a=(0.80, 0.70, 10.0)), _run(a=(0.80, 0.80, 10.5)), 0.2)
    assert gate["passed"] is False


def test_paired_gate_fails_on_a_small_sensitivity_gain():
    gate = paired_gate(_run(a=(0.80, 0.70, 10.0)), _run(a=(0.80, 0.75, 9.0)), 0.2)
    assert gate["passed"] is False


def test_paired_gate_uses_only_subjects_in_both_runs_and_skips_nan():
    baseline = _run(a=(0.80, 0.70, 10.0), b=(0.80, 0.70, float("nan")), c=(0.80, 0.70, 10.0))
    candidate = _run(a=(0.80, 0.80, 9.0), b=(0.80, 0.80, 9.0), c=(0.80, 0.90, 9.0), d=(0.1, 0.1, 99.0))

    gate = paired_gate(baseline, candidate, 0.2)

    assert gate["subjects"] == 3, "d is not in the baseline"
    assert gate["sensitivity_gain"] == pytest.approx(0.10)
    assert gate["rmssd_error_change_ms"] == pytest.approx(-1.0), "b has a NaN error and is left out of this median"


def test_paired_gate_of_no_common_subject_does_not_pass():
    gate = paired_gate(_run(a=(0.8, 0.7, 10.0)), _run(b=(0.8, 0.9, 9.0)), 0.2)
    assert gate["subjects"] == 0
    assert gate["passed"] is False
    assert np.isnan(gate["sensitivity_gain"])


def test_detect_heart_beats_selects_the_detector(monkeypatch):
    seen = []

    def fake_poll(window, fs, start_s, detector="peaks", params=None):
        seen.append((detector, params))
        return beat_accuracy.HeartPoll(bpm=60.0, found=False, peak_times_s=[])

    monkeypatch.setattr(beat_accuracy, "detect_heart_poll", fake_poll)
    params = TrackedPeakParams(0.15, 8.0, 2.0)

    detect_heart_beats(np.zeros(2500), 250.0, detector="peaks", params=params)

    assert seen and all(call == ("peaks", params) for call in seen)


def test_detect_heart_beats_defaults_to_the_device_detector(monkeypatch):
    seen = []

    def fake_poll(window, fs, start_s, detector=None, params=None):
        seen.append(detector)
        return beat_accuracy.HeartPoll(bpm=60.0, found=False, peak_times_s=[])

    monkeypatch.setattr(beat_accuracy, "detect_heart_poll", fake_poll)

    detect_heart_beats(np.zeros(2500), 250.0)

    assert seen and set(seen) == {"peaks"}


def test_measure_segment_records_the_same_metrics_as_before():
    fs = 250.0
    beats = np.arange(1.0, 600.0, 1.0)
    t = np.arange(int(600 * fs)) / fs
    raw = np.zeros_like(t)
    for beat in beats:
        raw += np.exp(-0.5 * ((t - beat) / 0.15) ** 2)
    segment = HeartSegment(filtered=_bandpass(raw, fs, HEART_BAND_HZ), fs=fs, reference=beats)

    result = measure_segment(segment, [0.2])

    assert result["ppv"] > 0.9
    assert result["sensitivity"] > 0.9
    assert set(result["by_max_deviation"]) == {"0.2"}
