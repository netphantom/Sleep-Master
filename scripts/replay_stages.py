#!/usr/bin/env python3
"""Stages one night of the phone's database again, offline, with an exported
model, the way the app does (StageSequenceBuilder + StageModelSpec.inputsForNight
+ the single-step model, and PetsWakeFilter with --pets).

Run from ml/ so the sleepstage package and TensorFlow are there:
  cd ml && uv run python ../scripts/replay_stages.py --db DB --model artifacts/<run> --session 19 --up 05:42 [--pets]

Prints the share of the session's epochs that get a stage, the stages per
third of the night, and the stages around each --up time (HH:MM, local).
"""
import argparse
import datetime as dt
import json
import sqlite3
from pathlib import Path

import numpy as np
import pandas as pd

from sleepstage.dataset import EPOCH_FEATURE_COLUMNS, HRV_COLUMNS, HRV_PRESENT_COLUMN, PER_NIGHT_COLUMNS, PER_NIGHT_MIN_EPOCHS, model_inputs
from sleepstage.export import MODEL_FILE, run_step_model

EPOCH_MS = 30_000
CENTRE_OFFSET = 4
ALIGN_TOLERANCE_MS = 15_000
NAMES = ["wake", "light", "deep", "rem"]

# Mirror of staging/PetsWakeFilter.kt: keep the two in step.
MOVING_PEAK = 1.5
BASELINE_EPOCHS = 6
MAX_HR_DELTA_BPM = 3.0
MAX_RR_DELTA = 1.0
MIN_RR_RELIABLE = 0.5
MIN_HR_RELIABLE = 0.5
MAX_JOIN_GAP_MS = 4 * EPOCH_MS
KEEP_WAKE_RUN_EPOCHS = 10


def load(db: Path, session: int) -> tuple[pd.DataFrame, int, int]:
    con = sqlite3.connect(db)
    start, end = con.execute("SELECT startMs, endMs FROM sleep_sessions WHERE id = ?", (session,)).fetchone()
    tail = CENTRE_OFFSET * EPOCH_MS + ALIGN_TOLERANCE_MS
    rows = pd.read_sql_query(
        "SELECT * FROM sleep_epoch_features WHERE epochStartMs BETWEEN ? AND ? ORDER BY epochStartMs",
        con, params=(start, end + tail),
    )
    return rows, start, end


def device_inputs(rows: pd.DataFrame, end: int) -> tuple[list[int], np.ndarray]:
    """Like StageSequenceBuilder.build, cut at the session's end."""
    raw = []
    for i in range(len(rows)):
        base = rows.iloc[i]
        vector = {c: float(base[c]) for c in EPOCH_FEATURE_COLUMNS if c not in HRV_COLUMNS and c != HRV_PRESENT_COLUMN}
        hrv = rows.iloc[i + CENTRE_OFFSET] if i + CENTRE_OFFSET < len(rows) else None
        usable = (
            hrv is not None
            and hrv["hrvAvailable"] == 1
            and abs(hrv["epochStartMs"] - base["epochStartMs"] - CENTRE_OFFSET * EPOCH_MS) <= ALIGN_TOLERANCE_MS
            and not pd.isna(hrv[HRV_COLUMNS]).any()
        )
        vector[HRV_PRESENT_COLUMN] = 1.0 if usable else 0.0
        for c in HRV_COLUMNS:
            vector[c] = float(hrv[c]) if usable else 0.0
        raw.append(vector)
    frame = pd.DataFrame(raw)[EPOCH_FEATURE_COLUMNS]
    starts = rows["epochStartMs"].astype(int).tolist()
    keep = [i for i, s in enumerate(starts) if s <= end]
    return [starts[i] for i in keep], frame.iloc[keep].reset_index(drop=True)


