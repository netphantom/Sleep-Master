import hashlib
import json
from pathlib import Path

import numpy as np
import tensorflow as tf

from sleepstage.dataset import (
    EPOCH_FEATURE_COLUMNS,
    HRV_COLUMNS,
    LOG1P_COLUMNS,
    PER_NIGHT_COLUMNS,
    PER_NIGHT_MIN_EPOCHS,
    model_inputs,
)
import pandas as pd
from sleepstage.dataset import constant_features
from sleepstage.export import export_model, step_parity_error, write_golden
from sleepstage.model import build_model


def _trained_like_model(n_features=len(EPOCH_FEATURE_COLUMNS), hidden=8):
    # Random but non-trivial weights: freshly initialized GRUs are close to
    # linear around zero and would let a wrong state hand-off slip through.
    model = build_model(n_features=n_features, n_classes=4, hidden_units=hidden)
    rng = np.random.default_rng(1)
    model.set_weights([rng.normal(scale=0.5, size=w.shape).astype(np.float32) for w in model.get_weights()])
    return model


def test_export_writes_the_single_step_model_and_sidecar(tmp_path: Path):
    model = _trained_like_model()
    version = export_model(
        model, {"heartRateBpmMean": (60.0, 10.0)}, {0: "WAKE", 1: "LIGHT", 2: "DEEP", 3: "REM"},
        tmp_path, feature_order=EPOCH_FEATURE_COLUMNS,
    )

    stats = json.loads((tmp_path / "normalization_stats.json").read_text())
    # The order of the input vector is part of the contract with the phone:
    # rebuilding it from the order of the JSON keys would silently permute
    # the features.
    assert stats == {
        "feature_order": EPOCH_FEATURE_COLUMNS,
        "stats": {"heartRateBpmMean": [60.0, 10.0]},
        "constant_in_training": [],
        "per_night": {"columns": PER_NIGHT_COLUMNS, "log1p": LOG1P_COLUMNS, "min_epochs": PER_NIGHT_MIN_EPOCHS},
        "hrv_present_feature": "hrvPresent",
        "hrv_columns": HRV_COLUMNS,
    }
    assert json.loads((tmp_path / "label_map.json").read_text()) == {"0": "WAKE", "1": "LIGHT", "2": "DEEP", "3": "REM"}
    assert (tmp_path / "model_version.txt").read_text().strip() == version
    assert version == hashlib.sha256((tmp_path / "model_step.tflite").read_bytes()).hexdigest()[:12]
    assert not (tmp_path / "model.tflite").exists()


def test_firma_step_ha_ingressi_e_uscite_nominati_e_solo_op_builtin(tmp_path: Path):
    export_model(_trained_like_model(), {}, {0: "WAKE"}, tmp_path, feature_order=EPOCH_FEATURE_COLUMNS)

    # An interpreter without the Flex delegate: a non-builtin op would make
    # allocate_tensors fail, exactly as it would on the phone.
    interpreter = tf.lite.Interpreter(model_path=str(tmp_path / "model_step.tflite"))
    interpreter.allocate_tensors()
    signature = interpreter.get_signature_list()["step"]
    assert sorted(signature["inputs"]) == ["h1", "h2", "x"]
    assert sorted(signature["outputs"]) == ["h1_next", "h2_next", "p"]


def test_single_step_matches_the_model_on_the_whole_sequence(tmp_path: Path):
    # The model is trained on whole nights with the state carried along: the
    # phone, which runs it one epoch at a time carrying the state, must give
    # the same probabilities.
    model = _trained_like_model()
    export_model(model, {}, {0: "WAKE"}, tmp_path, feature_order=EPOCH_FEATURE_COLUMNS)
    sequence = np.random.default_rng(0).normal(size=(200, len(EPOCH_FEATURE_COLUMNS))).astype(np.float32)

    assert step_parity_error(model, tmp_path / "model_step.tflite", sequence) <= 1e-4


def test_golden_holds_raw_inputs_and_model_probabilities(tmp_path: Path):
    # The phone gets the raw rows and must find these probabilities: the
    # inputs go through the same per-night step, global z-score and zeroing of
    # absent HRV as in training, over the golden rows alone.
    model = _trained_like_model()
    columns = EPOCH_FEATURE_COLUMNS
    stats = {c: (float(i), 2.0) for i, c in enumerate(columns)}
    stats["hrvPresent"] = (0.5, 0.5)
    version = export_model(model, stats, {0: "WAKE"}, tmp_path, feature_order=columns)
    raw = np.random.default_rng(2).normal(loc=5.0, size=(30, len(columns)))
    raw[:, columns.index("hrvPresent")] = 1.0
    raw[10:20, columns.index("hrvPresent")] = 0.0

    write_golden(model, tmp_path / "model_step.tflite", raw, stats, columns, version, tmp_path / "golden.json")

    golden = json.loads((tmp_path / "golden.json").read_text())
    assert golden["model_version"] == version and golden["feature_order"] == columns
    np.testing.assert_allclose(golden["inputs_raw"], raw, rtol=1e-6)
    frame = pd.DataFrame(raw, columns=columns).assign(night=0)
    normalized = model_inputs(frame, stats, "night")[columns].to_numpy(np.float32)
    assert (normalized[10:20, [columns.index(c) for c in HRV_COLUMNS]] == 0.0).all()
    np.testing.assert_allclose(golden["probabilities"], model(normalized[None])[0].numpy(), atol=1e-5)


def test_export_declares_the_features_constant_in_training(tmp_path: Path):
    # A column constant in training always reaches the model as 0 and its
    # weights are never trained: the phone must know, to send it as 0 even
    # when its real value changes.
    export_model(_trained_like_model(), {"subSampleCount": (6.0, 1.0)}, {0: "WAKE"}, tmp_path,
                 feature_order=EPOCH_FEATURE_COLUMNS, constant_features=["subSampleCount"])

    stats = json.loads((tmp_path / "normalization_stats.json").read_text())
    assert stats["constant_in_training"] == ["subSampleCount"]


def test_constant_features_finds_the_columns_without_variance():
    import pandas as pd

    frame = pd.DataFrame({"a": [1.0, 2.0, 3.0], "b": [6.0, 6.0, 6.0]})

    assert constant_features(frame) == ["b"]


def test_sidecar_without_per_night_lists_no_columns(tmp_path: Path):
    export_model(_trained_like_model(), {}, {0: "WAKE"}, tmp_path, feature_order=EPOCH_FEATURE_COLUMNS, per_night_columns=[])
    sidecar = json.loads((tmp_path / "normalization_stats.json").read_text())
    assert sidecar["per_night"]["columns"] == []
