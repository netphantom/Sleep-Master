import math
from pathlib import Path

import numpy as np
import pyedflib
import pytest

import pandas as pd

from sleepstage.features import extract_epoch_features, shift_to_centred_window
from sleepstage.dataset import EXTRACTED_COLUMNS
from sleepstage.noise_injection import NoiseProfile
from sleepstage.noise_injection import calibrate_from_fixtures
from tests.synthetic_edf import write_synthetic_edf

FIXTURES_DIR = Path(__file__).resolve().parents[3] / "research" / "core-test-fixtures"
requires_fixtures = pytest.mark.skipif(
    not FIXTURES_DIR.exists(), reason=f"real-hardware fixtures not present at {FIXTURES_DIR}, see research/README.md"
)


def _write_jittered_breath_edf(path: Path, duration_s: int, ecg_fs: int, resp_fs: int) -> float:
    """Writes an EDF whose respiration channel is a breath train with
    alternating 4.0s/4.6s intervals, so the successive-difference RMSSD of
    its breath intervals is exactly 600ms. Returns that known RMSSD."""
    n_ecg = duration_s * ecg_fs
    n_resp = duration_s * resp_fs
    t_ecg = np.arange(n_ecg) / ecg_fs
    t_resp = np.arange(n_resp) / resp_fs

    ecg = np.zeros(n_ecg)
    for beat_t in np.arange(0, duration_s, 1.0):
        ecg += np.exp(-0.5 * ((t_ecg - beat_t) / 0.02) ** 2)

    breath_times = []
    now, step = 2.0, 4.0
    while now < duration_s:
        breath_times.append(now)
        now += step
        step = 4.6 if step == 4.0 else 4.0
    resp = np.zeros(n_resp)
    for breath_t in breath_times:
        resp += np.exp(-0.5 * ((t_resp - breath_t) / 0.5) ** 2)

    writer = pyedflib.EdfWriter(str(path), 2, file_type=pyedflib.FILETYPE_EDFPLUS)
    writer.setSignalHeaders(
        [
            {"label": "EKG", "dimension": "mV", "sample_frequency": ecg_fs, "physical_max": 5, "physical_min": -5, "digital_max": 32767, "digital_min": -32768, "transducer": "", "prefilter": ""},
            {"label": "Thor Res", "dimension": "mV", "sample_frequency": resp_fs, "physical_max": 5, "physical_min": -5, "digital_max": 32767, "digital_min": -32768, "transducer": "", "prefilter": ""},
        ]
    )
    writer.writeSamples([ecg, resp])
    writer.close()
    return 600.0


@pytest.fixture
def synthetic_edf(tmp_path: Path) -> Path:
    edf_path = tmp_path / "synthetic.edf"
    write_synthetic_edf(edf_path, duration_s=90, ecg_fs=256, resp_fs=32)
    return edf_path


def test_extract_epoch_features_produces_expected_columns_and_epoch_count(synthetic_edf):
    df = extract_epoch_features(synthetic_edf, epoch_seconds=30)

    # hrvAvailable is appended after the features: it is not a model input,
    # it is used to drop the epoch.
    assert list(df.columns) == ["epoch_index", *EXTRACTED_COLUMNS, "hrvAvailable"]
    assert len(df) == 3  # 90s / 30s epochs

    # ~60bpm synthetic signal should be recovered within a reasonable margin.
    assert df["heartRateBpmMean"].between(40, 90).all()


def test_extract_epoch_features_without_noise_profile_gives_clean_resp(synthetic_edf):
    df = extract_epoch_features(synthetic_edf, epoch_seconds=30, noise_profile=None)
    assert df["respRateBpmMean"].between(10, 18).all()


def test_resp_variability_is_reported_in_milliseconds_of_breath_interval(tmp_path):
    # The breath train alternates 4.0s/4.6s intervals, so its
    # successive-difference RMSSD is 600ms. The feature must land in that
    # neighbourhood: it has to be a real breath-interval RMSSD in ms (the
    # same quantity core/src/signal_processor.cpp computes), not an
    # arbitrarily scaled sample-to-sample statistic.
    edf_path = tmp_path / "jittered_breaths.edf"
    expected_rmssd_ms = _write_jittered_breath_edf(edf_path, duration_s=120, ecg_fs=256, resp_fs=32)

    df = extract_epoch_features(edf_path, epoch_seconds=30)

    values = df["respRateVariabilityMsMean"]
    assert (values > 0).all(), "a clean periodic breath signal must yield a variability estimate"
    assert values.between(expected_rmssd_ms * 0.4, expected_rmssd_ms * 2.0).all(), values.tolist()


def test_extract_epoch_features_finds_mesa_real_channel_labels(tmp_path):
    # A real mesa-commercial-use EDF labels its channels "EKG", "Thor" and
    # "Abdo" (verified on mesa-sleep-0001.edf), not the longer "Thor Res" /
    # "ABDO RES" spelling used by some other NSRR datasets. Channel lookup
    # has to accept the real ones, otherwise every MESA subject is skipped.
    edf_path = tmp_path / "mesa_labels.edf"
    write_synthetic_edf(edf_path, duration_s=60, ecg_fs=256, resp_fs=32, resp_label="Thor")

    df = extract_epoch_features(edf_path, epoch_seconds=30)

    assert len(df) == 2
    assert df["respRateBpmMean"].between(10, 18).all()


