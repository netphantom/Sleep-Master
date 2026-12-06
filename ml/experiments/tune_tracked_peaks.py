"""Tuning of the DP detector on the first N MESA subjects: for every
combination in the grid of lambda, mu and candidate threshold it measures PPV,
sensitivity and RMSSD error with beat_accuracy, and picks the one with the best
median F1; within 0.005 of the best, the lowest RMSSD error wins. Every subject
is loaded only once, and subjects run in parallel.

    uv run python experiments/tune_tracked_peaks.py --subjects 20 --output artifacts/tracked-tuning.json
"""

import argparse
import itertools
import json
import sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import numpy as np

sys.path.insert(0, "src")
from sleepstage import beat_detector_ffi
from sleepstage.beat_accuracy import load_heart_segment, measure_segment
from sleepstage.beat_detector_ffi import TRACKED_PEAK_DEFAULTS, TrackedPeakParams
from sleepstage.train import DEFAULT_DATASET_DIR, collect_subjects

TIGHTNESS = [1.0, 2.0, 4.0, 8.0, 16.0]
MISS_PENALTY = [0.5, 1.0, 2.0]
CANDIDATE_FLOOR = [0.15, 0.25, 0.35]
F1_TIE = 0.005
WEAK_SUBJECTS = ["mesa-sleep-0035", "mesa-sleep-0046", "mesa-sleep-0050", "mesa-sleep-0054"]
DEVIATION = beat_detector_ffi.INTERVAL_CLEAN_MAX_DEVIATION


def _grid(smoke: bool) -> list[TrackedPeakParams]:
    if smoke:
        return [TRACKED_PEAK_DEFAULTS]
    return [TrackedPeakParams(f, t, m) for f, t, m in itertools.product(CANDIDATE_FLOOR, TIGHTNESS, MISS_PENALTY)]


def _measure_subject(job: tuple[str, Path, list[TrackedPeakParams]]) -> tuple[str, list[dict] | str]:
    subject_id, edf, grid = job
    try:
        segment = load_heart_segment(edf)
    except (OSError, ValueError) as exc:
        return subject_id, f"{type(exc).__name__}: {exc}"
    rows = []
    for params in grid:
        r = measure_segment(segment, [DEVIATION], "tracked", params)
        rows.append({
            "ppv": r["ppv"],
            "sensitivity": r["sensitivity"],
            "rmssd_error_ms": r["by_max_deviation"][f"{DEVIATION:g}"]["rmssd_error_ms"],
        })
    print(f"{subject_id}: done", flush=True)
    return subject_id, rows


def _f1(ppv: float, sensitivity: float) -> float:
    return 2 * ppv * sensitivity / (ppv + sensitivity) if ppv + sensitivity > 0 else 0.0


def _nanmedian(values: list[float]) -> float:
    finite = [v for v in values if not np.isnan(v)]
    return float(np.median(finite)) if finite else float("nan")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--dataset-dir", type=Path, default=DEFAULT_DATASET_DIR)
    parser.add_argument("--subjects", type=int, default=20)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--grid-smoke", action="store_true", help="only the production defaults")
    parser.add_argument("--workers", type=int, default=20)
    args = parser.parse_args()

    grid = _grid(args.grid_smoke)
    jobs = [(s.subject_id, s.edf, grid) for s in collect_subjects(args.dataset_dir)[: args.subjects]]
    per_subject: dict[str, list[dict]] = {}
    skipped: dict[str, str] = {}
    with ProcessPoolExecutor(max_workers=args.workers) as pool:
        for subject_id, result in pool.map(_measure_subject, jobs):
            if isinstance(result, str):
                skipped[subject_id] = result
            else:
                per_subject[subject_id] = result

    combos = []
    for k, params in enumerate(grid):
        rows = {s: r[k] for s, r in per_subject.items()}
        combos.append({
            "params": vars(params),
            "f1": _nanmedian([_f1(r["ppv"], r["sensitivity"]) for r in rows.values()]),
            "ppv": _nanmedian([r["ppv"] for r in rows.values()]),
            "sensitivity": _nanmedian([r["sensitivity"] for r in rows.values()]),
            "rmssd_error_ms": _nanmedian([r["rmssd_error_ms"] for r in rows.values()]),
            "weak_subjects_sensitivity": {s: rows[s]["sensitivity"] for s in WEAK_SUBJECTS if s in rows},
        })
    best_f1 = max(c["f1"] for c in combos)
    contenders = [c for c in combos if c["f1"] >= best_f1 - F1_TIE]
    chosen = min(contenders, key=lambda c: c["rmssd_error_ms"])
    combos.sort(key=lambda c: -c["f1"])

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(
        {"chosen": chosen, "combos": combos, "subjects": per_subject, "skipped": skipped}, indent=2))
    for c in combos[:10]:
        p = c["params"]
        print(f"floor {p['candidate_floor']:.2f} lambda {p['tightness']:>4} mu {p['miss_penalty']:.1f}: "
              f"F1 {c['f1']:.3f} PPV {c['ppv']:.3f} sens {c['sensitivity']:.3f} RMSSD err {c['rmssd_error_ms']:.1f}ms")
    print("chosen:", json.dumps(chosen, indent=2))
    print("skipped:", skipped)


if __name__ == "__main__":
    main()
