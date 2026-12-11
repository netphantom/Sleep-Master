"""PhysioNet/CinC Challenge 2018 recordings (open access, MGH sleep lab):
ECG, chest belt and chin EMG at 200 Hz, staged per 30 s. They have no
actigraphy; chin-EMG bursts stand in for the body-moved flag.

Download and feature extraction, resumable, one record at a time so the
266 GB never sit on disk at once:
  uv run python -m sleepstage.cinc --data-dir DIR --out CACHE.csv --count N
"""
import argparse
import os
import sys
import urllib.request
from concurrent.futures import ProcessPoolExecutor, as_completed
from dataclasses import dataclass
from pathlib import Path

import h5py
import numpy as np
import pandas as pd

from sleepstage.features import centred_with_presence, extract_epoch_features_from_signals
from sleepstage.labels import SleepClass
from sleepstage.noise_injection import NoiseProfile, calibrate_from_fixtures

BASE_URL = "https://physionet.org/files/challenge-2018/1.0.0/training"
EPOCH_SECONDS = 30
STAGE_NAMES = ["wake", "nonrem1", "nonrem2", "nonrem3", "rem", "undefined"]
STAGE_TO_CLASS = {
    "wake": SleepClass.WAKE, "nonrem1": SleepClass.LIGHT, "nonrem2": SleepClass.LIGHT,
    "nonrem3": SleepClass.DEEP, "rem": SleepClass.REM,
}
ECG_NAME, RESP_NAME, EMG_NAME = "ECG", "CHEST", "Chin1-Chin2"
# An epoch whose chin-EMG RMS sits more than this many IQRs above the
# night's median is a body movement: on a checked night it flags 14% of wake
# and N1 epochs, 0-3% of N2/N3/REM -- the shape of the MESA actigraphy flag.
EMG_MOVED_IQRS = 3.0


@dataclass
class CincNight:
    fs: float
    ecg: np.ndarray
    resp: np.ndarray
    emg: np.ndarray
    stages: list[str]


def read_record(record_dir: Path) -> CincNight:
    """One record: the three channels in physical units and the stage of each whole epoch."""
    record_dir = Path(record_dir)
    name = record_dir.name
    header = (record_dir / f"{name}.hea").read_text().split("\n")
    _, n_signals, fs, n_samples = header[0].split()[:4]
    n_signals, fs, n_samples = int(n_signals), float(fs), int(n_samples)
    gains, names = [], []
    for line in header[1 : 1 + n_signals]:
        fields = line.split()
        gains.append(float(fields[2].split("/")[0].split("(")[0]))
        names.append(fields[8])
    raw = np.fromfile(record_dir / f"{name}.mat", dtype="<i2", offset=24)[: n_samples * n_signals]
    adu = raw.reshape(-1, n_signals)

    def channel(desc: str) -> np.ndarray:
        i = names.index(desc)
        return adu[:, i].astype(np.float64) / gains[i]

    samples_per_epoch = int(fs * EPOCH_SECONDS)
    with h5py.File(record_dir / f"{name}-arousal.mat", "r") as f:
        group = f["data/sleep_stages"]
        onehot = np.stack([np.asarray(group[s]).ravel() for s in STAGE_NAMES])
    n_epochs = onehot.shape[1] // samples_per_epoch
    per_epoch = onehot[:, : n_epochs * samples_per_epoch].reshape(len(STAGE_NAMES), n_epochs, samples_per_epoch)
    stages = [STAGE_NAMES[i] for i in per_epoch.mean(axis=2).argmax(axis=0)]
    return CincNight(fs, channel(ECG_NAME), channel(RESP_NAME), channel(EMG_NAME), stages)


def epoch_labels(stages: list[str]) -> dict[int, int]:
    """epoch_index -> 4-class label; undefined epochs have none."""
    return {i: int(STAGE_TO_CLASS[s]) for i, s in enumerate(stages) if s in STAGE_TO_CLASS}


def longest_labelled_run(labels: dict[int, int]) -> dict[int, int]:
    """The longest run of consecutive labelled epochs: training reads a
    night's rows as contiguous, so undefined epochs inside the night must not
    silently join the parts around them."""
    best_start = best_len = start = length = 0
    previous = None
    for i in sorted(labels):
        if previous is not None and i == previous + 1:
            length += 1
        else:
            start, length = i, 1
        if length > best_len:
            best_start, best_len = start, length
        previous = i
    return {i: labels[i] for i in range(best_start, best_start + best_len)}


