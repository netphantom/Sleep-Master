import numpy as np
import pytest
import pandas as pd

from sleepstage.dataset import (
    EPOCH_FEATURE_COLUMNS,
    apply_normalization,
    build_sequences,
    fit_normalization,
    normalize_per_night,
    model_inputs,
    HRV_COLUMNS,
    split_subjects,
)


def test_split_subjects_is_disjoint_and_covers_all():
    subjects = [f"s{i}" for i in range(20)]
    split = split_subjects(subjects, train_frac=0.6, val_frac=0.2, seed=1)

    all_assigned = split["train"] + split["val"] + split["test"]
    assert sorted(all_assigned) == sorted(subjects)
    assert set(split["train"]).isdisjoint(split["val"])
    assert set(split["train"]).isdisjoint(split["test"])
    assert set(split["val"]).isdisjoint(split["test"])
    assert len(split["train"]) == 12  # 60% of 20


def test_split_subjects_is_deterministic_given_seed():
    subjects = [f"s{i}" for i in range(20)]
    split_a = split_subjects(subjects, 0.6, 0.2, seed=1)
    split_b = split_subjects(subjects, 0.6, 0.2, seed=1)
    assert split_a == split_b


def test_normalization_fit_on_train_only():
    train_df = pd.DataFrame({"heartRateBpmMean": [50.0, 60.0, 70.0]})
    val_df = pd.DataFrame({"heartRateBpmMean": [1000.0]})  # wildly different, must not affect train stats

    stats = fit_normalization(train_df)
    mean, std = stats["heartRateBpmMean"]
    assert abs(mean - 60.0) < 0.01

    normalized_val = apply_normalization(val_df, stats)
    # val's own values don't feed back into the stats -- just applied with train's mean/std
    assert normalized_val["heartRateBpmMean"].iloc[0] > 10  # far from 0 given train's mean=60


def test_build_sequences_pads_to_max_length_and_preserves_subject_order():
    df = pd.DataFrame(
        {
            "subject_id": ["a", "a", "b"],
            "epoch_index": [0, 1, 0],
            "label": [0, 1, 2],
            **{col: [0.0, 0.0, 0.0] for col in EPOCH_FEATURE_COLUMNS},
        }
    )
    X, y, subject_order = build_sequences(df, "subject_id", "epoch_index", "label", EPOCH_FEATURE_COLUMNS)

    assert subject_order == ["a", "b"]
    assert X.shape == (2, 2, len(EPOCH_FEATURE_COLUMNS))  # 2 subjects, max_len=2, N features
    assert y.shape == (2, 2)
    assert y[0].tolist() == [0, 1]  # subject "a": both real epochs
    assert y[1, 0] == 2  # subject "b": first epoch real


def _night(subject, hr, movement=None):
    n = len(hr)
    return pd.DataFrame({
        "subject_id": [subject] * n,
        "heartRateBpmMean": hr,
        "movementIntensityPeak": movement if movement is not None else [1.0] * n,
        "respRateReliableFraction": [1.0] * n,
    })


def test_normalize_per_night_robust_z():
    out = normalize_per_night(_night("a", [50.0, 55.0, 60.0, 65.0, 70.0]), "subject_id")
    assert list(out["heartRateBpmMean"]) == pytest.approx([-1.0, -0.5, 0.0, 0.5, 1.0])


def test_normalize_per_night_log1p_movement():
    raw = [0.0, 1.0, 3.0, 7.0, 15.0]
    out = normalize_per_night(_night("a", [60.0] * 5, raw), "subject_id")
    logged = np.log1p(raw)
    q1, med, q3 = np.percentile(logged, [25, 50, 75])
    assert list(out["movementIntensityPeak"]) == pytest.approx(list((logged - med) / (q3 - q1)))


def test_normalize_per_night_log1p_clamps_negative_movement_at_zero_like_the_phone():
    out = normalize_per_night(_night("a", [60.0] * 5, [-3.0, 0.0, 1.0, 3.0, 7.0]), "subject_id")
    same = normalize_per_night(_night("a", [60.0] * 5, [0.0, 0.0, 1.0, 3.0, 7.0]), "subject_id")
    assert np.isfinite(out["movementIntensityPeak"]).all()
    assert list(out["movementIntensityPeak"]) == pytest.approx(list(same["movementIntensityPeak"]))


def test_normalize_per_night_constant_column_gives_zeros():
    out = normalize_per_night(_night("a", [60.0] * 5), "subject_id")
    assert list(out["respRateReliableFraction"]) == [0.0] * 5
    assert list(out["heartRateBpmMean"]) == [0.0] * 5


def test_normalize_per_night_is_per_subject():
    both = pd.concat([_night("a", [50.0, 55.0, 60.0, 65.0, 70.0]), _night("b", [80.0, 85.0, 90.0, 95.0, 100.0])])
    out = normalize_per_night(both, "subject_id")
    for subject in ("a", "b"):
        assert out[out["subject_id"] == subject]["heartRateBpmMean"].median() == pytest.approx(0.0)


def test_model_inputs_zeroes_absent_hrv_and_signs_presence():
    rows = pd.DataFrame({c: [1.0, 2.0, 3.0, 4.0] for c in EPOCH_FEATURE_COLUMNS}).assign(night="a")
    rows["hrvPresent"] = [1.0, 0.0, 1.0, 0.0]
    rows.loc[rows["hrvPresent"] == 0.0, HRV_COLUMNS] = 0.0
    stats = {c: (10.0, 2.0) for c in EPOCH_FEATURE_COLUMNS}
    stats["hrvPresent"] = (0.5, 0.5)
    out = model_inputs(rows, stats, "night")
    assert list(out["hrvPresent"]) == [1.0, -1.0, 1.0, -1.0]
    assert (out.loc[[1, 3], HRV_COLUMNS] == 0.0).all().all()
    assert (out.loc[[0, 2], HRV_COLUMNS] != 0.0).all().all()


def test_fit_normalization_maps_hrv_present_to_plus_minus_one():
    stats = fit_normalization(pd.DataFrame({"hrvPresent": [1.0, 1.0, 1.0]}))
    assert stats["hrvPresent"] == (0.5, 0.5)


def test_model_inputs_without_per_night_is_the_global_z_score_only():
    rows = pd.DataFrame({c: [1.0, 2.0, 3.0, 4.0] for c in EPOCH_FEATURE_COLUMNS}).assign(night="a")
    rows["hrvPresent"] = 1.0
    stats = {c: (10.0, 2.0) for c in EPOCH_FEATURE_COLUMNS}
    stats["hrvPresent"] = (0.5, 0.5)
    out = model_inputs(rows, stats, "night", per_night_columns=[])
    assert list(out["heartRateBpmMean"]) == [-4.5, -4.0, -3.5, -3.0]
