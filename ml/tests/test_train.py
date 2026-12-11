import json
from pathlib import Path

import numpy as np
import pytest

from sleepstage.dataset import HRV_COLUMNS
from sleepstage.train import drop_hrv_runs, build_subject_frame, collect_subjects, main, sample_weights, train_model
from tests.synthetic_edf import write_synthetic_edf


def test_train_model_runs_one_epoch_without_crashing():
    rng = np.random.default_rng(0)
    X_train = rng.normal(size=(4, 10, 8)).astype(np.float32)
    y_train = rng.integers(0, 4, size=(4, 10))
    X_val = rng.normal(size=(2, 10, 8)).astype(np.float32)
    y_val = rng.integers(0, 4, size=(2, 10))

    model = train_model(X_train, y_train, X_val, y_val, n_classes=4, epochs=1, hidden_units=8)

    predictions = model(X_val, training=False)
    assert predictions.shape == (2, 10, 4)


def _write_dataset_subject(dataset_dir: Path, subject: str, mesaid: int, stages: list[int], truncate: bool = False) -> None:
    """Writes one subject's EDF, Profusion staging XML and actigraphy, plus
    its row in the actigraphy/PSG overlap file."""
    edf_dir = dataset_dir / "polysomnography" / "edfs"
    xml_dir = dataset_dir / "polysomnography" / "annotations-events-profusion"
    actigraphy_dir = dataset_dir / "actigraphy"
    overlap_csv = dataset_dir / "overlap" / "mesa-actigraphy-psg-overlap.csv"
    for directory in (edf_dir, xml_dir, actigraphy_dir, overlap_csv.parent):
        directory.mkdir(parents=True, exist_ok=True)

    edf_path = edf_dir / f"{subject}.edf"
    write_synthetic_edf(edf_path, duration_s=30 * len(stages), ecg_fs=256, resp_fs=32)
    if truncate:
        edf_path.write_bytes(edf_path.read_bytes()[: 1024])

    staging = "".join(f"<SleepStage>{code}</SleepStage>" for code in stages)
    (xml_dir / f"{subject}-profusion.xml").write_text(
        f'<?xml version="1.0"?><CMPStudyConfig><EpochLength>30</EpochLength>'
        f"<SleepStages>{staging}</SleepStages></CMPStudyConfig>",
        encoding="utf-8",
    )

    rows = ["mesaid,line,linetime,offwrist,activity,marker,wake,interval"]
    for index in range(len(stages)):
        rows.append(f"{mesaid},{100 + index},22:00:00,0,{index * 7},,,ACTIVE")
    (actigraphy_dir / f"{subject}.csv").write_text("\n".join(rows) + "\n", encoding="utf-8")

    header = "mesaid,line,linetime,starttime_psg\n" if not overlap_csv.exists() else ""
    with open(overlap_csv, "a", encoding="utf-8") as handle:
        handle.write(f"{header}{mesaid},100,22:00:00,21:59:59\n")


def test_main_runs_the_whole_pipeline_and_skips_unreadable_subjects(tmp_path):
    # Five usable subjects (enough for a 3/1/1 subject-level split) plus one
    # whose EDF is truncated, which is what a half-finished download looks
    # like: the run must report it and carry on, not die hours in.
    dataset_dir = tmp_path / "dataset"
    # Each night carries 8 more epochs than it needs: the first 4 have no full
    # HRV window and the last 4 no centred version, so both drop out.
    stage_patterns = [[0, 2, 2, 5], [0, 0, 2, 3], [2, 2, 5, 5], [0, 2, 3, 3], [0, 2, 2, 2]]
    for index, stages in enumerate(stage_patterns, start=1):
        _write_dataset_subject(dataset_dir, f"mesa-sleep-{index:04d}", index, [2, 2, 2, 2] + stages + [2, 2, 2, 2])
    _write_dataset_subject(dataset_dir, "mesa-sleep-0099", 99, [0, 2, 2, 5], truncate=True)

    output_dir = tmp_path / "artifacts"
    exit_code = main([
        "--dataset-dir", str(dataset_dir), "--output-dir", str(output_dir),
        "--epochs", "1", "--hidden-units", "4", "--no-noise", "--min-subjects", "5",
    ])

    assert exit_code == 0
    for name in ("model_step.tflite", "normalization_stats.json", "label_map.json", "model_version.txt", "golden.json", "report.json"):
        assert (output_dir / name).exists(), name
    report = json.loads((output_dir / "report.json").read_text())
    assert report["subjects_used"] == 5
    assert report["subjects_skipped"] == ["mesa-sleep-0099"]
    assert 0.0 <= report["accuracy"] <= 1.0
    assert len(report["confusion_matrix"]) == 4


