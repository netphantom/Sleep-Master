"""The phone rebuilds the model's input sequence in Kotlin
(StageSequenceBuilder); training builds it here (centred_with_presence: every
epoch, hrvPresent 0 and HRV 0 where the centred window is missing). Both are checked against the same fixture,
app/app/src/test/resources/sleepstage/sequence_fixture.json, so the two
languages cannot drift apart: this test pins the fixture to the Python
behaviour, StageSequenceBuilderFixtureTest pins Kotlin to the fixture."""

import json
from pathlib import Path

import numpy as np
import pandas as pd

from sleepstage.dataset import EPOCH_FEATURE_COLUMNS, EXTRACTED_COLUMNS, HRV_COLUMNS
from sleepstage.features import centred_with_presence

FIXTURE = Path(__file__).resolve().parents[2] / "app/app/src/test/resources/sleepstage/sequence_fixture.json"
UNAVAILABLE = (2, 9)


def device_rows(n: int = 14, seed: int = 7) -> pd.DataFrame:
    """Rows as the device stores them: HRV of the window ending at the epoch,
    NaN with hrvAvailable 0 where the window was not usable."""
    rng = np.random.default_rng(seed)
    frame = pd.DataFrame(np.round(rng.normal(50.0, 10.0, size=(n, len(EXTRACTED_COLUMNS))), 3), columns=EXTRACTED_COLUMNS)
    frame.insert(0, "epoch_index", range(n))
    frame["hrvAvailable"] = 1.0
    for index in UNAVAILABLE:
        frame.loc[index, HRV_COLUMNS] = np.nan
        frame.loc[index, "hrvAvailable"] = 0.0
    return frame


def training_sequence(rows: pd.DataFrame) -> list[dict]:
    centred = centred_with_presence(rows)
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
    expected = fixture_payload()["expected"]
    # Every epoch is in the sequence. hrvPresent is 0 where the t+4 row has no
    # HRV (row 9 -> epoch 5) and on the last 4, which have no t+4 row.
    assert [e["epoch_index"] for e in expected] == list(range(14))
    present_at = EPOCH_FEATURE_COLUMNS.index("hrvPresent")
    absent = [e["epoch_index"] for e in expected if e["features"][present_at] == 0.0]
    assert absent == [i for i in range(14) if i + 4 in UNAVAILABLE or i + 4 >= 14]


def write() -> None:
    FIXTURE.parent.mkdir(parents=True, exist_ok=True)
    FIXTURE.write_text(json.dumps(fixture_payload(), indent=1))
