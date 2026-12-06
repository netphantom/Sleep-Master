"""How well the production beat detector finds the beats of a real heart.

The detector the device runs (the core's BeatDetector, fed the 0.8-3.0 Hz band
in 12s windows every 5s) is compared with the R peaks of the MESA ECG. This
exists because the interval series every HRV feature is built on is only as
good as the beats it comes from, and the diagnosis that justified the interval
cleaning was a throwaway script: this is the permanent one.

The reference is the same one the experiments in ml/experiments used -- find_peaks on the
5-20 Hz band -- but its intervals are cleaned with the core's own function
before comparing, because the raw reference series is dirty too.

    uv run python -m sleepstage.beat_accuracy --subjects 20 --output report.json

--detector picks the heart peak picker (the device's greedy "peaks" by
default, or the dynamic-programming "tracked" one that was tried and taken
out), --subject-offset which subjects, and --baseline a previous run to
compare with: the output then carries the paired gate the tracked detector had
to pass before retraining.
"""

from __future__ import annotations

import argparse
import json
from dataclasses import dataclass
from pathlib import Path

import numpy as np
import pyedflib
from scipy import signal

from sleepstage import beat_detector_ffi
from sleepstage.features import (
    ECG_CHANNELS,
    HEART_BAND_HZ,
    HEART_MAX_INTERVAL_S,
    HEART_MIN_INTERVAL_S,
    HEART_DETECTORS,
    HRV_WINDOW_SECONDS,
    HeartPoll,
    POLL_INTERVAL_SECONDS,
    SUB_WINDOW_SECONDS,
    _bandpass,
    _find_channel,
    _intervals_in_band,
    append_new_peaks,
    detect_heart_poll,
)
from sleepstage.beat_detector_ffi import TrackedPeakParams
from sleepstage.train import DEFAULT_DATASET_DIR, collect_subjects

# The reference R-peak detector of the experiments in ml/experiments.
REFERENCE_BAND_HZ = (5.0, 20.0)
REFERENCE_MIN_DISTANCE_S = 0.35
# A detected peak is right when it sits within this of the beat phase it locks to.
MATCH_TOLERANCE_S = 0.08
OFFSET_RANGE_S = 0.6
OFFSET_BIN_S = 0.01
# RMSSD windows: the device's 270s, advancing one epoch at a time.
RMSSD_STEP_S = 30.0
MIN_PAIRS = 50
# Two intervals are consecutive when the second starts where the first ended
# (core: kHrvConsecutiveToleranceS).
CONSECUTIVE_TOLERANCE_S = 0.001
# One hour from the second hour of the recording: the first one is falling asleep.
SEGMENT_START_S = 3600.0
SEGMENT_LENGTH_S = 3600.0
# The gate on paired per-subject differences (tracked minus peaks, median over
# subjects) chosen by the user on 22 October 2026: recover beats without
# adding false ones, and without a worse RMSSD.
GATE_MIN_SENSITIVITY_GAIN = 0.08
GATE_MAX_PPV_LOSS = 0.02


@dataclass(frozen=True)
class Alignment:
    ppv: float
    sensitivity: float
    offset_s: float  # reference minus detected: the detector locks to a fixed phase of the beat
    jitter_s: float


def reference_r_peaks(ecg: np.ndarray, fs: float) -> np.ndarray:
    """R-peak times in seconds: find_peaks on the 5-20 Hz band, threshold at
    median + 3 IQR of the envelope, 0.35s apart at least."""
    band = _bandpass(ecg, fs, REFERENCE_BAND_HZ)
    envelope = np.abs(band)
    threshold = np.median(envelope) + 3.0 * (np.percentile(envelope, 75) - np.percentile(envelope, 25))
    peaks, _ = signal.find_peaks(band, height=max(threshold, 1e-9), distance=int(REFERENCE_MIN_DISTANCE_S * fs))
    return peaks / fs


def detect_heart_beats(
    filtered: np.ndarray, fs: float, detector: str = "peaks", params: TrackedPeakParams | None = None
) -> np.ndarray:
    """Beat times the device would have produced over this filtered ECG: a 12s
    window every 5s, gated by the periodicity confidence, peaks no newer than
    the last one dropped -- through the same functions features.py uses."""
    times: list[float] = []
    duration_s = len(filtered) / fs
    end_s = POLL_INTERVAL_SECONDS
    while end_s <= duration_s:
        start_s = max(0.0, end_s - SUB_WINDOW_SECONDS)
        window = filtered[int(start_s * fs) : int(end_s * fs)]
        append_new_peaks(times, detect_heart_poll(window, fs, start_s, detector, params).peak_times_s)
        end_s += POLL_INTERVAL_SECONDS
    return np.array(times)


