"""Subject-level train/val/test split, feature normalization (fit on
train only -- never leak val/test statistics into training), and
sequence construction for the GRU/LSTM model."""

import numpy as np
import pandas as pd

EPOCH_FEATURE_COLUMNS = [
    "heartRateBpmMean",
    "heartRateVariabilityMsMean",
    "heartRateReliableFraction",
    "respRateBpmMean",
    "respRateVariabilityMsMean",
    "respRateReliableFraction",
    "movementIntensityPeak",
    "subSampleCount",
    # HRV computed in the core over the 270s window (9 epochs).
    # hrvAvailable is left out on purpose: it is used to drop the epoch, it is
    # not a feature. The order is that of the feature_order exported in the
    # sidecar and of the Room table's columns.
    "hrvHrMean",
    "hrvHrStd",
    "hrvSdnnMs",
    "hrvRmssdMs",
    "hrvPnn50",
    "hrvIbiP10Ms",
    "hrvIbiP90Ms",
    "hrvIbiRangeMs",
    "hrvWvVlfEnergy",
    "hrvWvVlfCv",
    "hrvWvLfEnergy",
    "hrvWvLfCv",
    "hrvWvHfEnergy",
    "hrvWvHfCv",
    "hrvWvLfhfLogMedian",
    "hrvWvLfhfLogStd",
    "hrvWvLfhfLogDrift",
    "hrvRespRateMean",
    "hrvRespRateStdMs",
    "hrvBeatCoverage",
]


def split_subjects(subject_ids: list[str], train_frac: float, val_frac: float, seed: int) -> dict[str, list[str]]:
    rng = np.random.default_rng(seed)
    shuffled = list(subject_ids)
    rng.shuffle(shuffled)
    n = len(shuffled)
    n_train = int(round(n * train_frac))
    n_val = int(round(n * val_frac))
    return {
        "train": shuffled[:n_train],
        "val": shuffled[n_train : n_train + n_val],
        "test": shuffled[n_train + n_val :],
    }


# Below this a training column counts as constant (its std falls back to 1.0).
CONSTANT_STD = 1e-9


def fit_normalization(train_df: pd.DataFrame) -> dict[str, tuple[float, float]]:
    stats: dict[str, tuple[float, float]] = {}
    for col in train_df.columns:
        mean = float(train_df[col].mean())
        std = float(train_df[col].std())
        stats[col] = (mean, std if std > CONSTANT_STD else 1.0)
    return stats


def constant_features(train_df: pd.DataFrame) -> list[str]:
    """Columns with no variance in training. They reach the model as exactly 0
    after normalization, so the weights reading them never get a gradient and
    keep their random initial values: the device must feed them as 0 too,
    whatever the real value (e.g. subSampleCount, always 6 on MESA but 1-7 on
    the phone)."""
    return [col for col in train_df.columns if not float(train_df[col].std()) > CONSTANT_STD]


def apply_normalization(df: pd.DataFrame, stats: dict[str, tuple[float, float]]) -> pd.DataFrame:
    result = df.copy()
    for col, (mean, std) in stats.items():
        if col in result.columns:
            result[col] = (result[col] - mean) / std
    return result


def build_sequences(
    df: pd.DataFrame, subject_col: str, epoch_col: str, label_col: str, feature_cols: list[str]
) -> tuple[np.ndarray, np.ndarray, list[str]]:
    subject_order = sorted(df[subject_col].unique().tolist())
    per_subject = {
        s: df[df[subject_col] == s].sort_values(epoch_col) for s in subject_order
    }
    max_len = max(len(g) for g in per_subject.values())
    n_features = len(feature_cols)

    X = np.zeros((len(subject_order), max_len, n_features), dtype=np.float32)
    y = np.zeros((len(subject_order), max_len), dtype=np.int64)

    for i, s in enumerate(subject_order):
        g = per_subject[s]
        n = len(g)
        X[i, :n, :] = g[feature_cols].to_numpy(dtype=np.float32)
        y[i, :n] = g[label_col].to_numpy(dtype=np.int64)

    return X, y, subject_order