def test_movement_flags_select_the_event_range_for_moved_epochs(tmp_path):
    # Movement presence comes from MESA actigraphy, magnitude from the
    # real-hardware ranges: a flagged epoch must land in the event range and
    # an unflagged one in the quiet range, otherwise the feature carries no
    # movement information at all (it once was a constant).
    edf_path = tmp_path / "movement.edf"
    write_synthetic_edf(edf_path, duration_s=60, ecg_fs=256, resp_fs=32)
    profile = NoiseProfile(
        resp_rate_std_bpm=1.0, resp_variability_inflation_ms=300.0,
        movement_quiet_range=(0.0, 1.0), movement_event_range=(50.0, 60.0), reliable_dropout_rate=0.0,
    )

    df = extract_epoch_features(
        edf_path, epoch_seconds=30, noise_profile=profile,
        movement_flags=[False, True], rng=np.random.default_rng(5),
    )

    assert df.loc[0, "movementIntensityPeak"] <= 1.0
    assert df.loc[1, "movementIntensityPeak"] >= 50.0


def test_epoch_is_aggregated_from_six_sub_windows_like_the_device(tmp_path):
    # The device polls the core every 5s over a trailing 12s window and
    # averages ~6 of those into one epoch row (SleepEpochFeatureAggregator),
    # so subSampleCount is the number of polls, not a hard-coded 6, and the
    # reliability fractions can only be multiples of 1/polls.
    edf_path = tmp_path / "clean.edf"
    write_synthetic_edf(edf_path, duration_s=90, ecg_fs=256, resp_fs=32)

    df = extract_epoch_features(edf_path, epoch_seconds=30)

    assert (df["subSampleCount"] == 6).all()
    fractions = df["heartRateReliableFraction"]
    assert ((fractions * 6).round() == (fractions * 6)).all(), fractions.tolist()
    assert (fractions > 0.0).all(), "a clean 60bpm signal must be reliable"


def test_movement_makes_the_epoch_unreliable_with_zero_means(tmp_path):
    # core/src/signal_processor.cpp gates reliability on "quiet": during a
    # movement window no poll is reliable, and the aggregator then reports
    # 0.0 means with a 0.0 fraction. That joint state (0 bpm, 0 fraction) is
    # what the device emits and what the model must have seen in training.
    edf_path = tmp_path / "moved.edf"
    write_synthetic_edf(edf_path, duration_s=60, ecg_fs=256, resp_fs=32)

    df = extract_epoch_features(edf_path, epoch_seconds=30, movement_flags=[False, True])

    assert df.loc[1, "heartRateReliableFraction"] == 0.0
    assert df.loc[1, "heartRateBpmMean"] == 0.0
    assert df.loc[1, "heartRateVariabilityMsMean"] == 0.0
    assert df.loc[1, "respRateReliableFraction"] == 0.0
    assert df.loc[1, "respRateBpmMean"] == 0.0
    assert df.loc[0, "heartRateBpmMean"] > 0.0


@requires_fixtures
def test_calibrated_noise_keeps_epoch_means_physiological(tmp_path):
    # End to end with the real calibrated profile: per-poll noise is coarse,
    # but the epoch feature is the mean of six polls, so a clean 14/min
    # recording must still read as a plausible 14/min epoch and its
    # variability must stay under the device's observed ceiling (~2500ms).
    edf_path = tmp_path / "noisy.edf"
    write_synthetic_edf(edf_path, duration_s=300, ecg_fs=256, resp_fs=32)
    profile = calibrate_from_fixtures(FIXTURES_DIR)

    df = extract_epoch_features(
        edf_path, epoch_seconds=30, noise_profile=profile, rng=np.random.default_rng(4)
    )

    rates = df.loc[df["respRateBpmMean"] > 0.0, "respRateBpmMean"]
    assert not rates.empty
    assert rates.between(10.0, 19.0).all(), rates.tolist()
    variabilities = df.loc[df["respRateVariabilityMsMean"] > 0.0, "respRateVariabilityMsMean"]
    assert (variabilities < 2500.0).all(), variabilities.tolist()


def test_extract_epoch_features_fills_the_hrv_columns(tmp_path):
    # 10 minutes of recording: enough for the middle epochs to have a full
    # 270s HRV window.
    edf_path = tmp_path / "long.edf"
    write_synthetic_edf(edf_path, duration_s=600, ecg_fs=256, resp_fs=32)

    df = extract_epoch_features(edf_path, epoch_seconds=30)

    assert list(df.columns) == ["epoch_index", *EXTRACTED_COLUMNS, "hrvAvailable"]
    late = df[df["epoch_index"] >= 9]
    assert (late["hrvAvailable"] == 1.0).all(), "after 9 epochs the window is full"
    assert late["hrvHrMean"].between(50, 70).all(), "the synthetic signal is at 60 bpm"
    assert (df.loc[df["epoch_index"] < 4, "hrvAvailable"] == 0.0).all(), "the first epochs have no window"
    assert df[[*EXTRACTED_COLUMNS]].notna().all().all()