def emg_movement_flags(emg: np.ndarray, fs: float) -> list[bool]:
    """One "the body moved" flag per epoch, from chin-EMG bursts."""
    n = len(emg) // int(fs * EPOCH_SECONDS)
    epochs = emg[: n * int(fs * EPOCH_SECONDS)].reshape(n, -1)
    epochs = epochs - epochs.mean(axis=1, keepdims=True)
    rms = np.sqrt((epochs**2).mean(axis=1))
    q25, median, q75 = np.percentile(rms, [25, 50, 75])
    return (rms > median + EMG_MOVED_IQRS * (q75 - q25)).tolist()


def build_cinc_frame(record_dir: Path, noise_profile: NoiseProfile | None, seed: int) -> pd.DataFrame:
    """One CinC night as training rows, the shape train.build_subject_frame gives a MESA night."""
    night = read_record(record_dir)
    features = extract_epoch_features_from_signals(
        night.ecg, night.fs, night.resp, night.fs, EPOCH_SECONDS, noise_profile,
        np.random.default_rng(seed), emg_movement_flags(night.emg, night.fs),
    )
    labels = longest_labelled_run(epoch_labels(night.stages))
    labelled = pd.DataFrame({"epoch_index": list(labels), "label": list(labels.values())})
    merged = centred_with_presence(features).merge(labelled, on="epoch_index", how="inner")
    merged.insert(0, "subject_id", f"cinc-{Path(record_dir).name}")
    return merged


def _download(url: str, target: Path) -> None:
    partial = target.with_suffix(target.suffix + ".part")
    with urllib.request.urlopen(url, timeout=120) as response, open(partial, "wb") as out:
        while chunk := response.read(1 << 20):
            out.write(chunk)
    partial.rename(target)


def _process(job: tuple[str, Path, NoiseProfile | None, int]) -> tuple[str, pd.DataFrame | None, str | None]:
    name, data_dir, noise_profile, seed = job
    record_dir = data_dir / name
    record_dir.mkdir(parents=True, exist_ok=True)
    try:
        for suffix in (".hea", ".mat", "-arousal.mat"):
            target = record_dir / f"{name}{suffix}"
            if not target.exists():
                _download(f"{BASE_URL}/{name}/{name}{suffix}", target)
        return name, build_cinc_frame(record_dir, noise_profile, seed), None
    except (OSError, ValueError, KeyError) as error:
        return name, None, str(error)
    finally:
        for big in record_dir.glob("*.mat"):
            big.unlink()


def _record_names() -> list[str]:
    with urllib.request.urlopen(f"{BASE_URL}/RECORDS", timeout=60) as response:
        return [line.strip().rstrip("/") for line in response.read().decode().split("\n") if line.strip()]


def pending_jobs(names: list[str], done: set[str], data_dir: Path, noise_profile, seed: int) -> list[tuple]:
    """The records still to process; a record's noise seed is its place in
    RECORDS, so a resumed download gives the cache a fresh one would."""
    return [(n, data_dir, noise_profile, seed + i) for i, n in enumerate(names) if f"cinc-{n}" not in done]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data-dir", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--count", type=int, default=200)
    parser.add_argument("--workers", type=int, default=4)
    parser.add_argument("--seed", type=int, default=20260807)
    parser.add_argument("--fixtures-dir", type=Path, default=None, help="default: the one train.py uses")
    args = parser.parse_args(argv)

    done = set(pd.read_csv(args.out, usecols=["subject_id"])["subject_id"]) if args.out.exists() else set()
    from sleepstage.train import DEFAULT_FIXTURES_DIR

    noise_profile = calibrate_from_fixtures(args.fixtures_dir or DEFAULT_FIXTURES_DIR)
    jobs = pending_jobs(_record_names()[: args.count], done, args.data_dir, noise_profile, args.seed)
    with ProcessPoolExecutor(max_workers=args.workers) as pool:
        for future in as_completed([pool.submit(_process, job) for job in jobs]):
            name, frame, error = future.result()
            if frame is None:
                print(f"{name}: skipped ({error})", file=sys.stderr, flush=True)
                continue
            frame.to_csv(args.out, mode="a", header=not args.out.exists(), index=False)
            print(f"{name}: {len(frame)} epochs", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
