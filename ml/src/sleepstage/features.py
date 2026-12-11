"""Extracts SleepEpochFeature-shaped rows from one MESA (or
MESA-compatible) EDF recording.

The aim is not "some features per 30s epoch" but the *same* features the
device emits, computed the same way, so a model trained here meets the
distribution it will see in production:

- the core recomputes over a trailing 12s window every 5s
  (core/src/signal_processor.cpp kWindowSeconds / kRecomputeIntervalMs),
  so one 30s epoch is six overlapping sub-windows, not one long window;
- a sub-window counts as reliable only when the periodicity estimate
  clears kMinConfidenceForReliable AND the movement gate says quiet;
- SleepEpochFeatureAggregator then averages bpm/variability over the
  reliable sub-windows only (0.0 when none is), excludes the core's
  0.0 "not available" variability sentinel from those means, takes the
  max of movement intensity over all sub-windows, and records how many
  sub-windows the epoch actually had.

Heart-band filtering uses the same 0.8-3.0 Hz band as
core/src/biquad.cpp's make_heart_band_filter() (band edges replicated,
not the exact biquad coefficients -- those were tuned for 500Hz
channel-A data; MESA's ECG sample rate differs, so the filter is
redesigned for it via scipy at the same band edges). Respiration uses
the matching 0.12-0.6 Hz band.
"""

from collections.abc import Sequence
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np
import pandas as pd
import pyedflib
from scipy import signal

from sleepstage import beat_detector_ffi
from sleepstage.dataset import EXTRACTED_COLUMNS, HRV_COLUMNS, HRV_PRESENT_COLUMN
from sleepstage.noise_injection import NoiseProfile, apply_noise

HEART_BAND_HZ = (0.8, 3.0)
RESP_BAND_HZ = (0.12, 0.6)
_CORE = beat_detector_ffi.CORE_CONFIG
# ~46-171 bpm. NOT the core's band (heart_min/max_lag_s, 0.35-1.3 s): these
# are 0.3509-1.3043 s. Aligning them changes the training features, so it
# waits for the signal-chain work and a retrain (S06 in the audit).
HEART_MIN_INTERVAL_S = 60.0 / 171.0
HEART_MAX_INTERVAL_S = 60.0 / 46.0
# The core's breath band (~7-36 breaths/min), so the breath-interval
# variability here is the same quantity the device reports.
RESP_MIN_INTERVAL_S = _CORE.resp_min_lag_s
RESP_MAX_INTERVAL_S = _CORE.resp_max_lag_s
# The core's analysis window, recompute cadence and reliability threshold.
SUB_WINDOW_SECONDS = _CORE.window_seconds
POLL_INTERVAL_SECONDS = _CORE.recompute_interval_ms / 1000.0
MIN_CONFIDENCE_FOR_RELIABLE = _CORE.min_confidence_for_reliable
# The core's HRV window: 9 epochs of 30s. A trailing window of 9 epochs is,
# by construction, centred on the epoch 4 positions earlier, which is what
# shift_to_centred_window() exploits.
HRV_WINDOW_SECONDS = _CORE.hrv_window_seconds
HRV_WINDOW_CENTRE_OFFSET_EPOCHS = int(round(HRV_WINDOW_SECONDS / _CORE.epoch_seconds) - 1) // 2
# Channel-label candidates, matched as case-insensitive substrings in order.
# Real mesa-commercial-use EDFs label them "EKG", "Thor" and "Abdo" (verified
# on mesa-sleep-0001.edf, 27 channels); the longer "THOR RES"/"ABDO RES"
# spellings of other NSRR datasets still match the short candidates as
# substrings, so one list covers both. Thorax is preferred over abdomen
# because it is the belt the device's piezo mat is closest to in spirit.
ECG_CHANNELS = ["EKG", "ECG"]
RESP_EFFORT_CHANNELS = ["THOR", "ABDO"]


def _bandpass(sig: np.ndarray, fs: float, band_hz: tuple[float, float]) -> np.ndarray:
    sos = signal.butter(4, band_hz, btype="bandpass", fs=fs, output="sos")
    return signal.sosfiltfilt(sos, sig)