def test_sample_weights_upweight_minority_classes_and_zero_the_padding():
    # Class weights are needed because Deep/REM are a minority
    # (5.8% and 10.3% of real MESA epochs). Keras rejects class_weight for
    # 3-D targets, so the weights come in as a per-timestep array -- which
    # must be 0 where build_sequences() padded, or padding would re-enter the
    # loss through the weights after being masked out of it.
    y = np.array([[0, 0, 0, 3], [0, 0, 3, 0]], dtype=np.int64)
    lengths = [4, 3]

    weights = sample_weights(y, lengths, n_classes=4)

    assert weights[1, 3] == 0.0, "padded timestep must carry no weight"
    assert weights[0, 3] > weights[0, 0], "the minority class must weigh more"
    assert weights[0, 0] == weights[1, 0], "same class, same weight"
    assert weights[0, 3] == weights[1, 2]


def test_main_refuses_a_dataset_too_small_to_fill_every_split(tmp_path, capsys):
    # Three subjects split 0.6/0.2 leaves the test split empty, which used to
    # die inside build_sequences() after all the feature extraction. And the
    # spec asks for a meaningful floor so an accidental run against a
    # half-finished download does not quietly train on nothing.
    dataset_dir = tmp_path / "dataset"
    for index in range(1, 4):
        _write_dataset_subject(dataset_dir, f"mesa-sleep-{index:04d}", index, [0, 2, 2, 5] * 3)

    exit_code = main([
        "--dataset-dir", str(dataset_dir), "--output-dir", str(tmp_path / "out"),
        "--epochs", "1", "--hidden-units", "4", "--no-noise",
    ])

    assert exit_code == 1
    assert not (tmp_path / "out" / "model.tflite").exists()
    assert "subject" in capsys.readouterr().err


def test_main_accepts_a_small_dataset_when_the_floor_is_lowered(tmp_path):
    dataset_dir = tmp_path / "dataset"
    for index in range(1, 6):
        _write_dataset_subject(dataset_dir, f"mesa-sleep-{index:04d}", index, [0, 2, 2, 5] * 3)

    exit_code = main([
        "--dataset-dir", str(dataset_dir), "--output-dir", str(tmp_path / "out"),
        "--epochs", "1", "--hidden-units", "4", "--no-noise", "--min-subjects", "5",
    ])

    assert exit_code == 0


