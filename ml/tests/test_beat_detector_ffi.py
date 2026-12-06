import math
from pathlib import Path

import pytest

from sleepstage import beat_detector_ffi

FS = 500.0

FIXTURES_DIR = Path(__file__).resolve().parents[3] / "research" / "core-test-fixtures"
requires_fixtures = pytest.mark.skipif(
    not FIXTURES_DIR.exists(), reason=f"real-hardware fixtures not present at {FIXTURES_DIR}, see research/README.md"
)


def pulses_at(peak_times_ms: list[float], duration_ms: float, sigma_ms: float = 15.0) -> list[float]:
    n = int(duration_ms / 1000.0 * FS)
    samples = [0.0] * n
    for i in range(n):
        t_ms = i / FS * 1000.0
        v = 0.0
        for peak_ms in peak_times_ms:
            d = (t_ms - peak_ms) / sigma_ms
            v += math.exp(-0.5 * d * d)
        samples[i] = v
    return samples


def test_known_irregular_spacing_matches_hand_computed_rmssd():
    # Same fixture as core/test/test_beat_detector.cpp's
    # KnownIrregularSpacingMatchesHandComputedRmssd: intervals
    # 800/800/900/800/800ms -> RMSSD = sqrt(5000) ~= 70.71ms.
    peaks_ms = [400, 1200, 2000, 2900, 3700, 4500]
    samples = pulses_at(peaks_ms, 5000.0)

    found, variability_ms, beat_count = beat_detector_ffi.analyze(samples, FS, 0.35, 1.3)

    assert found is True
    assert beat_count == 6
    assert abs(variability_ms - 70.71) < 5.0


def test_flat_signal_not_found():
    samples = [0.0] * int(12.0 * FS)
    found, variability_ms, beat_count = beat_detector_ffi.analyze(samples, FS, 0.35, 1.3)
    assert found is False
    assert variability_ms == 0.0


@requires_fixtures
def test_core_session_on_quiet_fixture_matches_cpp_integration_expectations():
    # Same fixture and bounds as
    # core/test/test_signal_processor_integration.cpp's
    # QuietCaptureMatchesFlashlightReference: a real capture
    # cross-checked against an independent flashlight-PPG reading
    # (59-63 bpm), no movement. Feeding it through the C API from
    # Python must reproduce the C++ result, otherwise the training
    # pipeline is not using the production algorithm after all.
    session = beat_detector_ffi.CoreSession()
    for timestamp_ms, payload in beat_detector_ffi.read_payload_csv(FIXTURES_DIR / "quiet_59_63bpm.csv"):
        assert session.feed(payload, timestamp_ms) == 0
    reading = session.reading()

    assert reading.heart_rate_reliable is True
    assert 50.0 <= reading.heart_rate_bpm <= 70.0
    assert reading.movement_active is False
    assert 0.0 < reading.heart_rate_variability_ms < 250.0


@requires_fixtures
def test_core_session_reports_movement_intensity_during_posture_change():
    # apnea_4_positions.csv's transition to "right side" at 86-103s,
    # same window and assertions as the C++
    # MovementDuringPositionChangeHasNonzeroIntensity test.
    session = beat_detector_ffi.CoreSession()
    for timestamp_ms, payload in beat_detector_ffi.read_payload_csv(FIXTURES_DIR / "apnea_4_positions.csv"):
        if timestamp_ms > 95000:
            break
        session.feed(payload, timestamp_ms)
    reading = session.reading()

    assert reading.movement_active is True
    assert reading.movement_intensity > 0.0


# `math` and `pulses_at` are already in this file from the tests above; no numpy needed.
def test_peaks_returns_the_times_of_the_detected_beats():
    # The same fixture as test_known_irregular_spacing_matches_hand_computed_rmssd:
    # impulsi a 400/1200/2000/2900/3700/4500 ms.
    peaks_ms = [400, 1200, 2000, 2900, 3700, 4500]
    samples = pulses_at(peaks_ms, 5000.0)

    times = beat_detector_ffi.peaks(samples, FS, 0.35, 1.3)

    assert len(times) == 6
    for found, expected in zip(times, peaks_ms):
        assert abs(found - expected / 1000.0) < 0.01


def test_peaks_agrees_with_the_beat_count_analyze_reports():
    peaks_ms = [400, 1200, 2000, 2900, 3700, 4500]
    samples = pulses_at(peaks_ms, 5000.0)

    _, _, beat_count = beat_detector_ffi.analyze(samples, FS, 0.35, 1.3)

    assert len(beat_detector_ffi.peaks(samples, FS, 0.35, 1.3)) == beat_count


def test_hrv_analyze_returns_the_feature_dictionary():
    # Constant 1000ms intervals for 270s: no variability.
    intervals = [1000.0] * 270
    times = [float(i + 1) for i in range(270)]

    features = beat_detector_ffi.hrv_analyze(intervals, times, [4000.0, 4000.0])

    assert features["hrvAvailable"] == 1.0
    assert abs(features["hrvHrMean"] - 60.0) < 0.01
    assert features["hrvRmssdMs"] < 1e-6
    assert abs(features["hrvRespRateMean"] - 15.0) < 0.2
    assert all(math.isfinite(v) for v in features.values())