def align(detected: np.ndarray, reference: np.ndarray, tolerance_s: float = MATCH_TOLERANCE_S) -> Alignment:
    """The detector locks to a nearly fixed phase of the beat, so the mode of
    the signed error to the R peaks is an offset, not an error; a detected peak
    is right when it is within the tolerance of that offset from some R peak.
    PPV is the right fraction of what was detected, sensitivity the fraction of
    reference beats matched by at least one right peak.

    The mode is taken over every (detected, R) pair within OFFSET_RANGE_S, not
    only the nearest R: a phase locked more than half an RR interval after the
    R peak is nearer to the next one whenever the RR is short, and an error
    that moves with the RR never shows up as the mode (MESA 0084, 22 October
    2026: a detector locked 480 ms after R measured 18% instead of ~100%).

    With a perfectly regular RR a lag L and L - RR are equally frequent, so
    the reported offset is only defined modulo the RR; PPV and sensitivity do
    not depend on which of the two wins."""
    if len(detected) == 0 or len(reference) == 0:
        return Alignment(0.0, 0.0, 0.0, 0.0)
    base = np.searchsorted(reference, detected)
    # At most OFFSET_RANGE_S / shortest RR (~0.35 s) peaks on each side.
    reach = int(np.ceil(OFFSET_RANGE_S / 0.35)) + 1
    pair_detected, pair_reference = [], []
    for shift in range(-reach, reach + 1):
        k = base + shift
        inside = (k >= 0) & (k < len(reference))
        idx = np.flatnonzero(inside)
        near = np.abs(reference[k[idx]] - detected[idx]) <= OFFSET_RANGE_S
        pair_detected.append(idx[near])
        pair_reference.append(k[idx][near])
    pair_detected = np.concatenate(pair_detected)
    pair_reference = np.concatenate(pair_reference)
    if pair_detected.size == 0:
        return Alignment(0.0, 0.0, 0.0, 0.0)
    raw = reference[pair_reference] - detected[pair_detected]
    edges = np.arange(-OFFSET_RANGE_S, OFFSET_RANGE_S + OFFSET_BIN_S, OFFSET_BIN_S)
    histogram, _ = np.histogram(raw, bins=edges)
    offset = float(edges[int(np.argmax(histogram))] + OFFSET_BIN_S / 2.0)

    # Each detected peak keeps its pair closest to the offset.
    error = raw - offset
    order = np.lexsort((np.abs(error), pair_detected))
    first = np.ones(order.size, bool)
    first[1:] = pair_detected[order][1:] != pair_detected[order][:-1]
    best = order[first]
    right = best[np.abs(error[best]) <= tolerance_s]
    # One right detection per R peak: a second peak on the same beat is a
    # doublet, wrong for PPV, and the closer of the two is the one kept.
    order = np.lexsort((np.abs(error[right]), pair_reference[right]))
    keep = np.ones(order.size, bool)
    keep[1:] = pair_reference[right][order][1:] != pair_reference[right][order][:-1]
    kept = right[order][keep]
    jitter = float(np.std(error[kept])) if kept.size else 0.0
    return Alignment(float(kept.size / len(detected)), kept.size / len(reference), offset, jitter)


def windowed_rmssd_ms(
    times_s: np.ndarray,
    intervals_ms: np.ndarray,
    valid: np.ndarray,
    duration_s: float,
    window_s: float = HRV_WINDOW_SECONDS,
) -> float:
    """Median RMSSD over 270s windows advancing 30s, using only the successive
    differences between two intervals that are both valid and really neighbours
    in time (the second starts where the first ended): the out-of-band
    intervals are dropped before this, so adjacent in the array is not enough.
    NaN if no window has enough pairs."""
    values = []
    for end_s in np.arange(window_s, duration_s + 1e-9, RMSSD_STEP_S):
        in_window = (times_s > end_s - window_s) & (times_s <= end_s)
        x = intervals_ms[in_window]
        ok = valid[in_window]
        t = times_s[in_window]
        neighbours = np.abs(np.diff(t) - x[1:] / 1000.0) <= CONSECUTIVE_TOLERANCE_S
        differences = np.diff(x)[ok[1:] & ok[:-1] & neighbours]
        if differences.size >= MIN_PAIRS:
            values.append(float(np.sqrt(np.mean(differences**2))))
    return float(np.median(values)) if values else float("nan")


