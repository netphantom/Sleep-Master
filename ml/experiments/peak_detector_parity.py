"""How much does beat detection change going from scipy.find_peaks (used in
the other experiments) to BeatDetector (production)?

This measurement comes before writing the FFT in the core: if the production
detector's coverage on the MESA ECG collapses, the plan has to be rethought
instead of carried on."""

import sys
from pathlib import Path

import numpy as np
import pandas as pd
import pyedflib
from scipy import signal

sys.path.insert(0, "src")
from sleepstage import beat_detector_ffi
from sleepstage.features import (
    ECG_CHANNELS, HEART_MAX_INTERVAL_S, HEART_MIN_INTERVAL_S, _bandpass, _find_channel, _periodicity,
)

DATASET = Path("../../research/mesa-dataset")
WINDOW_S = 270.0


def ecg_of(subject: str) -> tuple[np.ndarray, float]:
    reader = pyedflib.EdfReader(str(DATASET / "polysomnography" / "edfs" / f"{subject}.edf"))
    try:
        index = _find_channel(reader, ECG_CHANNELS)
        return reader.readSignal(index), reader.getSampleFrequency(index)
    finally:
        reader.close()


def coverage(intervals: np.ndarray, window_s: float) -> float:
    if len(intervals) < 2:
        return 0.0
    return float(len(intervals) * np.mean(intervals) / window_s)


subjects = sorted(p.stem for p in (DATASET / "polysomnography" / "edfs").glob("*.edf"))[:20]
rows = []
for subject in subjects:
    ecg, fs = ecg_of(subject)
    filtered_wide = _bandpass(ecg, fs, (5.0, 20.0))
    filtered_core = _bandpass(ecg, fs, (0.8, 3.0))  # the band the core actually uses
    for start_s in (3600.0, 7200.0, 10800.0):       # three windows per subject
        a, b = int(start_s * fs), int((start_s + WINDOW_S) * fs)
        if b > len(ecg):
            continue

        env = np.abs(filtered_wide[a:b])
        threshold = np.median(env) + 3.0 * (np.percentile(env, 75) - np.percentile(env, 25))
        scipy_peaks, _ = signal.find_peaks(filtered_wide[a:b], height=max(threshold, 1e-9), distance=int(0.35 * fs))
        scipy_ibis = np.diff(scipy_peaks / fs)
        scipy_ibis = scipy_ibis[(scipy_ibis > HEART_MIN_INTERVAL_S) & (scipy_ibis < HEART_MAX_INTERVAL_S)]

        # Without a period hint, as the first draft of the script called it.
        core_times = np.array(beat_detector_ffi.peaks(
            filtered_core[a:b].tolist(), fs, HEART_MIN_INTERVAL_S, HEART_MAX_INTERVAL_S))
        core_ibis = np.diff(core_times)
        core_ibis = core_ibis[(core_ibis > HEART_MIN_INTERVAL_S) & (core_ibis < HEART_MAX_INTERVAL_S)]

        # As production calls it: PeriodicityEstimator finds the dominant period
        # first and passes it as a hint, which is what tells a beat from a
        # secondary maximum of the same cycle (see the comment in
        # beat_detector.h).
        bpm, confidence = _periodicity(filtered_core[a:b], fs, HEART_MIN_INTERVAL_S, HEART_MAX_INTERVAL_S)
        hinted_times = np.array(beat_detector_ffi.peaks(
            filtered_core[a:b].tolist(), fs, HEART_MIN_INTERVAL_S, HEART_MAX_INTERVAL_S,
            60.0 / bpm if bpm > 0 else 0.0))
        hinted_ibis = np.diff(hinted_times)
        hinted_ibis = hinted_ibis[(hinted_ibis > HEART_MIN_INTERVAL_S) & (hinted_ibis < HEART_MAX_INTERVAL_S)]

        rows.append({
            "scipy_coverage": coverage(scipy_ibis, WINDOW_S),
            "core_coverage": coverage(core_ibis, WINDOW_S),
            "scipy_hr": 60.0 / np.mean(scipy_ibis) if len(scipy_ibis) else 0.0,
            "core_hr": 60.0 / np.mean(core_ibis) if len(core_ibis) else 0.0,
            "scipy_rmssd": np.sqrt(np.mean(np.diff(scipy_ibis) ** 2)) * 1000 if len(scipy_ibis) > 2 else 0.0,
            "core_rmssd": np.sqrt(np.mean(np.diff(core_ibis) ** 2)) * 1000 if len(core_ibis) > 2 else 0.0,
            "hinted_coverage": coverage(hinted_ibis, WINDOW_S),
            "hinted_hr": 60.0 / np.mean(hinted_ibis) if len(hinted_ibis) else 0.0,
            "hinted_rmssd": np.sqrt(np.mean(np.diff(hinted_ibis) ** 2)) * 1000 if len(hinted_ibis) > 2 else 0.0,
            "estimator_bpm": bpm,
            "estimator_confidence": confidence,
        })

df = pd.DataFrame(rows)
print(f"{len(df)} windows from {len(subjects)} subjects\n")
for column in ("coverage", "hr", "rmssd"):
    for variant in ("scipy", "core", "hinted"):
        v = df[f"{variant}_{column}"]
        print(f"{column:<9} {variant:<7}: mediana {v.median():8.2f}  p10 {v.quantile(.1):8.2f}  p90 {v.quantile(.9):8.2f}")
    print()
print(f"periodicita' indipendente (PeriodicityEstimator): mediana {df.estimator_bpm.median():.1f} bpm, "
      f"confidenza mediana {df.estimator_confidence.median():.2f}")
for variant in ("scipy", "core", "hinted"):
    print(f"windows with {variant} coverage >= 0.5: {(df[f'{variant}_coverage'] >= 0.5).mean() * 100:.0f}%")
