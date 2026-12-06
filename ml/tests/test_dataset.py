import pandas as pd

from sleepstage.dataset import (
    EPOCH_FEATURE_COLUMNS,
    apply_normalization,
    build_sequences,
    fit_normalization,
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