def test_shift_to_centred_window_moves_hrv_back_four_epochs():
    df = pd.DataFrame({
        "epoch_index": range(10),
        "heartRateBpmMean": [60.0] * 10,
        "hrvHrMean": [float(i) for i in range(10)],
        "hrvAvailable": [1.0] * 10,
    })

    shifted = shift_to_centred_window(df)

    assert len(shifted) == 10, "every epoch is kept"
    assert shifted.loc[6:, "hrvHrMean"].isna().all(), "the last 4 epochs have no centred version"
    assert shifted.loc[0, "hrvHrMean"] == 4.0, "epoch 0 takes the window that ends at epoch 4"
    assert shifted.loc[0, "heartRateBpmMean"] == 60.0, "the non-HRV columns do not shift"


def test_detect_heart_poll_finds_the_beats_of_a_regular_signal():
    from sleepstage.features import HEART_BAND_HZ, _bandpass, detect_heart_poll

    fs = 250.0
    t = np.arange(int(40 * fs)) / fs
    raw = sum(np.exp(-0.5 * ((t - beat) / 0.15) ** 2) for beat in np.arange(0.0, 40.0, 1.0))
    filtered = _bandpass(raw, fs, HEART_BAND_HZ)
    window = filtered[int(20 * fs) : int(32 * fs)]

    poll = detect_heart_poll(window, fs, 20.0)

    assert poll.found
    assert poll.bpm == pytest.approx(60.0, abs=3.0)
    assert len(poll.peak_times_s) >= 8
    assert all(20.0 <= p <= 32.0 for p in poll.peak_times_s), "absolute times, not relative to the window"


def test_detect_heart_poll_of_a_flat_window_finds_nothing():
    from sleepstage.features import detect_heart_poll

    poll = detect_heart_poll(np.zeros(3000), 250.0, 0.0)
    assert not poll.found
    assert poll.peak_times_s == []


def _regular_heart_window() -> tuple[np.ndarray, float]:
    from sleepstage.features import HEART_BAND_HZ, _bandpass

    fs = 250.0
    t = np.arange(int(40 * fs)) / fs
    raw = sum(np.exp(-0.5 * ((t - beat) / 0.15) ** 2) for beat in np.arange(0.0, 40.0, 1.0))
    return _bandpass(raw, fs, HEART_BAND_HZ)[int(20 * fs) : int(32 * fs)], fs


def test_detect_heart_poll_defaults_to_the_device_detector(monkeypatch):
    # The device uses the greedy detector for the heart series (the DP one was
    # tried and removed on 22 October 2026): the default must be the same, or
    # training and production diverge.
    from sleepstage import beat_detector_ffi, features

    calls = []
    monkeypatch.setattr(beat_detector_ffi, "tracked_peaks", lambda *a, **k: calls.append("tracked") or [1.0])
    monkeypatch.setattr(beat_detector_ffi, "peaks", lambda *a, **k: calls.append("peaks") or [1.0])
    window, fs = _regular_heart_window()

    poll = features.detect_heart_poll(window, fs, 20.0)

    assert calls == ["peaks"]
    assert poll.peak_times_s == [21.0]


def test_detect_heart_poll_can_use_the_tracked_detector(monkeypatch):
    from sleepstage import beat_detector_ffi, features

    calls = []
    monkeypatch.setattr(beat_detector_ffi, "tracked_peaks", lambda *a, **k: calls.append("tracked") or [1.0])
    monkeypatch.setattr(beat_detector_ffi, "peaks", lambda *a, **k: calls.append("peaks") or [1.0])
    window, fs = _regular_heart_window()

    features.detect_heart_poll(window, fs, 20.0, detector="tracked")

    assert calls == ["tracked"]


def test_detect_heart_poll_passes_the_parameters_to_the_tracked_detector(monkeypatch):
    from sleepstage import beat_detector_ffi, features

    seen = []
    monkeypatch.setattr(beat_detector_ffi, "tracked_peaks", lambda *a, params=None: seen.append(params) or [])
    window, fs = _regular_heart_window()
    params = beat_detector_ffi.TrackedPeakParams(0.15, 8.0, 2.0)

    features.detect_heart_poll(window, fs, 20.0, detector="tracked", params=params)

    assert seen == [params]


def test_detect_heart_poll_rejects_an_unknown_detector():
    from sleepstage.features import detect_heart_poll

    window, fs = _regular_heart_window()
    with pytest.raises(ValueError):
        detect_heart_poll(window, fs, 0.0, detector="greedy")


def test_append_new_peaks_drops_the_ones_not_newer_than_the_last():
    from sleepstage.features import append_new_peaks

    # The 12 s sub-windows overlap: the same peak arrives several times.
    peaks = [1.0, 2.0]
    append_new_peaks(peaks, [1.5, 2.0, 2.01, 3.0])
    assert peaks == [1.0, 2.0, 2.01, 3.0]
    empty: list[float] = []
    append_new_peaks(empty, [0.5])
    assert empty == [0.5]