def test_padding_from_unequal_night_lengths_never_reaches_the_metrics(tmp_path):
    # build_sequences() zero-pads every subject in a split up to the longest
    # night in THAT split, and a padded label reads as WAKE. Seven subjects
    # put two nights of different length in the test split, so the shorter one
    # really is padded -- with a single test subject there is no padding at all
    # and this test would prove nothing.
    dataset_dir = tmp_path / "dataset"
    # Every epoch is kept, with or without HRV: the scored length is the
    # written one.
    written = {1: 12, 2: 16, 3: 20, 4: 24, 5: 28, 6: 32, 7: 36}
    epoch_counts = dict(written)
    for index, count in written.items():
        _write_dataset_subject(dataset_dir, f"mesa-sleep-{index:04d}", index, [0, 2, 2, 5] * (count // 4))

    output_dir = tmp_path / "artifacts"
    assert main([
        "--dataset-dir", str(dataset_dir), "--output-dir", str(output_dir),
        "--epochs", "1", "--hidden-units", "4", "--no-noise", "--min-subjects", "7",
    ]) == 0

    report = json.loads((output_dir / "report.json").read_text())
    test_subjects = report["split_subject_ids"]["test"]
    lengths = [epoch_counts[int(subject.rsplit("-", 1)[1])] for subject in test_subjects]
    assert len(lengths) > 1 and len(set(lengths)) > 1, f"test split must hold unequal nights, got {lengths}"
    assert report["epochs_scored"] == sum(lengths)
    assert sum(sum(row) for row in report["confusion_matrix"]) == sum(lengths)


def test_cache_path_lets_a_second_run_skip_the_edfs_entirely(tmp_path):
    # Extracting features from 139 real EDFs costs ~20 minutes, which makes any
    # experiment on the model itself impractical. With --cache-path the frame
    # is written once and reused; proving it means deleting the EDFs and
    # getting the same run through.
    dataset_dir = tmp_path / "dataset"
    for index in range(1, 6):
        _write_dataset_subject(dataset_dir, f"mesa-sleep-{index:04d}", index, [0, 2, 2, 5] * 3)
    cache_path = tmp_path / "cache.csv"
    args = [
        "--dataset-dir", str(dataset_dir), "--output-dir", str(tmp_path / "out"),
        "--epochs", "1", "--hidden-units", "4", "--no-noise", "--min-subjects", "5",
        "--cache-path", str(cache_path),
    ]

    assert main(args) == 0
    assert cache_path.exists()

    for edf in (dataset_dir / "polysomnography" / "edfs").glob("*.edf"):
        edf.unlink()

    assert main(args) == 0


def test_class_weight_modes_trade_kappa_against_minority_recall():
    # Full balancing was costing ~0.12 of Cohen's kappa on the real dataset
    # (0.458 unweighted vs 0.320 balanced) while being what makes the minority
    # classes predictable at all, so the operating point has to be a choice,
    # not a constant. "sqrt" is the compromise: it moves the weights toward
    # balance without going all the way.
    y = np.array([[0, 0, 0, 0, 0, 0, 0, 3]], dtype=np.int64)
    lengths = [8]

    assert sample_weights(y, lengths, n_classes=4, mode="none") is None
    balanced = sample_weights(y, lengths, n_classes=4, mode="balanced")
    root = sample_weights(y, lengths, n_classes=4, mode="sqrt")

    rare, common = (0, 7), (0, 0)
    assert balanced[rare] > root[rare] > 1.0 > root[common] > balanced[common]
    assert root[rare] == pytest.approx(np.sqrt(balanced[rare]))


def test_subject_frame_is_trained_on_the_centred_hrv_window(tmp_path):
    # The device emits an HRV window that ends at the current epoch; the model
    # trains on the centred version, so every night loses its last 4 epochs
    # and the report states the shift used.
    dataset_dir = tmp_path / "dataset"
    stages = [0, 2, 2, 3, 3, 2, 5, 5, 2, 0, 2, 2, 3, 2]
    for index in range(1, 6):
        _write_dataset_subject(dataset_dir, f"mesa-sleep-{index:04d}", index, stages)

    subjects = collect_subjects(dataset_dir)
    frame = build_subject_frame(subjects[0], dataset_dir, None, seed=0)
    # Every epoch is kept: the model stages it with or without HRV. The first
    # full 270 s window closes at epoch 8, that is centred epoch 4: epochs 0-3
    # have no HRV, and the last 4 have no centred version. There hrvPresent is
    # 0 and every HRV column reads exactly 0.
    assert list(frame["epoch_index"]) == list(range(len(stages)))
    absent = list(range(4)) + list(range(len(stages) - 4, len(stages)))
    present = frame["hrvPresent"].to_numpy()
    assert [i for i, p in enumerate(present) if p == 0.0] == absent
    assert (frame.loc[frame["hrvPresent"] == 0.0, HRV_COLUMNS] == 0.0).all().all()
    assert not frame[HRV_COLUMNS].isna().any().any()

    output_dir = tmp_path / "artifacts"
    assert main([
        "--dataset-dir", str(dataset_dir), "--output-dir", str(output_dir),
        "--epochs", "1", "--hidden-units", "4", "--no-noise", "--min-subjects", "5",
    ]) == 0
    report = json.loads((output_dir / "report.json").read_text())
    assert report["hrv_centre_offset_epochs"] == 4


def test_parallel_extraction_gives_the_same_frame_as_the_serial_one(tmp_path):
    # Extraction is what costs ~20 minutes on the real dataset, on one core.
    # Spread over processes it must still give the same frame: same subjects,
    # same order, same per-subject noise seed.
    dataset_dir = tmp_path / "dataset"
    for index in range(1, 6):
        _write_dataset_subject(dataset_dir, f"mesa-sleep-{index:04d}", index, [0, 2, 2, 5] * 3)
    common = [
        "--dataset-dir", str(dataset_dir), "--epochs", "1", "--hidden-units", "4",
        "--min-subjects", "5",
    ]

    assert main([*common, "--output-dir", str(tmp_path / "serial"), "--workers", "1",
                 "--cache-path", str(tmp_path / "serial.csv")]) == 0
    assert main([*common, "--output-dir", str(tmp_path / "parallel"), "--workers", "3",
                 "--cache-path", str(tmp_path / "parallel.csv")]) == 0

    assert (tmp_path / "serial.csv").read_text() == (tmp_path / "parallel.csv").read_text()


def test_importing_train_does_not_load_tensorflow():
    # The extraction workers are spawned processes that import this module:
    # if it pulled TensorFlow in, each of them would pay its import and its
    # memory for nothing.
    import subprocess
    import sys

    code = "import sys, sleepstage.train; print('tensorflow' in sys.modules)"
    result = subprocess.run([sys.executable, "-c", code], capture_output=True, text=True, check=True)
    assert result.stdout.strip() == "False"


def test_train_writes_the_single_step_artefacts_and_the_parity(tmp_path):
    # The phone runs the model one epoch at a time: train must prove on a real
    # night that the single-step .tflite gives the same probabilities as the
    # trained model, and leave the golden file for the test on the phone.
    dataset_dir = tmp_path / "dataset"
    for index in range(1, 6):
        _write_dataset_subject(dataset_dir, f"mesa-sleep-{index:04d}", index, [0, 2, 2, 5] * 10)
    out = tmp_path / "out"

    assert main(["--dataset-dir", str(dataset_dir), "--output-dir", str(out), "--epochs", "1",
                 "--hidden-units", "4", "--no-noise", "--min-subjects", "5"]) == 0

    report = json.loads((out / "report.json").read_text())
    assert report["step_parity_max_abs_error"] <= 1e-4
    assert report["model_version"] == (out / "model_version.txt").read_text().strip()
    assert report["golden_subject"] == sorted(report["split_subject_ids"]["test"])[0]
    golden = json.loads((out / "golden.json").read_text())
    assert len(golden["inputs_raw"]) == len(golden["probabilities"]) == 30
    assert (out / "model_step.tflite").exists() and (out / "model.keras").exists()


def test_sleep_period_margin_reports_whole_test_nights_and_their_sleep_periods(tmp_path):
    dataset_dir = tmp_path / "dataset"
    for index in range(1, 6):
        _write_dataset_subject(dataset_dir, f"mesa-sleep-{index:04d}", index, [0] * 10 + [2, 2, 5, 3] * 5 + [0] * 10)
    out = tmp_path / "out"

    assert main(["--dataset-dir", str(dataset_dir), "--output-dir", str(out), "--epochs", "1",
                 "--hidden-units", "4", "--no-noise", "--min-subjects", "5", "--sleep-period-margin", "2"]) == 0

    report = json.loads((out / "report.json").read_text())
    assert set(report["split_sizes"]) == {"train", "val", "test"}
    assert report["epochs_scored"] == 40 * report["split_sizes"]["test"], "test nights are scored whole"
    cut = report["test_sleep_period"]
    assert cut["margin_epochs"] == 2 and cut["nights"] == report["split_sizes"]["test"]
    assert set(cut["real_hrv"]["per_class_f1"]) <= {"WAKE", "LIGHT", "DEEP", "REM"}
    assert 0.0 <= cut["without_hrv"]["balanced_accuracy"] <= 1.0


def test_failed_parity_leaves_no_shippable_model(tmp_path, monkeypatch):
    # An export that does not match the trained model must not look ready:
    # only the report (with the error) and model.keras are left, to find out why.
    import sleepstage.export

    monkeypatch.setattr(sleepstage.export, "step_parity_error", lambda *args: 0.5)
    dataset_dir = tmp_path / "dataset"
    for index in range(1, 6):
        _write_dataset_subject(dataset_dir, f"mesa-sleep-{index:04d}", index, [0, 2, 2, 5] * 10)
    out = tmp_path / "out"

    assert main(["--dataset-dir", str(dataset_dir), "--output-dir", str(out), "--epochs", "1",
                 "--hidden-units", "4", "--no-noise", "--min-subjects", "5"]) == 1

    assert json.loads((out / "report.json").read_text())["step_parity_max_abs_error"] == 0.5
    for name in ("model_step.tflite", "model_version.txt", "golden.json"):
        assert not (out / name).exists(), name
    assert (out / "model.keras").exists()


def test_unscored_epochs_do_not_make_an_aligned_subject_look_misaligned(tmp_path):
    # "Unscored" epochs (code 9) are epochs of the file all the same. The
    # alignment check counts the file's epochs, not the ones left after
    # removing them; the label still goes only on the scored ones.
    dataset_dir = tmp_path / "dataset"
    stages = [0, 2, 2, 3, 3, 2, 9, 9, 9, 2, 0, 2, 2, 3, 2]
    _write_dataset_subject(dataset_dir, "mesa-sleep-0001", 1, stages)

    subject = collect_subjects(dataset_dir)[0]
    frame = build_subject_frame(subject, dataset_dir, None, seed=0)

    assert not frame["epoch_index"].isin([6, 7, 8]).any()
    assert len(frame) > 0


def test_drop_hrv_runs_removes_about_the_rate_in_long_runs():
    n_nights, n, present_idx, hrv_idx = 3, 600, 0, [1, 2]
    X = np.ones((n_nights, n, 3), dtype=np.float32)
    dropped = drop_hrv_runs(X, [n] * n_nights, present_idx, hrv_idx, rate=0.5, rng=np.random.default_rng(1))
    assert (X == 1.0).all(), "the input is not modified"
    for night in dropped:
        removed = night[:, present_idx] == -1.0
        assert 0.4 <= removed.mean() <= 0.6
        assert (night[removed][:, hrv_idx] == 0.0).all()
        runs, length = [], 0
        for r in removed:
            if r:
                length += 1
            elif length:
                runs.append(length)
                length = 0
        if length:
            runs.append(length)
        assert min(runs) >= 10


def test_drop_hrv_runs_leaves_padding_and_absent_epochs_alone():
    X = np.zeros((1, 100, 3), dtype=np.float32)
    X[0, :50] = 1.0
    dropped = drop_hrv_runs(X, [50], 0, [1, 2], rate=1.0, rng=np.random.default_rng(0))
    assert (dropped[0, :50, 0] == -1.0).all()
    assert (dropped[0, 50:] == 0.0).all()


def test_drop_hrv_runs_at_rate_one_drops_every_epoch_with_hrv():
    X = np.ones((2, 600, 3), dtype=np.float32)
    for seed in range(5):
        dropped = drop_hrv_runs(X, [600, 600], 0, [1, 2], rate=1.0, rng=np.random.default_rng(seed))
        assert (dropped[:, :, 0] == -1.0).all()


def test_sleep_period_margin_trims_training_but_scores_test_nights_whole_and_cut():
    import pandas as pd
    from sleepstage.dataset import EPOCH_FEATURE_COLUMNS
    from sleepstage.train import SLEEP_PERIOD_SUFFIX, _prepare

    rng = np.random.default_rng(0)
    labels = [0] * 40 + [1] * 20 + [0] * 40

    def night(subject: str) -> pd.DataFrame:
        frame = pd.DataFrame(rng.normal(size=(100, len(EPOCH_FEATURE_COLUMNS))), columns=EPOCH_FEATURE_COLUMNS)
        frame["hrvPresent"] = 1.0
        return frame.assign(subject_id=subject, epoch_index=range(100), label=labels)

    everything = pd.concat([night(f"mesa-{i}") for i in range(10)], ignore_index=True)
    whole = _prepare(everything, 7, 10)
    cut = _prepare(everything, 7, 10, sleep_period_margin=5)
    for name in ("train", "val", "test"):
        assert cut.splits[name] == whole.splits[name]
    assert cut.sequences["train"][2] == [30] * len(cut.splits["train"])
    assert cut.sequences["val"][2] == [30] * len(cut.splits["val"])
    assert cut.sequences["test"][2] == [100] * len(cut.splits["test"])
    assert cut.splits["test_sleep_period"] == [s + SLEEP_PERIOD_SUFFIX for s in cut.splits["test"]]
    assert cut.sequences["test_sleep_period"][2] == [30] * len(cut.splits["test"])


def test_sleep_period_margin_skips_the_cut_test_split_when_no_test_night_has_sleep():
    import pandas as pd
    from sleepstage.dataset import EPOCH_FEATURE_COLUMNS
    from sleepstage.train import _prepare

    rng = np.random.default_rng(0)
    frame = pd.DataFrame(rng.normal(size=(10 * 50, len(EPOCH_FEATURE_COLUMNS))), columns=EPOCH_FEATURE_COLUMNS)
    frame["hrvPresent"] = 1.0
    frame = frame.assign(subject_id=[f"mesa-{i // 50}" for i in range(500)], epoch_index=[i % 50 for i in range(500)], label=1)
    test = _prepare(frame, 7, 10).splits["test"]
    frame.loc[frame["subject_id"].isin(test), "label"] = 0
    prepared = _prepare(frame, 7, 10, sleep_period_margin=5)
    assert "test_sleep_period" not in prepared.splits
    assert prepared.sequences["test"][2] == [50] * len(prepared.splits["test"])


def test_trim_to_sleep_period_keeps_the_margin_around_first_and_last_sleep():
    import pandas as pd
    from sleepstage.train import trim_to_sleep_period

    labels = [0] * 50 + [1, 2, 0, 3] + [0] * 50
    night = pd.DataFrame({"subject_id": "a", "epoch_index": range(len(labels)), "label": labels})
    other = pd.DataFrame({"subject_id": "b", "epoch_index": range(5), "label": [0] * 5})
    out = trim_to_sleep_period(pd.concat([night, other]), margin_epochs=20)
    kept = out[out["subject_id"] == "a"]["epoch_index"].tolist()
    assert kept == list(range(30, 74))
    assert out[out["subject_id"] == "b"].empty, "a night without sleep has no sleep period"


def test_extra_subjects_join_the_training_split_only_and_leave_the_others_as_they_were():
    import numpy as np
    import pandas as pd
    from sleepstage.dataset import EPOCH_FEATURE_COLUMNS
    from sleepstage.train import _prepare

    rng = np.random.default_rng(0)

    def night(subject: str) -> pd.DataFrame:
        frame = pd.DataFrame(rng.normal(size=(30, len(EPOCH_FEATURE_COLUMNS))), columns=EPOCH_FEATURE_COLUMNS)
        frame["hrvPresent"] = 1.0
        return frame.assign(subject_id=subject, epoch_index=range(30), label=rng.integers(0, 4, 30))

    main = pd.concat([night(f"mesa-{i}") for i in range(10)], ignore_index=True)
    extra = pd.concat([night(f"cinc-{i}") for i in range(3)], ignore_index=True)
    alone = _prepare(main, 7, 10)
    joined = _prepare(main, 7, 10, extra=extra)
    assert joined.splits["val"] == alone.splits["val"] and joined.splits["test"] == alone.splits["test"]
    assert joined.splits["train"] == alone.splits["train"] + ["cinc-0", "cinc-1", "cinc-2"]
