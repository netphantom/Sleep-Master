import sys
from pathlib import Path

import numpy as np
import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))

from replay_stages import inputs_from_sidecar  # noqa: E402
from sleepstage.dataset import EPOCH_FEATURE_COLUMNS  # noqa: E402


def _sidecar(per_night_columns: list[str]) -> dict:
    stats = {c: [0.0, 1.0] for c in EPOCH_FEATURE_COLUMNS}
    stats["hrvPresent"] = [0.5, 0.5]
    return {"stats": stats, "feature_order": EPOCH_FEATURE_COLUMNS, "constant_in_training": [],
            "per_night": {"columns": per_night_columns, "log1p": [], "min_epochs": 20}}


def test_a_model_without_per_night_columns_gets_the_global_z_score_only():
    frame = pd.DataFrame({c: np.arange(30, dtype=float) for c in EPOCH_FEATURE_COLUMNS})
    frame["hrvPresent"] = 1.0
    out = inputs_from_sidecar(frame, _sidecar([]))
    assert out[:, EPOCH_FEATURE_COLUMNS.index("heartRateBpmMean")].tolist() == list(range(30))


def test_the_sidecars_per_night_columns_are_normalised_per_night():
    frame = pd.DataFrame({c: np.arange(30, dtype=float) for c in EPOCH_FEATURE_COLUMNS})
    frame["hrvPresent"] = 1.0
    out = inputs_from_sidecar(frame, _sidecar(["heartRateBpmMean"]))
    assert abs(np.median(out[:, EPOCH_FEATURE_COLUMNS.index("heartRateBpmMean")])) < 1e-9