def _find_channel(reader: pyedflib.EdfReader, candidates: list[str]) -> int:
    labels = [reader.getLabel(i).strip().upper() for i in range(reader.signals_in_file)]
    for candidate in candidates:
        for i, label in enumerate(labels):
            if candidate.upper() in label:
                return i
    raise ValueError(f"none of {candidates} found in channel labels {labels}")


def _periodicity(sig: np.ndarray, fs: float, min_interval_s: float, max_interval_s: float) -> tuple[float, float]:
    """(bpm, confidence), computed the way core/src/periodicity_estimator.cpp
    does: autocorrelation normalized by the zero-lag energy, and the highest
    *local* maximum rather than a plain argmax, so the estimate cannot latch
    onto the edge of the search band where there is no real peak."""
    if len(sig) < 4:
        return 0.0, 0.0
    x = np.asarray(sig, dtype=np.float64) - float(np.mean(sig))
    zero_lag = float(np.dot(x, x))
    if zero_lag <= 1e-12:
        return 0.0, 0.0

    min_lag = max(1, int(min_interval_s * fs))
    max_lag = min(len(x) - 1, int(max_interval_s * fs))
    if max_lag - min_lag < 2:
        return 0.0, 0.0

    full = signal.correlate(x, x, mode="full", method="fft")
    autocorr = full[len(x) - 1 + min_lag : len(x) + max_lag] / zero_lag
    interior = autocorr[1:-1]
    local_max = (interior > autocorr[:-2]) & (interior >= autocorr[2:])
    if not local_max.any():
        return 0.0, 0.0
    best = int(np.argmax(np.where(local_max, interior, -np.inf)))
    best_lag = min_lag + 1 + best
    return 60.0 / (best_lag / fs), float(interior[best])


def _variability_ms(window: np.ndarray, fs: float, min_interval_s: float, max_interval_s: float, bpm: float) -> float:
    """RMSSD-like interval variability from the core's own BeatDetector, seeded
    with the period the estimator found: the seed is what lets it reject
    same-cycle secondary maxima, and it doubles as a noise gate
    (core/src/signal_processor.cpp's heart_beat_est/resp_beat_est). 0.0 is the
    core's "not available" sentinel, not a measurement."""
    if bpm <= 0.0:
        return 0.0
    found, variability_ms, _ = beat_detector_ffi.analyze(
        window.tolist(), fs, min_interval_s, max_interval_s, 60.0 / bpm
    )
    return float(variability_ms) if found else 0.0


def _intervals_in_band(peak_times_s: list[float], min_interval_s: float, max_interval_s: float):
    """Intervals between consecutive peaks, in ms, with the instant closing
    each one. Drops the out-of-band ones exactly as BeatIntervalBuffer does in
    the core: an out-of-band interval is a missed or spurious peak, not a
    measurement."""
    intervals_ms: list[float] = []
    times_s: list[float] = []
    for previous, current in zip(peak_times_s, peak_times_s[1:]):
        interval_s = current - previous
        if min_interval_s < interval_s < max_interval_s:
            intervals_ms.append(interval_s * 1000.0)
            times_s.append(current)
    return intervals_ms, times_s


@dataclass(frozen=True)
class HeartPoll:
    """What one 5s poll of the device's heart path yields from its 12s window:
    the period estimate, whether it cleared the confidence gate, and the peaks
    BeatDetector accepted, as absolute times in seconds."""

    bpm: float
    found: bool
    peak_times_s: list[float]


# The heart peak pickers detect_heart_poll can use: "peaks" is the greedy one
# the device runs, "tracked" the dynamic-programming one that was tried for the
# heart interval series and taken out on 22 October 2026 (kept to measure).
HEART_DETECTORS = ("peaks", "tracked")


