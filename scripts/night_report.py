#!/usr/bin/env python3
"""Report on one night from the phone's database, for the sensor test night.

Pulls sleep_master.db (with -wal/-shm) from the phone over adb, or reads a
copy given with --db, then prints for the chosen session (default: the last):
  - gaps in the 60 s readings (link drops, reconnects with the screen off);
  - stale readings: identical values repeated over many minutes;
  - epochs without a stage inside the session, and how many of those had
    movement;
  - share of epochs with HRV available, in quiet stretches.

Usage:
  scripts/night_report.py                 # pull from the phone, last session
  scripts/night_report.py --session 17
  scripts/night_report.py --db path/to/sleep_master.db
"""
import argparse
import datetime as dt
import os
import sqlite3
import subprocess
import sys
import tempfile

PACKAGE = "com.essensor.capture"
DB_FILES = ("sleep_master.db", "sleep_master.db-wal", "sleep_master.db-shm")
READING_PERIOD_MS = 60_000
EPOCH_MS = 30_000
# movementIntensityPeak is never exactly 0: below this an epoch counts as
# still (on the first real night most epochs sat around 1).
STILL_PEAK = 1.5
# The HRV window is 270 s: an epoch is quiet when its neighbours within
# 4 epochs are still too.
QUIET_HALF_WINDOW = 4


def pull_db(dest_dir):
    for name in DB_FILES:
        out = subprocess.run(
            ["adb", "exec-out", "run-as", PACKAGE, "cat", f"files/{name}"],
            capture_output=True, check=False)
        if out.returncode != 0 or not out.stdout:
            if name == DB_FILES[0]:
                sys.exit(f"could not read {name} from the phone: "
                         f"{out.stderr.decode(errors='replace').strip()}")
            continue
        with open(os.path.join(dest_dir, name), "wb") as f:
            f.write(out.stdout)
    return os.path.join(dest_dir, DB_FILES[0])


def hhmm(ms):
    return dt.datetime.fromtimestamp(ms / 1000).strftime("%H:%M:%S")


def pct(n, d):
    return f"{n}/{d} ({100 * n / d:.0f}%)" if d else f"{n}/0"


def report(con, session_id):
    if session_id is None:
        row = con.execute(
            "select id, startMs, endMs from sleep_sessions order by startMs desc limit 1"
        ).fetchone()
    else:
        row = con.execute(
            "select id, startMs, endMs from sleep_sessions where id = ?",
            (session_id,)).fetchone()
    if row is None:
        sys.exit("no such session")
    sid, start, end = row
    end_eff = end if end is not None else int(dt.datetime.now().timestamp() * 1000)
    print(f"Session {sid}: {dt.datetime.fromtimestamp(start / 1000):%Y-%m-%d %H:%M} "
          f"-> {hhmm(end) if end else 'open'} "
          f"({(end_eff - start) / 3_600_000:.2f} h)")

    readings = con.execute(
        "select timestampMs, heartRateBpm, heartRateReliable, respRateBpm, "
        "respRateReliable, movementActive from sleep_readings "
        "where timestampMs between ? and ? order by timestampMs",
        (start, end_eff)).fetchall()
    print(f"\nReadings (60 s): {len(readings)}, expected about "
          f"{(end_eff - start) // READING_PERIOD_MS}")
    gaps = [(a[0], b[0]) for a, b in zip(readings, readings[1:])
            if b[0] - a[0] > 2 * READING_PERIOD_MS]
    print(f"Gaps over 2 min: {len(gaps)}")
    for a, b in gaps:
        print(f"  {hhmm(a)} -> {hhmm(b)}  ({(b - a) / 60_000:.1f} min)")

    # A reliable value copied unchanged for 5+ readings in a row.
    runs, run_start, run_len = [], None, 0
    for prev, cur in zip(readings, readings[1:]):
        same = cur[1:] == prev[1:] and cur[2] == 1
        if same:
            run_start = run_start or prev[0]
            run_len += 1
        else:
            if run_len >= 4:
                runs.append((run_start, prev[0], run_len + 1))
            run_start, run_len = None, 0
    if run_len >= 4:
        runs.append((run_start, readings[-1][0], run_len + 1))
    print(f"Identical reliable readings, 5+ in a row: {len(runs)}")
    for a, b, n in runs:
        print(f"  {hhmm(a)} -> {hhmm(b)}  ({n} readings)")
    rel = sum(r[2] for r in readings)
    print(f"Heart rate reliable: {pct(rel, len(readings))}")

    epochs = con.execute(
        "select f.epochStartMs, f.movementIntensityPeak, f.hrvAvailable, "
        "f.subSampleCount, s.stage from sleep_epoch_features f "
        "left join sleep_stage_epochs s on s.epochStartMs = f.epochStartMs "
        "where f.epochStartMs between ? and ? order by f.epochStartMs",
        (start, end_eff)).fetchall()
    n = len(epochs)
    print(f"\nEpochs (30 s) with features: {n}, expected about "
          f"{(end_eff - start) // EPOCH_MS}")
    no_stage = [e for e in epochs if e[4] is None]
    moving = [e for e in no_stage if e[1] >= STILL_PEAK]
    print(f"Without a stage: {pct(len(no_stage), n)}")
    print(f"  of those with movement: {pct(len(moving), len(no_stage))}")
    stages = {}
    for e in epochs:
        if e[4] is not None:
            stages[e[4]] = stages.get(e[4], 0) + 1
    names = {0: "wake", 1: "light", 2: "deep", 3: "rem"}
    print("  stages: " + ", ".join(
        f"{names.get(k, k)} {v}" for k, v in sorted(stages.items())))

    hrv = sum(e[2] for e in epochs)
    quiet = [e for i, e in enumerate(epochs)
             if all(x[1] < STILL_PEAK for x in
                    epochs[max(0, i - QUIET_HALF_WINDOW):i + QUIET_HALF_WINDOW + 1])]
    hrv_quiet = sum(e[2] for e in quiet)
    print(f"\nHRV available: {pct(hrv, n)}")
    print(f"  in quiet epochs (still within the HRV window): {pct(hrv_quiet, len(quiet))}")


def main():
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--db", help="a local copy of sleep_master.db")
    ap.add_argument("--session", type=int, help="session id (default: last)")
    args = ap.parse_args()
    with tempfile.TemporaryDirectory() as tmp:
        path = args.db or pull_db(tmp)
        con = sqlite3.connect(path)
        try:
            report(con, args.session)
        finally:
            con.close()


if __name__ == "__main__":
    main()