def _series(peak_times_s: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    intervals_ms, times_s = _intervals_in_band(peak_times_s.tolist(), HEART_MIN_INTERVAL_S, HEART_MAX_INTERVAL_S)
    return np.array(intervals_ms), np.array(times_s)


@dataclass(frozen=True)
class HeartSegment:
    """What a measurement needs from one recording, loaded once so several
    detectors or parameter sets can be measured on it."""

    filtered: np.ndarray  # the 0.8-3.0 Hz band, the segment only
    fs: float
    reference: np.ndarray  # reference R peaks, seconds from the segment start


def load_heart_segment(
    edf_path: Path, start_s: float = SEGMENT_START_S, length_s: float = SEGMENT_LENGTH_S
) -> HeartSegment:
    """Raises ValueError if the segment is shorter than one RMSSD window,
    OSError/ValueError for an unreadable or ECG-less file."""
    reader = pyedflib.EdfReader(str(edf_path))
    try:
        ecg_index = _find_channel(reader, ECG_CHANNELS)
        fs = reader.getSampleFrequency(ecg_index)
        ecg = reader.readSignal(ecg_index)
    finally:
        reader.close()

    first, last = int(start_s * fs), int((start_s + length_s) * fs)
    segment = _bandpass(ecg, fs, HEART_BAND_HZ)[first:last]
    duration_s = len(segment) / fs
    if duration_s < HRV_WINDOW_SECONDS:
        raise ValueError(f"segment of {duration_s:.0f}s is shorter than one {HRV_WINDOW_SECONDS:.0f}s window")

    reference_all = reference_r_peaks(ecg, fs)
    reference = reference_all[(reference_all >= start_s) & (reference_all < start_s + length_s)] - start_s
    return HeartSegment(filtered=segment, fs=fs, reference=reference)


def measure_segment(
    segment: HeartSegment,
    max_deviations: list[float],
    detector: str = "peaks",
    params: TrackedPeakParams | None = None,
) -> dict:
    """Metrics of one detector on one loaded segment."""
    fs, reference = segment.fs, segment.reference
    duration_s = len(segment.filtered) / fs
    detected = detect_heart_beats(segment.filtered, fs, detector, params)
    alignment = align(detected, reference)

    detected_intervals, detected_times = _series(detected)
    reference_intervals, reference_times = _series(reference)
    result: dict = {
        "ppv": alignment.ppv,
        "sensitivity": alignment.sensitivity,
        "offset_ms": alignment.offset_s * 1000.0,
        "jitter_ms": alignment.jitter_s * 1000.0,
        "detected_beats": int(len(detected)),
        "reference_beats": int(len(reference)),
        "rmssd_detector_raw_ms": windowed_rmssd_ms(
            detected_times, detected_intervals, np.ones(len(detected_intervals), bool), duration_s),
        "by_max_deviation": {},
    }
    for deviation in max_deviations:
        detected_valid = np.array(beat_detector_ffi.mark_valid_intervals(detected_intervals.tolist(), deviation), bool)
        reference_valid = np.array(beat_detector_ffi.mark_valid_intervals(reference_intervals.tolist(), deviation), bool)
        detector_clean = windowed_rmssd_ms(detected_times, detected_intervals, detected_valid, duration_s)
        reference_clean = windowed_rmssd_ms(reference_times, reference_intervals, reference_valid, duration_s)
        result["by_max_deviation"][f"{deviation:g}"] = {
            "rmssd_detector_clean_ms": detector_clean,
            "rmssd_reference_clean_ms": reference_clean,
            # The number that decides: how far the cleaned detector is from the cleaned reference.
            "rmssd_error_ms": abs(detector_clean - reference_clean),
        }
    return result


def measure_subject(
    edf_path: Path,
    max_deviations: list[float],
    detector: str = "peaks",
    params: TrackedPeakParams | None = None,
    start_s: float = SEGMENT_START_S,
    length_s: float = SEGMENT_LENGTH_S,
) -> dict:
    """Metrics of one recording. Raises ValueError if the segment is shorter
    than one RMSSD window, OSError/ValueError for an unreadable or ECG-less file."""
    return measure_segment(load_heart_segment(edf_path, start_s, length_s), max_deviations, detector, params)


def paired_gate(baseline: dict[str, dict], candidate: dict[str, dict], max_deviation: float) -> dict:
    """The gate before retraining: per-subject differences candidate minus
    baseline on the subjects both runs measured (paired by id, so subject
    variability cancels out), median over subjects. NaN errors are left out of
    the RMSSD median only."""
    common = sorted(set(baseline) & set(candidate))
    key = f"{max_deviation:g}"
    sensitivity = [candidate[s]["sensitivity"] - baseline[s]["sensitivity"] for s in common]
    ppv = [candidate[s]["ppv"] - baseline[s]["ppv"] for s in common]
    error = [
        candidate[s]["by_max_deviation"][key]["rmssd_error_ms"] - baseline[s]["by_max_deviation"][key]["rmssd_error_ms"]
        for s in common
    ]
    gate = {
        "subjects": len(common),
        "sensitivity_gain": _median(sensitivity),
        "ppv_change": _median(ppv),
        "rmssd_error_change_ms": _median(error),
    }
    # Rounded so that a gain of exactly the threshold is not lost to float noise.
    gate["passed"] = bool(
        common
        and round(gate["sensitivity_gain"], 9) >= GATE_MIN_SENSITIVITY_GAIN
        and round(gate["ppv_change"], 9) >= -GATE_MAX_PPV_LOSS
        and round(gate["rmssd_error_change_ms"], 9) <= 0.0
    )
    return gate


def deviations_to_measure(max_deviations: list[float], with_gate: bool) -> list[float]:
    """The cleaning thresholds to measure: the requested ones, plus the
    production one when the paired gate (which reads it) will be computed."""
    production = beat_detector_ffi.INTERVAL_CLEAN_MAX_DEVIATION
    if with_gate and not any(f"{d:g}" == f"{production:g}" for d in max_deviations):
        return [*max_deviations, production]
    return list(max_deviations)


def _median(values: list[float]) -> float:
    finite = [v for v in values if not np.isnan(v)]
    return float(np.median(finite)) if finite else float("nan")


def summarize(subjects: dict[str, dict], max_deviations: list[float]) -> dict:
    """Median over subjects of every metric."""
    rows = list(subjects.values())
    summary = {
        key: _median([r[key] for r in rows])
        for key in ("ppv", "sensitivity", "offset_ms", "jitter_ms", "rmssd_detector_raw_ms")
    }
    summary["by_max_deviation"] = {
        f"{d:g}": {
            key: _median([r["by_max_deviation"][f"{d:g}"][key] for r in rows])
            for key in ("rmssd_detector_clean_ms", "rmssd_reference_clean_ms", "rmssd_error_ms")
        }
        for d in max_deviations
    }
    return summary


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--dataset-dir", type=Path, default=DEFAULT_DATASET_DIR)
    parser.add_argument("--subjects", type=int, default=20, help="how many subjects of collect_subjects")
    parser.add_argument("--subject-offset", type=int, default=0, help="skip the first N subjects of collect_subjects")
    parser.add_argument("--detector", choices=HEART_DETECTORS, default="peaks", help="heart peak picker to measure")
    parser.add_argument("--baseline", type=Path, help="a previous run's JSON: adds the paired gate against it")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument(
        "--max-deviation", type=float, nargs="+", default=[beat_detector_ffi.INTERVAL_CLEAN_MAX_DEVIATION],
        help="cleaning thresholds to compare (the production one by default)",
    )
    args = parser.parse_args()
    args.max_deviation = deviations_to_measure(args.max_deviation, with_gate=args.baseline is not None)

    subjects: dict[str, dict] = {}
    skipped: dict[str, str] = {}
    selected = collect_subjects(args.dataset_dir)[args.subject_offset : args.subject_offset + args.subjects]
    if not selected:
        print("no subjects in range")
    for subject in selected:
        try:
            subjects[subject.subject_id] = measure_subject(subject.edf, args.max_deviation, args.detector)
        except (OSError, ValueError) as exc:
            skipped[subject.subject_id] = f"{type(exc).__name__}: {exc}"
            print(f"{subject.subject_id}: skipped, {skipped[subject.subject_id]}")
            continue
        r = subjects[subject.subject_id]
        print(f"{subject.subject_id}: PPV {r['ppv']:.2f} sens {r['sensitivity']:.2f} jitter {r['jitter_ms']:.0f}ms "
              f"RMSSD raw {r['rmssd_detector_raw_ms']:.0f}ms")
        for deviation, d in r["by_max_deviation"].items():
            print(f"    dev {deviation}: detector {d['rmssd_detector_clean_ms']:.1f} "
                  f"reference {d['rmssd_reference_clean_ms']:.1f} error {d['rmssd_error_ms']:.1f}ms")

    summary = summarize(subjects, args.max_deviation) if subjects else {}
    report = {
        "detector": args.detector,
        "subject_offset": args.subject_offset,
        "summary": summary,
        "subjects": subjects,
        "skipped": skipped,
    }
    if args.baseline:
        baseline = json.loads(args.baseline.read_text())["subjects"]
        report["gate"] = paired_gate(baseline, subjects, beat_detector_ffi.INTERVAL_CLEAN_MAX_DEVIATION)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, indent=2))
    print(json.dumps(summary, indent=2))
    if "gate" in report:
        print("gate:", json.dumps(report["gate"], indent=2))


if __name__ == "__main__":
    main()