def detect_heart_poll(
    window: np.ndarray,
    fs: float,
    start_s: float,
    detector: str = "peaks",
    params: beat_detector_ffi.TrackedPeakParams | None = None,
) -> HeartPoll:
    """The device's heart path for one sub-window: periodicity estimate, the
    reliability gate, and the production peak picker seeded with the period.
    One definition shared by the feature extraction and by beat_accuracy, so
    that what is measured is exactly what feeds the model. detector and params
    exist for beat_accuracy; the defaults are what the device does."""
    if detector not in HEART_DETECTORS:
        raise ValueError(f"unknown heart detector {detector!r}, expected one of {HEART_DETECTORS}")
    bpm, confidence = _periodicity(window, fs, HEART_MIN_INTERVAL_S, HEART_MAX_INTERVAL_S)
    found = confidence >= MIN_CONFIDENCE_FOR_RELIABLE
    peaks: list[float] = []
    if found:
        samples = window.tolist()
        expected_s = 60.0 / bpm
        if detector == "tracked":
            found_peaks = beat_detector_ffi.tracked_peaks(
                samples, fs, HEART_MIN_INTERVAL_S, HEART_MAX_INTERVAL_S, expected_s, params=params
            )
        else:
            found_peaks = beat_detector_ffi.peaks(samples, fs, HEART_MIN_INTERVAL_S, HEART_MAX_INTERVAL_S, expected_s)
        peaks = [start_s + peak_s for peak_s in found_peaks]
    return HeartPoll(bpm=bpm, found=found, peak_times_s=peaks)


def append_new_peaks(peak_times: list[float], new_peaks: list[float]) -> None:
    """Appends the peaks newer than the last one, as BeatIntervalBuffer does:
    the 12s sub-windows overlap, so the same beat arrives several times."""
    for peak in new_peaks:
        if not peak_times or peak > peak_times[-1]:
            peak_times.append(peak)


def _mean_or_zero(values: list[float]) -> float:
    """SleepEpochFeatureAggregator's average0(): an epoch with no reliable
    sub-sample reports 0.0, it does not report nothing."""
    return float(np.mean(values)) if values else 0.0


def _read_channels(edf_path: Path) -> tuple[np.ndarray, float, np.ndarray, float]:
    """The ECG and respiratory-effort signals with their sample rates."""
    reader = pyedflib.EdfReader(str(edf_path))
    try:
        ecg_idx = _find_channel(reader, ECG_CHANNELS)
        resp_idx = _find_channel(reader, RESP_EFFORT_CHANNELS)
        return (
            reader.readSignal(ecg_idx),
            reader.getSampleFrequency(ecg_idx),
            reader.readSignal(resp_idx),
            reader.getSampleFrequency(resp_idx),
        )
    finally:
        reader.close()


@dataclass
class _EpochPolls:
    """The 5 s polls of one epoch, aggregated the way SleepEpochFeatureAggregator does on the phone."""

    heart_bpms: list[float] = field(default_factory=list)
    heart_variabilities: list[float] = field(default_factory=list)
    resp_bpms: list[float] = field(default_factory=list)
    resp_variabilities: list[float] = field(default_factory=list)
    movements: list[float] = field(default_factory=list)
    heart_reliable_polls: int = 0
    resp_reliable_polls: int = 0
    polls: int = 0

    def add(self, heart_reliable: bool, heart_bpm: float, heart_variability: float,
            resp_reliable: bool, resp_bpm: float, resp_variability: float, movement: float) -> None:
        if heart_reliable:
            self.heart_reliable_polls += 1
            self.heart_bpms.append(heart_bpm)
            if heart_variability > 0.0:
                self.heart_variabilities.append(heart_variability)
        if resp_reliable:
            self.resp_reliable_polls += 1
            self.resp_bpms.append(resp_bpm)
            if resp_variability > 0.0:
                self.resp_variabilities.append(resp_variability)
        self.movements.append(movement)

    def row(self, epoch_index: int, hrv: dict[str, float]) -> dict[str, float]:
        return {
            "epoch_index": epoch_index,
            "heartRateBpmMean": _mean_or_zero(self.heart_bpms),
            "heartRateVariabilityMsMean": _mean_or_zero(self.heart_variabilities),
            "heartRateReliableFraction": self.heart_reliable_polls / self.polls,
            "respRateBpmMean": _mean_or_zero(self.resp_bpms),
            "respRateVariabilityMsMean": _mean_or_zero(self.resp_variabilities),
            "respRateReliableFraction": self.resp_reliable_polls / self.polls,
            "movementIntensityPeak": max(self.movements) if self.movements else 0.0,
            "subSampleCount": self.polls,
            **hrv,
        }


