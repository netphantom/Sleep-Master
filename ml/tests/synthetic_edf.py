"""Synthetic EDF writer shared by the feature and training tests: an
MESA-shaped two-channel recording (EKG + respiratory effort) with a
known heart rate and breathing rate."""

import math
from pathlib import Path

import numpy as np
import pyedflib


def write_synthetic_edf(path: Path, duration_s: int, ecg_fs: int, resp_fs: int, resp_label: str = "Thor Res") -> None:
    n_ecg = duration_s * ecg_fs
    n_resp = duration_s * resp_fs
    t_ecg = np.arange(n_ecg) / ecg_fs
    t_resp = np.arange(n_resp) / resp_fs

    # ~60bpm synthetic "heart" signal: one pulse per second, 150ms wide.
    # The width matters. With the original 20ms pulse the 0.8-3.0Hz band the
    # core works in keeps the 2nd and 3rd harmonics, so each cycle shows three
    # local maxima, the median of all local maxima comes out negative, and
    # BeatDetector's median-based amplitude threshold then accepts no peak at
    # all. Real signals do not look like that -- filtered to this band they are
    # quasi-sinusoidal, and beat coverage measures 0.86 on the piezo fixtures
    # and ~1.0 on MESA ECG -- so a pulse that narrow made the fixture a poor
    # analogue rather than a hard case.
    ecg = np.zeros(n_ecg)
    beat_period_s = 1.0
    for beat_t in np.arange(0, duration_s, beat_period_s):
        ecg += np.exp(-0.5 * ((t_ecg - beat_t) / 0.15) ** 2)

    # ~14 breaths/min synthetic respiration effort signal (smooth sine).
    resp = np.sin(2 * math.pi * (14.0 / 60.0) * t_resp)

    writer = pyedflib.EdfWriter(str(path), 2, file_type=pyedflib.FILETYPE_EDFPLUS)
    writer.setSignalHeaders(
        [
            {"label": "EKG", "dimension": "mV", "sample_frequency": ecg_fs, "physical_max": 5, "physical_min": -5, "digital_max": 32767, "digital_min": -32768, "transducer": "", "prefilter": ""},
            {"label": resp_label, "dimension": "mV", "sample_frequency": resp_fs, "physical_max": 5, "physical_min": -5, "digital_max": 32767, "digital_min": -32768, "transducer": "", "prefilter": ""},
        ]
    )
    writer.writeSamples([ecg, resp])
    writer.close()


