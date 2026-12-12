"""Training loop for the sleep-stage GRU, plus the CLI that builds the
whole dataset from a local MESA download, trains, evaluates on a held-out
subject split and exports the TFLite artifacts.

TensorFlow is imported inside the functions that use it, not here: feature
extraction runs in spawned worker processes that import this module, and each
of them would otherwise load TensorFlow for nothing."""

from __future__ import annotations

import argparse
import multiprocessing
import os
from concurrent.futures import ProcessPoolExecutor
import json
import sys
from dataclasses import dataclass
from pathlib import Path

import numpy as np
import pandas as pd

from sleepstage.actigraphy import movement_flags_for_subject
from sleepstage.dataset import (
    EPOCH_FEATURE_COLUMNS,
    HRV_COLUMNS,
    HRV_PRESENT_COLUMN,
    PER_NIGHT_COLUMNS,
    finish_inputs,
    normalize_per_night,
    apply_normalization,
    build_sequences,
    constant_features,
    fit_normalization,
    split_subjects,
)
from sleepstage.evaluate import evaluate
from sleepstage.features import (
    HRV_WINDOW_CENTRE_OFFSET_EPOCHS,
    extract_epoch_features,
    centred_with_presence,
)
from sleepstage.labels import SleepClass, map_to_four_class, parse_profusion_xml
from sleepstage.noise_injection import NoiseProfile, calibrate_from_fixtures

# ml/src/sleepstage/train.py -> the research/ sibling of SleepMaster/
_RESEARCH_DIR = Path(__file__).resolve().parents[4] / "research"
DEFAULT_DATASET_DIR = _RESEARCH_DIR / "mesa-dataset"
DEFAULT_FIXTURES_DIR = _RESEARCH_DIR / "core-test-fixtures"
# How far the EDF's epoch count may differ from the scored epoch count before
# the subject is treated as misaligned rather than merely trimmed.
EPOCH_COUNT_TOLERANCE = 2
# Epochs of a real night written to golden.json for the on-device parity test.
GOLDEN_EPOCHS = 30
# Largest step-vs-sequence probability difference an export may ship with.
STEP_PARITY_TOLERANCE = 1e-4


CLASS_WEIGHT_MODES = ("none", "sqrt", "balanced")


def sample_weights(
    y: np.ndarray, lengths: list[int], n_classes: int = 4, mode: str = "sqrt"
) -> np.ndarray | None:
    """Per-timestep weights for the loss. Padded timesteps get 0.0, so padding
    cannot re-enter the loss through the weights after Masking removed it.

    The mode is a real trade-off, measured on the 139-subject MESA set with
    the device's own features: "none" gives Cohen's kappa 0.458 but REM F1
    0.053 (good agreement, useless hypnogram), "balanced" gives kappa 0.320
    with balanced accuracy 0.540, and "sqrt" -- the square root of the
    balanced weights -- sits between them. Spec section 8 asks for class
    weights because Deep and REM are a small minority; it does not ask to pay
    0.14 of kappa for them, hence the choice is explicit."""
    if mode not in CLASS_WEIGHT_MODES:
        raise ValueError(f"unknown class-weight mode {mode!r}, expected one of {CLASS_WEIGHT_MODES}")
    if mode == "none":
        return None

    mask = np.zeros(y.shape, dtype=np.float64)
    for row, length in enumerate(lengths):
        mask[row, :length] = 1.0

    weights = np.zeros(y.shape, dtype=np.float64)
    real = mask > 0.0
    counts = np.array([float(((y == c) & real).sum()) for c in range(n_classes)])
    present = counts > 0.0
    balanced = np.zeros(n_classes, dtype=np.float64)
    balanced[present] = counts[present].sum() / (present.sum() * counts[present])
    if mode == "sqrt":
        balanced = np.sqrt(balanced)
    for c in range(n_classes):
        weights[(y == c) & real] = balanced[c]
    return weights


# Runs of epochs whose HRV is removed in training: on the phone HRV goes
# missing for minutes at a time, not one epoch here and there.
HRV_DROP_RUN_EPOCHS = (10, 60)
# hrvPresent 0 after its (0.5, 0.5) normalisation.
HRV_ABSENT_INPUT = -1.0


