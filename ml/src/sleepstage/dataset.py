"""Subject-level train/val/test split, feature normalization (fit on
train only -- never leak val/test statistics into training), and
sequence construction for the GRU/LSTM model."""

import numpy as np
import pandas as pd

BASE_COLUMNS = [
    "heartRateBpmMean",
    "heartRateVariabilityMsMean",
    "heartRateReliableFraction",
    "respRateBpmMean",
    "respRateVariabilityMsMean",
    "respRateReliableFraction",
    "movementIntensityPeak",
    "subSampleCount",
]

# HRV computed in the core over the 270s window (9 epochs), centred on the
# epoch. When the window was not usable the epoch is still staged: these read
# exactly 0 and HRV_PRESENT_COLUMN is 0.
HRV_COLUMNS = [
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

HRV_PRESENT_COLUMN = "hrvPresent"
HRV_PRESENT_STATS = (0.5, 0.5)

# The columns of a feature row as the device stores it (and extraction
# writes it), hrvAvailable aside.
EXTRACTED_COLUMNS = [*BASE_COLUMNS, *HRV_COLUMNS]

# The order is that of the feature_order exported in the sidecar.
EPOCH_FEATURE_COLUMNS = [*BASE_COLUMNS, HRV_PRESENT_COLUMN, *HRV_COLUMNS]

# Base columns centred and scaled on each night's own median and IQR before
# the global z-score: the sensor and MESA differ in scale (night 1 on the
# phone sat 2-3 training SDs away on several of these), not in how they move
# within a night. Movement is log1p'd first: its peaks span decades.
PER_NIGHT_COLUMNS = [
    "heartRateBpmMean",
    "heartRateVariabilityMsMean",
    "heartRateReliableFraction",
    "respRateBpmMean",
    "respRateVariabilityMsMean",
    "respRateReliableFraction",
    "movementIntensityPeak",
]
LOG1P_COLUMNS = ["movementIntensityPeak"]
# Below this IQR a night's column counts as constant and reads 0.
PER_NIGHT_MIN_IQR = 1e-9
# The phone does not normalise a session shorter than this (in epochs).
PER_NIGHT_MIN_EPOCHS = 20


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
    """Mean and std per column. hrvPresent (0/1) gets (0.5, 0.5), so it reaches
    the model as -1/+1: a real epoch is then never the all-zero vector the
    Masking layer takes for padding, even when every other input sits at 0."""
    stats: dict[str, tuple[float, float]] = {}
    for col in train_df.columns:
        if col == HRV_PRESENT_COLUMN:
            stats[col] = HRV_PRESENT_STATS
            continue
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


def normalize_per_night(
    df: pd.DataFrame, subject_col: str, per_night_columns: list[str] = PER_NIGHT_COLUMNS
) -> pd.DataFrame:
    """PER_NIGHT_COLUMNS present in [df] as (x - median) / IQR of the
    subject's own night (numpy linear percentiles), after log1p for
    LOG1P_COLUMNS; a constant column becomes 0. Other columns untouched."""
    result = df.copy()
    columns = [c for c in per_night_columns if c in df.columns]
    # Positions, not index labels: a concatenated frame repeats its labels.
    subjects = df[subject_col].to_numpy()
    for col in columns:
        values = df[col].to_numpy(dtype=float)
        if col in LOG1P_COLUMNS:
            # Clamped like the phone: both sides then agree on any input.
            values = np.log1p(np.maximum(values, 0.0))
        out = np.zeros(len(values))
        for subject in pd.unique(subjects):
            at = subjects == subject
            q1, med, q3 = np.percentile(values[at], [25, 50, 75])
            iqr = q3 - q1
            out[at] = (values[at] - med) / iqr if iqr > PER_NIGHT_MIN_IQR else 0.0
        result[col] = out
    return result


def finish_inputs(per_night: pd.DataFrame, stats: dict[str, tuple[float, float]]) -> pd.DataFrame:
    """Global z-score of rows already through normalize_per_night; then an
    epoch without HRV reads exactly 0 in every HRV column, whatever the
    statistics."""
    result = apply_normalization(per_night, stats)
    if HRV_PRESENT_COLUMN in per_night.columns:
        present = per_night[HRV_PRESENT_COLUMN].to_numpy() == 1.0
        columns = [c for c in HRV_COLUMNS if c in result.columns]
        result.loc[~present, columns] = 0.0
    return result


def model_inputs(
    raw: pd.DataFrame,
    stats: dict[str, tuple[float, float]],
    subject_col: str,
    per_night_columns: list[str] = PER_NIGHT_COLUMNS,
) -> pd.DataFrame:
    """The model's input rows from raw feature rows: per night, then global."""
    return finish_inputs(normalize_per_night(raw, subject_col, per_night_columns), stats)
