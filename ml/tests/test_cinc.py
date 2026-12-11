from pathlib import Path

import h5py
import numpy as np

from sleepstage.cinc import emg_movement_flags, epoch_labels, longest_labelled_run, pending_jobs, read_record

FS = 200
EPOCH = 30 * FS
STAGES = ["nonrem1", "nonrem2", "nonrem3", "rem", "undefined", "wake"]


def _write_record(directory: Path, name: str, per_epoch: list[str], channels: dict[str, np.ndarray]) -> Path:
    record = directory / name
    record.mkdir()
    n = len(per_epoch) * EPOCH
    lines = [f"{name} {len(channels)} {FS} {n}"]
    for desc in channels:
        lines.append(f"{name}.mat 16+24 2/uV 16 0 0 0 0 {desc}")
    (record / f"{name}.hea").write_text("\n".join(lines) + "\n")
    adu = np.stack([np.asarray(v, np.float64) * 2 for v in channels.values()], axis=1).astype("<i2")
    with open(record / f"{name}.mat", "wb") as f:
        f.write(b"\0" * 24)
        f.write(adu.tobytes())
    with h5py.File(record / f"{name}-arousal.mat", "w") as f:
        for stage in STAGES:
            f[f"data/sleep_stages/{stage}"] = np.repeat([[1 if s == stage else 0 for s in per_epoch]], EPOCH, axis=1).astype(
                np.uint8
            )
    return record


def test_read_record_finds_the_channels_by_name_in_physical_units(tmp_path: Path):
    n = 3 * EPOCH
    record = _write_record(
        tmp_path, "tr00-0001", ["wake", "nonrem2", "rem"],
        {"ECG": np.full(n, 7.0), "Chin1-Chin2": np.full(n, 3.0), "CHEST": np.full(n, -5.0), "ABD": np.zeros(n)},
    )
    night = read_record(record)
    assert night.fs == FS
    assert night.ecg[0] == 7.0 and night.resp[0] == -5.0 and night.emg[0] == 3.0
    assert night.stages == ["wake", "nonrem2", "rem"]


def test_epoch_labels_map_to_four_classes_and_drop_undefined():
    assert epoch_labels(["wake", "nonrem1", "nonrem2", "nonrem3", "rem", "undefined"]) == {
        0: 0, 1: 1, 2: 1, 3: 2, 4: 3,
    }


def test_emg_movement_flags_mark_epochs_far_above_the_nights_level():
    rng = np.random.default_rng(1)
    emg = rng.normal(0, 1, 20 * EPOCH)
    emg[5 * EPOCH : 6 * EPOCH] *= 20
    flags = emg_movement_flags(emg, FS)
    assert len(flags) == 20
    assert flags[5] and sum(flags) == 1


def test_longest_labelled_run_keeps_undefined_epochs_from_joining_two_parts():
    labels = epoch_labels(["wake", "undefined", "nonrem2", "nonrem2", "rem", "undefined", "wake"])
    assert longest_labelled_run(labels) == {2: 1, 3: 1, 4: 3}
    assert longest_labelled_run({}) == {}


def test_a_records_noise_seed_does_not_depend_on_what_was_already_done():
    names = ["tr-a", "tr-b", "tr-c"]
    fresh = pending_jobs(names, set(), Path("d"), None, 100)
    resumed = pending_jobs(names, {"cinc-tr-a"}, Path("d"), None, 100)
    assert [(n, s) for n, _, _, s in resumed] == [(n, s) for n, _, _, s in fresh[1:]]