def _append_breath_peaks(breath_peak_times: list[float], resp_window: np.ndarray, resp_fs: float,
                         start_s: float, resp_bpm: float) -> None:
    for peak_s in beat_detector_ffi.peaks(
        resp_window.tolist(), resp_fs, RESP_MIN_INTERVAL_S, RESP_MAX_INTERVAL_S, 60.0 / resp_bpm
    ):
        absolute_s = start_s + peak_s
        if not breath_peak_times or absolute_s > breath_peak_times[-1]:
            breath_peak_times.append(absolute_s)


def _hrv_for_epoch(window_end_s: float, heart_peak_times: list[float], breath_peak_times: list[float]) -> dict[str, float]:
    """Trailing 270s window, the same one es_core_compute_hrv takes, fed to
    the same es_hrv_analyze: no HRV code in Python at all."""
    window_start_s = window_end_s - HRV_WINDOW_SECONDS
    heart_in_window = [t for t in heart_peak_times if window_start_s <= t <= window_end_s]
    breath_in_window = [t for t in breath_peak_times if window_start_s <= t <= window_end_s]
    heart_intervals, heart_times = _intervals_in_band(
        heart_in_window, HEART_MIN_INTERVAL_S, HEART_MAX_INTERVAL_S)
    breath_intervals, _ = _intervals_in_band(
        breath_in_window, RESP_MIN_INTERVAL_S, RESP_MAX_INTERVAL_S)
    return beat_detector_ffi.hrv_analyze(
        heart_intervals, heart_times, breath_intervals, HRV_WINDOW_SECONDS)


def extract_epoch_features(
    edf_path: Path,
    epoch_seconds: int = 30,
    noise_profile: NoiseProfile | None = None,
    rng: np.random.Generator | None = None,
    movement_flags: Sequence[bool] | None = None,
) -> pd.DataFrame:
    """movement_flags: one "the body moved" flag per epoch from the PSG start
    (see actigraphy.movement_flags_for_subject). A flagged epoch is treated
    the way the device's movement gate treats one -- no sub-window of it
    counts as reliable. Epochs past the end of the list count as no movement,
    which is what an actigraphy recording shorter than the PSG means."""
    ecg, ecg_fs, resp, resp_fs = _read_channels(edf_path)
    return extract_epoch_features_from_signals(
        ecg, ecg_fs, resp, resp_fs, epoch_seconds, noise_profile, rng, movement_flags
    )