def inputs_from_sidecar(frame: pd.DataFrame, sidecar: dict) -> np.ndarray:
    """The model's inputs for one night, as the app builds them from the
    exported sidecar: its per-night columns, then its global stats."""
    stats = {k: tuple(v) for k, v in sidecar["stats"].items()}
    per_night = sidecar.get("per_night", {}).get("columns", PER_NIGHT_COLUMNS)
    order = sidecar["feature_order"]
    inputs = model_inputs(frame.assign(_night=0), stats, "_night", per_night)[order].to_numpy(np.float32)
    for name in sidecar.get("constant_in_training", []):
        inputs[:, order.index(name)] = 0.0
    return inputs


def reliable(f) -> bool:
    return f.heartRateReliableFraction >= MIN_HR_RELIABLE and f.respRateReliableFraction >= MIN_RR_RELIABLE


def pets_filter(stages: list[int], probs: np.ndarray, starts: list[int], rows: pd.DataFrame) -> list[int]:
    by_start = {int(r.epochStartMs): r for r in rows.itertuples()}
    out = list(stages)
    i = 0
    while i < len(stages):
        if stages[i] != 0:
            i += 1
            continue
        j = i
        while j + 1 < len(stages) and stages[j + 1] == 0 and starts[j + 1] - starts[j] <= MAX_JOIN_GAP_MS:
            j += 1
        if (starts[j] - starts[i]) // EPOCH_MS + 1 < KEEP_WAKE_RUN_EPOCHS:
            before = [by_start[s] for s in (starts[i] - k * EPOCH_MS for k in range(1, BASELINE_EPOCHS + 1))
                      if s in by_start and reliable(by_start[s])]
            if before:
                hr0 = np.mean([b.heartRateBpmMean for b in before])
                rr0 = np.mean([b.respRateBpmMean for b in before])
                for k in range(i, j + 1):
                    f = by_start.get(starts[k])
                    if (f is not None and f.movementIntensityPeak >= MOVING_PEAK
                            and reliable(f)
                            and abs(f.heartRateBpmMean - hr0) <= MAX_HR_DELTA_BPM
                            and abs(f.respRateBpmMean - rr0) <= MAX_RR_DELTA):
                        out[k] = 1 + int(np.argmax(probs[k][1:]))
        i = j + 1
    return out


def main() -> int:
    p = argparse.ArgumentParser()
    p.add_argument("--db", type=Path, required=True)
    p.add_argument("--model", type=Path, required=True, help="export dir: model_step.tflite + normalization_stats.json")
    p.add_argument("--session", type=int, required=True)
    p.add_argument("--up", action="append", default=[], help="HH:MM the user was up (repeatable)")
    p.add_argument("--pets", action="store_true")
    args = p.parse_args()

    rows, start, end = load(args.db, args.session)
    starts, frame = device_inputs(rows, end)
    if len(starts) < PER_NIGHT_MIN_EPOCHS:
        print(f"only {len(starts)} epochs: not staged")
        return 1
    sidecar = json.loads((args.model / "normalization_stats.json").read_text())
    inputs = inputs_from_sidecar(frame, sidecar)
    probs = run_step_model(args.model / MODEL_FILE, inputs)
    stages = [int(np.argmax(p)) for p in probs]
    if args.pets:
        stages = pets_filter(stages, probs, starts, rows)

    session_epochs = (end - start) // EPOCH_MS
    print(f"session {args.session}: {len(stages)}/{session_epochs} epochs staged ({len(stages) / session_epochs:.0%})"
          f", HRV on {int(frame[HRV_PRESENT_COLUMN].sum())} of them")
    for t, part in enumerate(np.array_split(np.array(stages), 3)):
        counts = {NAMES[s]: int((part == s).sum()) for s in range(4)}
        print(f"  third {t + 1}: {counts}")
    local = [dt.datetime.fromtimestamp(s / 1000) for s in starts]
    for up in args.up:
        hh, mm = map(int, up.split(":"))
        near = [k for k, when in enumerate(local) if abs((when.hour * 60 + when.minute) - (hh * 60 + mm)) <= 10]
        print(f"  around {up}: " + " ".join(f"{local[k]:%H:%M}={NAMES[stages[k]][0]}" for k in near))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