def test_hrv_analyze_marks_a_short_window_unavailable():
    features = beat_detector_ffi.hrv_analyze([1000.0, 1000.0], [1.0, 2.0], [])

    assert features["hrvAvailable"] == 0.0
    assert features["hrvHrMean"] == 0.0


def test_hrv_analyze_is_deterministic_on_the_same_series():
    # Parity between training and production comes from there being a single
    # implementation; what this test guards is how the arguments are passed,
    # the only place where the two callers can diverge (order, units,
    # lengths).
    intervals = [1000.0 + 40.0 * math.sin(i / 7.0) for i in range(270)]
    times = [float(i + 1) for i in range(270)]
    breaths = [4000.0, 4200.0, 3900.0]

    first = beat_detector_ffi.hrv_analyze(intervals, times, breaths)
    second = beat_detector_ffi.hrv_analyze(list(intervals), list(times), list(breaths))

    assert first == second
    assert first["hrvAvailable"] == 1.0
    assert first["hrvRmssdMs"] > 0.0


def test_mark_valid_intervals_matches_the_hand_computed_case():
    # The same case as core/test/test_interval_cleaner.cpp: two 500 ms
    # intervals (an extra beat) in a 1000 ms series.
    intervals = [1000.0] * 5 + [500.0, 500.0] + [1000.0] * 5
    valid = beat_detector_ffi.mark_valid_intervals(intervals)
    assert valid == [i not in (5, 6) for i in range(12)]


def test_mark_valid_intervals_takes_the_deviation_as_a_parameter():
    intervals = [1000.0] * 30
    intervals[10] = 1150.0  # +15%
    assert beat_detector_ffi.mark_valid_intervals(intervals, max_deviation=0.10)[10] is False
    assert beat_detector_ffi.mark_valid_intervals(intervals, max_deviation=0.20)[10] is True


def test_the_cleaning_defaults_are_the_cores():
    assert beat_detector_ffi.INTERVAL_CLEAN_NEIGHBOURS == 11
    assert beat_detector_ffi.INTERVAL_CLEAN_MAX_DEVIATION == pytest.approx(0.20)


def test_mark_valid_intervals_of_nothing_is_empty():
    assert beat_detector_ffi.mark_valid_intervals([]) == []


def pulses_with_amplitude(peaks: list[tuple[float, float]], duration_ms: float, sigma_ms: float = 15.0) -> list[float]:
    n = int(duration_ms / 1000.0 * FS)
    samples = [0.0] * n
    for i in range(n):
        t_ms = i / FS * 1000.0
        samples[i] = sum(a * math.exp(-0.5 * ((t_ms - p) / sigma_ms) ** 2) for p, a in peaks)
    return samples


def test_tracked_peaks_finds_the_beats_of_a_regular_signal():
    peaks_ms = [400, 1200, 2000, 2800, 3600, 4400]
    times = beat_detector_ffi.tracked_peaks(pulses_at(peaks_ms, 5000.0), FS, 0.35, 1.3, 0.8)

    assert len(times) == 6
    for found, expected in zip(times, peaks_ms):
        assert abs(found - expected / 1000.0) < 0.01


def test_tracked_peak_defaults_are_the_cores():
    assert beat_detector_ffi.TRACKED_PEAK_DEFAULTS == beat_detector_ffi.TrackedPeakParams(0.35, 16.0, 0.5)


def test_tracked_peaks_with_explicit_defaults_matches_none():
    samples = pulses_at([400, 1200, 2000, 2800, 3600, 4400], 5000.0)
    explicit = beat_detector_ffi.tracked_peaks(samples, FS, 0.35, 1.3, 0.8, beat_detector_ffi.TRACKED_PEAK_DEFAULTS)
    assert explicit == beat_detector_ffi.tracked_peaks(samples, FS, 0.35, 1.3, 0.8)


def test_tracked_peaks_takes_the_parameters():
    # The beat at 2000 ms is weak (0.4): with the default candidate threshold
    # it stays in, with 0.95 it is left out.
    samples = pulses_with_amplitude([(400, 1.0), (1200, 1.0), (2000, 0.4), (2800, 1.0), (3600, 1.0)], 4000.0)
    default = beat_detector_ffi.tracked_peaks(samples, FS, 0.35, 1.3, 0.8)
    strict = beat_detector_ffi.tracked_peaks(
        samples, FS, 0.35, 1.3, 0.8, beat_detector_ffi.TrackedPeakParams(0.95, 4.0, 1.0)
    )
    assert len(default) == 5
    assert len(strict) == 4


def test_tracked_peaks_fills_a_fast_twelve_second_window():
    peaks_ms = [200.0 + 350.0 * i for i in range(34)]
    times = beat_detector_ffi.tracked_peaks(pulses_at(peaks_ms, 12000.0), FS, 0.35, 1.3, 0.35)
    assert len(times) == 34