def drop_hrv_runs(
    X: np.ndarray, lengths: list[int], present_idx: int, hrv_idx: list[int], rate: float, rng
) -> np.ndarray:
    """A copy of the normalised sequences [X] where, in each night, runs of
    HRV_DROP_RUN_EPOCHS epochs lose their HRV (normalised hrvPresent -1, the
    HRV columns 0) until about [rate] of the night's epochs with HRV have
    none. Padding and epochs already without HRV are left as they are."""
    out = X.copy()
    lo, hi = HRV_DROP_RUN_EPOCHS
    for night, n in enumerate(lengths):
        present = out[night, :n, present_idx] > 0.0
        target = int(round(rate * present.sum()))
        if target == 0:
            continue
        if n <= lo or target >= present.sum():
            # Random runs need not cover every epoch: at rate 1.0 drop them all.
            removed = present
        else:
            removed = np.zeros(n, dtype=bool)
            for _ in range(10 * n):
                remaining = target - int((removed & present).sum())
                if remaining <= 0:
                    break
                length = int(rng.integers(lo, hi + 1))
                length = max(lo, min(length, remaining))
                start = int(rng.integers(0, n - length + 1))
                removed[start : start + length] = True
            removed &= present
        out[night, :n][removed, present_idx] = HRV_ABSENT_INPUT
        for column in hrv_idx:
            out[night, :n][removed, column] = 0.0
    return out


# The subject splits; "test_sleep_period" is the test nights again, cut.
MAIN_SPLITS = ("train", "val", "test")
# A test night cut to its sleep period is scored as a night of its own.
SLEEP_PERIOD_SUFFIX = "#sleep-period"


def trim_to_sleep_period(frame: pd.DataFrame, margin_epochs: int) -> pd.DataFrame:
    """Each night cut to its sleep period: from [margin_epochs] before the
    first epoch scored as sleep to [margin_epochs] after the last one. MESA
    records hours of wake around the night; a phone session starts with the
    sleeper already in bed. A night with no sleep is dropped."""
    kept = []
    for _, night in frame.groupby("subject_id", sort=False):
        night = night.sort_values("epoch_index")
        asleep = night.loc[night["label"] != int(SleepClass.WAKE), "epoch_index"]
        if asleep.empty:
            continue
        first, last = asleep.min() - margin_epochs, asleep.max() + margin_epochs
        kept.append(night[(night["epoch_index"] >= first) & (night["epoch_index"] <= last)])
    return pd.concat(kept, ignore_index=True) if kept else frame.iloc[0:0]


def train_model(
    X_train: np.ndarray,
    y_train: np.ndarray,
    X_val: np.ndarray,
    y_val: np.ndarray,
    n_classes: int = 4,
    epochs: int = 20,
    hidden_units: int = 64,
    train_sample_weight: np.ndarray | None = None,
    val_sample_weight: np.ndarray | None = None,
) -> tf.keras.Model:
    import tensorflow as tf

    from sleepstage.model import build_model

    model = build_model(n_features=X_train.shape[-1], n_classes=n_classes, hidden_units=hidden_units)
    model.compile(
        optimizer="adam",
        loss=tf.keras.losses.SparseCategoricalCrossentropy(),
        metrics=["sparse_categorical_accuracy"],
    )
    model.fit(
        X_train,
        y_train,
        sample_weight=train_sample_weight,
        validation_data=(X_val, y_val) if val_sample_weight is None else (X_val, y_val, val_sample_weight),
        epochs=epochs,
        callbacks=[tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=5, restore_best_weights=True)],
        verbose=2,
    )
    return model


@dataclass(frozen=True)
class SubjectPaths:
    subject_id: str
    edf: Path
    annotation: Path


def collect_subjects(dataset_dir: Path) -> list[SubjectPaths]:
    """Every subject with an EDF, a Profusion staging file and actigraphy --
    the three inputs a training row needs. Subjects missing any of them are
    simply not in the list (MESA has more EDFs than actigraphy files)."""
    dataset_dir = Path(dataset_dir)
    edf_dir = dataset_dir / "polysomnography" / "edfs"
    annotation_dir = dataset_dir / "polysomnography" / "annotations-events-profusion"
    subjects = []
    for edf in sorted(edf_dir.glob("*.edf")):
        annotation = annotation_dir / f"{edf.stem}-profusion.xml"
        if annotation.exists() and (dataset_dir / "actigraphy" / f"{edf.stem}.csv").exists():
            subjects.append(SubjectPaths(subject_id=edf.stem, edf=edf, annotation=annotation))
    return subjects


