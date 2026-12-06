"""The phone rebuilds the model's input sequence in Kotlin
(StageSequenceBuilder); training builds it here (shift_to_centred_window, then
dropping epochs without HRV). Both are checked against the same fixture,
app/app/src/test/resources/sleepstage/sequence_fixture.json, so the two
languages cannot drift apart: this test pins the fixture to the Python
behaviour, StageSequenceBuilderFixtureTest pins Kotlin to the fixture."""

import json
from pathlib import Path

import numpy as np
import pandas as pd

from sleepstage.dataset import EPOCH_FEATURE_COLUMNS
from sleepstage.features import shift_to_centred_window

FIXTURE = Path(__file__).resolve().parents[2] / "app/app/src/test/resources/sleepstage/sequence_fixture.json"
HRV_COLUMNS = [c for c in EPOCH_FEATURE_COLUMNS if c.startswith("hrv")]
UNAVAILABLE = (2, 9)


def device_rows(n: int = 14, seed: int = 7) -> pd.DataFrame:
    """Rows as the device stores them: HRV of the window ending at the epoch,
    NaN with hrvAvailable 0 where the window was not usable."""
    rng = np.random.default_rng(seed)
    frame = pd.DataFrame(np.round(rng.normal(50.0, 10.0, size=(n, len(EPOCH_FEATURE_COLUMNS))), 3), columns=EPOCH_FEATURE_COLUMNS)
    frame.insert(0, "epoch_index", range(n))
    frame["hrvAvailable"] = 1.0
    for index in UNAVAILABLE:
        frame.loc[index, HRV_COLUMNS] = np.nan
        frame.loc[index, "hrvAvailable"] = 0.0
    return frame


def training_sequence(rows: pd.DataFrame) -> list[dict]:
    centred = shift_to_centred_window(rows)
    centred = centred[centred["hrvAvailable"] == 1.0]
    return [
        {"epoch_index": int(row["epoch_index"]), "features": [float(row[c]) for c in EPOCH_FEATURE_COLUMNS]}
        for _, row in centred.iterrows()
    ]


def fixture_payload() -> dict:
    rows = device_rows()
    return {
        "feature_order": EPOCH_FEATURE_COLUMNS,
        "rows": [
            {k: (None if isinstance(v, float) and np.isnan(v) else v) for k, v in row.items()}
            for row in json.loads(rows.to_json(orient="records"))
        ],
        "expected": training_sequence(rows),
    }


def test_the_shared_fixture_matches_the_training_shift():
    # If this fails, training builds the sequence differently than before:
    # regenerate the fixture (python -c "from tests.test_sequence_fixture import write; write()")
    # and make StageSequenceBuilderFixtureTest pass in Kotlin too.
    assert json.loads(FIXTURE.read_text()) == json.loads(json.dumps(fixture_payload()))


def test_the_fixture_covers_epochs_without_hrv_and_the_tail():
    expected = [e["epoch_index"] for e in fixture_payload()["expected"]]
    # Left out: the epochs whose t+4 row has no HRV (rows 2 and 9 -> epoch 5) and the last 4.
    assert expected == [i for i in range(10) if i + 4 not in UNAVAILABLE]


def write() -> None:
    FIXTURE.parent.mkdir(parents=True, exist_ok=True)
    FIXTURE.write_text(json.dumps(fixture_payload(), indent=1))