def extract_epoch_features_from_signals(
    ecg: np.ndarray,
    ecg_fs: float,
    resp: np.ndarray,
    resp_fs: float,
    epoch_seconds: int = 30,
    noise_profile: NoiseProfile | None = None,
    rng: np.random.Generator | None = None,
    movement_flags: Sequence[bool] | None = None,
) -> pd.DataFrame:
    """extract_epoch_features on signals already read, from any recording format."""
    rng = rng or np.random.default_rng()
    ecg_filtered = _bandpass(ecg, ecg_fs, HEART_BAND_HZ)
    resp_filtered = _bandpass(resp, resp_fs, RESP_BAND_HZ)

    n_epochs = min(len(ecg) // int(ecg_fs * epoch_seconds), len(resp) // int(resp_fs * epoch_seconds))
    polls_per_epoch = max(1, int(epoch_seconds / POLL_INTERVAL_SECONDS))
    rows = []
    # Beat and breath times in seconds from the start of the recording,
    # collected inside the sub-window loop below -- the same cadence, band and
    # period hint the device uses, so the interval series the HRV features are
    # built on is the one production would have produced. Peaks no newer than
    # the last one are dropped, exactly as BeatIntervalBuffer does, because the
    # 12s sub-windows overlap.
    heart_peak_times: list[float] = []
    breath_peak_times: list[float] = []
    for epoch_index in range(n_epochs):
        moved = bool(movement_flags[epoch_index]) if movement_flags is not None and epoch_index < len(movement_flags) else False
        epoch = _EpochPolls()

        for poll in range(polls_per_epoch):
            end_s = epoch_index * epoch_seconds + POLL_INTERVAL_SECONDS * (poll + 1)
            start_s = max(0.0, end_s - SUB_WINDOW_SECONDS)
            ecg_window = ecg_filtered[int(start_s * ecg_fs) : int(end_s * ecg_fs)]
            resp_window = resp_filtered[int(start_s * resp_fs) : int(end_s * resp_fs)]
            # The device warms up the same way: until the ring buffer holds a
            # usable window, the core reports nothing at all.
            if len(ecg_window) < int(2 * ecg_fs) or len(resp_window) < int(2 * resp_fs):
                continue
            epoch.polls += 1

            heart = detect_heart_poll(ecg_window, ecg_fs, start_s)
            append_new_peaks(heart_peak_times, heart.peak_times_s)
            heart_variability = (
                _variability_ms(ecg_window, ecg_fs, HEART_MIN_INTERVAL_S, HEART_MAX_INTERVAL_S, heart.bpm)
                if heart.found
                else 0.0
            )

            resp_bpm, resp_confidence = _periodicity(resp_window, resp_fs, RESP_MIN_INTERVAL_S, RESP_MAX_INTERVAL_S)
            resp_found = resp_confidence >= MIN_CONFIDENCE_FOR_RELIABLE
            if resp_found:
                _append_breath_peaks(breath_peak_times, resp_window, resp_fs, start_s, resp_bpm)
            resp_variability = (
                _variability_ms(resp_window, resp_fs, RESP_MIN_INTERVAL_S, RESP_MAX_INTERVAL_S, resp_bpm)
                if resp_found
                else 0.0
            )

            movement = 0.0
            hardware_resp_reliable = True
            if noise_profile is not None:
                # Noise and the reliability dropout are applied per sub-window,
                # because that is where they happen on the device; averaging
                # six noisy polls then reproduces the epoch mean's own scatter
                # without having to model it separately.
                resp_bpm, resp_variability, movement, hardware_resp_reliable = apply_noise(
                    resp_bpm, resp_variability, 1.0 if moved else 0.0, noise_profile, rng
                )

            epoch.add(
                heart_reliable=heart.found and not moved, heart_bpm=heart.bpm, heart_variability=heart_variability,
                resp_reliable=resp_found and hardware_resp_reliable and not moved,
                resp_bpm=resp_bpm, resp_variability=resp_variability, movement=movement,
            )

        if epoch.polls == 0:
            continue
        hrv = _hrv_for_epoch((epoch_index + 1) * epoch_seconds, heart_peak_times, breath_peak_times)
        rows.append(epoch.row(epoch_index, hrv))

    return pd.DataFrame(rows, columns=["epoch_index", *EXTRACTED_COLUMNS, "hrvAvailable"])


def shift_to_centred_window(df: pd.DataFrame) -> pd.DataFrame:
    """A trailing window of 9 epochs is centred on the epoch 4 positions
    earlier: re-attributing the HRV columns to epoch_index - 4 turns the live
    estimate into the centred version, which is the shape validated in the
    literature. The last 4 epochs have no centred version: their HRV columns
    (hrvAvailable included) are NaN."""
    hrv_columns = [c for c in df.columns if c.startswith("hrv")]
    shifted = df.copy()
    shifted[hrv_columns] = df[hrv_columns].shift(-HRV_WINDOW_CENTRE_OFFSET_EPOCHS)
    return shifted.reset_index(drop=True)


def centred_with_presence(df: pd.DataFrame) -> pd.DataFrame:
    """Every epoch of [df] with its centred HRV and hrvPresent: 1 where the
    centred window was usable, else 0 with every HRV column exactly 0, the
    way the phone feeds an epoch without HRV."""
    centred = shift_to_centred_window(df)
    columns = [c for c in HRV_COLUMNS if c in centred.columns]
    present = (centred["hrvAvailable"] == 1.0) & centred[columns].notna().all(axis=1)
    centred[HRV_PRESENT_COLUMN] = present.astype(float)
    centred.loc[~present, columns] = 0.0
    return centred