def labels_frame(annotation_path: Path) -> tuple[pd.DataFrame, int]:
    """Epoch -> 4-class label, dropping the codes map_to_four_class rejects
    (9 = unscored in the real files), and how many epochs the file holds
    before that: the count to check the recording's length against."""
    rows = []
    staging = list(parse_profusion_xml(annotation_path.read_text(encoding="utf-8", errors="replace")))
    for epoch_index, raw_code in staging:
        sleep_class = map_to_four_class(raw_code)
        if sleep_class is not None:
            rows.append({"epoch_index": epoch_index, "label": int(sleep_class)})
    return pd.DataFrame(rows, columns=["epoch_index", "label"]), len(staging)


def build_subject_frame(
    subject: SubjectPaths, dataset_dir: Path, noise_profile: NoiseProfile | None, seed: int
) -> pd.DataFrame:
    """One subject-night of labelled feature rows. Raises OSError/ValueError
    for an unreadable or channel-less recording; the caller decides to skip."""
    features = extract_epoch_features(
        subject.edf,
        epoch_seconds=30,
        noise_profile=noise_profile,
        rng=np.random.default_rng(seed),
        movement_flags=movement_flags_for_subject(dataset_dir, subject.subject_id),
    )
    labels, epochs_in_file = labels_frame(subject.annotation)
    # An inner join would quietly absorb a disagreement between how many
    # epochs the recording holds and how many were scored; past a couple of
    # epochs that is a sign the two files are not aligned at all, and a
    # misaligned subject teaches the model wrong labels without ever failing.
    # Compared with every epoch of the staging file, unscored ones included:
    # those are real epochs, only without a label.
    if abs(len(features) - epochs_in_file) > EPOCH_COUNT_TOLERANCE:
        raise ValueError(
            f"{len(features)} feature epochs against {epochs_in_file} staged epochs "
            f"(tolerance {EPOCH_COUNT_TOLERANCE}): refusing to align them"
        )
    # The device's HRV window ends at the current epoch; the model learns the
    # centred version, so the HRV columns move back by the centre offset.
    # Every epoch is staged, with or without HRV: where the centred window was
    # not usable (or does not exist, the last 4 epochs) hrvPresent is 0 and
    # the HRV columns read exactly 0, as the phone feeds them.
    centred = centred_with_presence(features)
    merged = centred.merge(labels, on="epoch_index", how="inner")
    merged.insert(0, "subject_id", subject.subject_id)
    return merged


def _extract_subject(
    job: tuple[SubjectPaths, Path, NoiseProfile | None, int],
) -> tuple[str, pd.DataFrame | None, str | None]:
    """One extraction job, run in a worker process: the frame, or why the
    subject was skipped, so the parent reports it exactly as before."""
    subject, dataset_dir, noise_profile, seed = job
    try:
        return subject.subject_id, build_subject_frame(subject, dataset_dir, noise_profile, seed), None
    except (OSError, ValueError) as exc:
        return subject.subject_id, None, f"{type(exc).__name__}: {exc}"


def extract_subject_frames(
    subjects: list[SubjectPaths], dataset_dir: Path, noise_profile: NoiseProfile | None, seed: int, workers: int
):
    """Yields (subject_id, frame or None, error or None) in subject order. Each
    subject keeps its own noise seed (seed + its index), so the result does not
    depend on how many workers ran it. Workers are spawned, not forked: by the
    time this runs the parent may hold TensorFlow's threads, and fork copies
    their locks."""
    jobs = [(subject, dataset_dir, noise_profile, seed + index) for index, subject in enumerate(subjects)]
    if workers <= 1:
        yield from map(_extract_subject, jobs)
        return
    with ProcessPoolExecutor(max_workers=workers, mp_context=multiprocessing.get_context("spawn")) as pool:
        yield from pool.map(_extract_subject, jobs)


def _flatten_without_padding(y: np.ndarray, lengths: list[int]) -> np.ndarray:
    """build_sequences() zero-pads short nights, and a padded label reads as
    WAKE -- including it would silently inflate every metric, so the real
    length of each subject-night is what gets scored."""
    return np.concatenate([row[:length] for row, length in zip(y, lengths)])


def _parse_args(argv: list[str] | None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Build the MESA training set, train the sleep-stage GRU, evaluate and export it.")
    parser.add_argument("--dataset-dir", type=Path, default=DEFAULT_DATASET_DIR)
    parser.add_argument("--fixtures-dir", type=Path, default=DEFAULT_FIXTURES_DIR)
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--epochs", type=int, default=20)
    parser.add_argument("--hidden-units", type=int, default=64)
    parser.add_argument("--limit", type=int, default=0, help="use at most N subjects (0 = all)")
    parser.add_argument("--seed", type=int, default=20260807)
    parser.add_argument(
        "--split-seed",
        type=int,
        default=None,
        help="seed of the train/val/test split (default: --seed); fix it to train ensemble members on one split",
    )
    parser.add_argument("--no-noise", action="store_true", help="skip the calibrated hardware-noise injection")
    parser.add_argument(
        "--class-weight",
        choices=CLASS_WEIGHT_MODES,
        default="sqrt",
        help="how hard to balance the loss: none maximises Cohen's kappa but barely predicts REM, "
        "balanced maximises balanced accuracy, sqrt is in between (default)",
    )
    parser.add_argument(
        "--cache-path",
        type=Path,
        default=None,
        help="CSV file to read the extracted feature/label frame from, or write it to on the first run "
        "(extraction over the real dataset costs ~20 minutes, which makes model experiments impractical)",
    )
    parser.add_argument(
        "--extra-cache",
        type=Path,
        action="append",
        default=[],
        help="feature cache of another dataset (e.g. sleepstage.cinc), added to the training split only; repeatable",
    )
    parser.add_argument(
        "--sleep-period-margin",
        type=int,
        default=None,
        help="train on each night's sleep period only, with this many epochs of margin (default: whole night); "
        "the test split is scored on whole nights, comparable with the acceptance bars, and on sleep periods too",
    )
    parser.add_argument(
        "--no-per-night",
        action="store_true",
        help="skip the per-night median/IQR step: base features get the global z-score only",
    )
    parser.add_argument(
        "--hrv-dropout",
        type=float,
        default=0.5,
        help="fraction of each training night's epochs with HRV that lose it, in runs (1.0 = a base-only model)",
    )
    parser.add_argument(
        "--min-subjects",
        type=int,
        default=50,
        help="refuse to train below this many usable subjects (lower it deliberately for a pilot)",
    )
    parser.add_argument(
        "--workers",
        type=int,
        default=os.cpu_count() or 1,
        help="processes for feature extraction, one subject each (default: all cores; 1 = in-process)",
    )
    return parser.parse_args(argv)


@dataclass
class _FeatureFrame:
    """Every subject's epochs with features and labels, as training reads them."""

    everything: pd.DataFrame
    subject_count: int
    skipped: list[str]


def _load_feature_frame(args: argparse.Namespace) -> _FeatureFrame | None:
    """From the cache when there is one, else extracted from the dataset; None if too few subjects."""
    if args.cache_path is not None and args.cache_path.exists():
        cached = pd.read_csv(args.cache_path)
        print(f"feature frame read from the cache {args.cache_path}: {len(cached)} epochs")
        return _FeatureFrame(cached, cached["subject_id"].nunique(), [])

    subjects = collect_subjects(args.dataset_dir)
    if args.limit:
        subjects = subjects[: args.limit]
    if len(subjects) < args.min_subjects:
        print(
            f"only {len(subjects)} usable subject(s) under {args.dataset_dir}, "
            f"--min-subjects is {args.min_subjects}: refusing to train on a sample this small",
            file=sys.stderr,
        )
        return None

    skipped: list[str] = []
    noise_profile = None if args.no_noise else calibrate_from_fixtures(args.fixtures_dir)
    frames = []
    for subject_id, frame, error in extract_subject_frames(
        subjects, args.dataset_dir, noise_profile, args.seed, args.workers
    ):
        if frame is None:
            print(f"{subject_id}: skipped ({error})", file=sys.stderr)
            skipped.append(subject_id)
        else:
            frames.append(frame)
    if len(frames) < args.min_subjects:
        print(
            f"only {len(frames)} of {len(subjects)} subject(s) could be read, --min-subjects is {args.min_subjects}",
            file=sys.stderr,
        )
        return None
    everything = pd.concat(frames, ignore_index=True)
    if args.cache_path is not None:
        args.cache_path.parent.mkdir(parents=True, exist_ok=True)
        everything.to_csv(args.cache_path, index=False)
        print(f"feature frame written to the cache: {args.cache_path}")
    return _FeatureFrame(everything, len(frames), skipped)


@dataclass
class _Prepared:
    """The normalized data split by subject, as padded sequences per split."""

    splits: dict[str, list[str]]
    stats: dict
    train_features: pd.DataFrame
    normalized: pd.DataFrame
    sequences: dict[str, tuple[np.ndarray, np.ndarray, list[int]]]
    per_night_columns: list[str]


def _prepare(
    everything: pd.DataFrame,
    seed: int,
    subject_count: int,
    per_night_columns: list[str] = PER_NIGHT_COLUMNS,
    extra: pd.DataFrame | None = None,
    sleep_period_margin: int | None = None,
) -> _Prepared | None:
    """extra: nights from other datasets, added to the training split only,
    so validation and test stay the same subjects with or without them.
    sleep_period_margin: train and validation nights cut to their sleep
    period; the test nights stay whole ("test") and are also cut, as their
    own nights, into a "test_sleep_period" split."""
    splits = split_subjects(sorted(everything["subject_id"].unique().tolist()), train_frac=0.6, val_frac=0.2, seed=seed)
    empty = [name for name, ids in splits.items() if not ids]
    if empty:
        print(f"split(s) {empty} came out empty with {subject_count} subject(s): need at least 4", file=sys.stderr)
        return None
    if sleep_period_margin is not None:
        in_test = everything["subject_id"].isin(splits["test"])
        test_rows = everything[in_test]
        test_cut = trim_to_sleep_period(test_rows, sleep_period_margin)
        test_cut = test_cut.assign(subject_id=test_cut["subject_id"] + SLEEP_PERIOD_SUFFIX)
        if len(test_cut):
            splits["test_sleep_period"] = list(dict.fromkeys(test_cut["subject_id"]))
        everything = pd.concat(
            [trim_to_sleep_period(everything[~in_test], sleep_period_margin), test_rows, test_cut], ignore_index=True
        )
    if extra is not None and len(extra):
        splits["train"] = splits["train"] + list(dict.fromkeys(extra["subject_id"]))
        everything = pd.concat([everything, extra[everything.columns]], ignore_index=True)
    per_night = normalize_per_night(everything, "subject_id", per_night_columns)
    train_features = per_night[per_night["subject_id"].isin(splits["train"])][EPOCH_FEATURE_COLUMNS]
    stats = fit_normalization(train_features)
    normalized = everything.copy()
    normalized[EPOCH_FEATURE_COLUMNS] = finish_inputs(per_night[EPOCH_FEATURE_COLUMNS], stats)

    sequences = {}
    for name, subject_ids in splits.items():
        part = normalized[normalized["subject_id"].isin(subject_ids)]
        X, y, order = build_sequences(part, "subject_id", "epoch_index", "label", EPOCH_FEATURE_COLUMNS)
        lengths = [int((part["subject_id"] == s).sum()) for s in order]
        sequences[name] = (X, y, lengths)
    return _Prepared(splits, stats, train_features, normalized, sequences, list(per_night_columns))


def _train(prepared: _Prepared, args: argparse.Namespace):
    X_train, y_train, train_lengths = prepared.sequences["train"]
    X_val, y_val, val_lengths = prepared.sequences["val"]
    # The train split learns to stage without HRV too; validation keeps its
    # real HRV, so early stopping watches the phone's usual case.
    X_train = drop_hrv_runs(
        X_train, train_lengths, *_hrv_indices(), rate=args.hrv_dropout, rng=np.random.default_rng(args.seed)
    )
    return train_model(
        X_train,
        y_train,
        X_val,
        y_val,
        n_classes=len(SleepClass),
        epochs=args.epochs,
        hidden_units=args.hidden_units,
        train_sample_weight=sample_weights(y_train, train_lengths, len(SleepClass), mode=args.class_weight),
        val_sample_weight=sample_weights(y_val, val_lengths, len(SleepClass), mode=args.class_weight),
    )


def _hrv_indices() -> tuple[int, list[int]]:
    return EPOCH_FEATURE_COLUMNS.index(HRV_PRESENT_COLUMN), [EPOCH_FEATURE_COLUMNS.index(c) for c in HRV_COLUMNS]


def _without_hrv(X: np.ndarray, lengths: list[int]) -> np.ndarray:
    """Every real epoch as if HRV were never available; padding stays 0."""
    present_idx, hrv_idx = _hrv_indices()
    out = X.copy()
    for night, n in enumerate(lengths):
        out[night, :n, present_idx] = HRV_ABSENT_INPUT
        out[night, :n, hrv_idx] = 0.0
    return out


def _evaluate_on_test(model, prepared: _Prepared, hrv: bool = True, split: str = "test"):
    X_test, y_test, test_lengths = prepared.sequences[split]
    if not hrv:
        X_test = _without_hrv(X_test, test_lengths)
    predictions = np.argmax(model.predict(X_test, verbose=0), axis=-1)
    return evaluate(
        _flatten_without_padding(y_test, test_lengths),
        _flatten_without_padding(predictions, test_lengths),
        n_classes=len(SleepClass),
    )


def _export(model, prepared: _Prepared, everything: pd.DataFrame, label_map: dict, output_dir: Path):
    """Exports the model and checks it on a held-out night; returns (version, parity error, golden subject)."""
    output_dir.mkdir(parents=True, exist_ok=True)
    from sleepstage.export import MODEL_FILE, export_model, step_parity_error, write_golden

    model_version = export_model(
        model, prepared.stats, label_map, output_dir,
        feature_order=EPOCH_FEATURE_COLUMNS, constant_features=constant_features(prepared.train_features),
        per_night_columns=prepared.per_night_columns,
    )
    model.save(output_dir / "model.keras")

    # The phone steps the exported model one epoch at a time; prove on a real
    # held-out night that this gives the trained model's probabilities, and
    # leave the first epochs of that night, raw, as the phone's own fixture.
    X_test, _, test_lengths = prepared.sequences["test"]
    _, _, test_order = build_sequences(
        prepared.normalized[prepared.normalized["subject_id"].isin(prepared.splits["test"])],
        "subject_id", "epoch_index", "label", EPOCH_FEATURE_COLUMNS,
    )
    golden_subject = test_order[0]
    golden_index = test_order.index(golden_subject)
    parity_error = step_parity_error(
        model, output_dir / MODEL_FILE, X_test[golden_index, : test_lengths[golden_index]]
    )
    raw_night = everything[everything["subject_id"] == golden_subject].sort_values("epoch_index")
    write_golden(
        model,
        output_dir / MODEL_FILE,
        raw_night[EPOCH_FEATURE_COLUMNS].to_numpy(dtype=np.float64)[:GOLDEN_EPOCHS],
        prepared.stats,
        EPOCH_FEATURE_COLUMNS,
        model_version,
        output_dir / "golden.json",
        prepared.per_night_columns,
    )
    return model_version, parity_error, golden_subject


def main(argv: list[str] | None = None) -> int:
    args = _parse_args(argv)
    frame = _load_feature_frame(args)
    if frame is None:
        return 1
    per_night_columns = [] if args.no_per_night else PER_NIGHT_COLUMNS
    extra = None
    if args.extra_cache:
        extra = pd.concat([pd.read_csv(path) for path in args.extra_cache], ignore_index=True)
        if args.sleep_period_margin is not None:
            extra = trim_to_sleep_period(extra, args.sleep_period_margin)
        print(f"extra training nights: {extra['subject_id'].nunique()} ({len(extra)} epochs)")
    prepared = _prepare(
        frame.everything, args.seed if args.split_seed is None else args.split_seed, frame.subject_count, per_night_columns, extra, args.sleep_period_margin
    )
    if prepared is None:
        return 1
    model = _train(prepared, args)
    label_map = {int(member): member.name for member in SleepClass}
    report = _evaluate_on_test(model, prepared)
    report_without_hrv = _evaluate_on_test(model, prepared, hrv=False)
    sleep_period = None
    if "test_sleep_period" in prepared.sequences:
        sleep_period = {
            "margin_epochs": args.sleep_period_margin,
            "nights": len(prepared.splits["test_sleep_period"]),
            **{
                key: {
                    "accuracy": r.accuracy,
                    "balanced_accuracy": r.balanced_accuracy,
                    "cohens_kappa": r.cohens_kappa,
                    "per_class_f1": {label_map[k]: v for k, v in r.per_class_f1.items()},
                }
                for key, r in (
                    ("real_hrv", _evaluate_on_test(model, prepared, split="test_sleep_period")),
                    ("without_hrv", _evaluate_on_test(model, prepared, hrv=False, split="test_sleep_period")),
                )
            },
        }

    model_version, parity_error, golden_subject = _export(model, prepared, frame.everything, label_map, args.output_dir)
    test_lengths = prepared.sequences["test"][2]
    (args.output_dir / "report.json").write_text(
        json.dumps(
            {
                "accuracy": report.accuracy,
                "balanced_accuracy": report.balanced_accuracy,
                "cohens_kappa": report.cohens_kappa,
                "confusion_matrix": report.confusion_matrix.tolist(),
                "per_class_f1": {label_map[k]: v for k, v in report.per_class_f1.items()},
                "subjects_used": frame.subject_count,
                "subjects_skipped": frame.skipped,
                "split_sizes": {name: len(prepared.splits[name]) for name in MAIN_SPLITS},
                "split_subject_ids": {name: list(prepared.splits[name]) for name in MAIN_SPLITS},
                "epochs_scored": int(sum(test_lengths)),
                "training_epochs_requested": args.epochs,
                "noise_injected": not args.no_noise,
                "class_weight_mode": args.class_weight,
                "hrv_centre_offset_epochs": HRV_WINDOW_CENTRE_OFFSET_EPOCHS,
                "model_version": model_version,
                "step_parity_max_abs_error": parity_error,
                "golden_subject": golden_subject,
                "hrv_dropout": args.hrv_dropout,
                "without_hrv": {
                    "accuracy": report_without_hrv.accuracy,
                    "balanced_accuracy": report_without_hrv.balanced_accuracy,
                    "cohens_kappa": report_without_hrv.cohens_kappa,
                    "per_class_f1": {label_map[k]: v for k, v in report_without_hrv.per_class_f1.items()},
                },
                "test_sleep_period": sleep_period,
            },
            indent=2,
        )
    )
    for title, r in (("real HRV", report), ("HRV absent", report_without_hrv)):
        print(f"== {title}")
        print(
            f"accuracy {r.accuracy:.3f}  balanced accuracy {r.balanced_accuracy:.3f}  "
            f"kappa {r.cohens_kappa:.3f}  (literature reference: kappa 0.4-0.6)"
        )
        print("per-class F1: " + "  ".join(f"{label_map[k]}={v:.3f}" for k, v in r.per_class_f1.items()))
    if sleep_period is not None:
        print(
            "== test nights cut to the sleep period: balanced accuracy "
            f"real HRV {sleep_period['real_hrv']['balanced_accuracy']:.3f}, "
            f"HRV absent {sleep_period['without_hrv']['balanced_accuracy']:.3f}"
        )
    print(f"confusion matrix (rows = true {[m.name for m in SleepClass]}):\n{report.confusion_matrix}")
    print(f"model {model_version}, step/sequence parity on {golden_subject}: max |diff| {parity_error:.2e}")
    if parity_error > STEP_PARITY_TOLERANCE:
        from sleepstage.export import MODEL_FILE  # imported late, like in _export: it loads TensorFlow

        print(
            f"the exported step model differs from the trained one by {parity_error:.2e} "
            f"(tolerance {STEP_PARITY_TOLERANCE}): do not ship it",
            file=sys.stderr,
        )
        # Leave nothing that looks shippable; the report and model.keras stay
        # for the diagnosis.
        for name in (MODEL_FILE, "model_version.txt", "golden.json"):
            (args.output_dir / name).unlink(missing_ok=True)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
