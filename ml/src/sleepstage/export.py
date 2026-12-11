"""Exports a trained Keras model to TFLite plus JSON sidecars
(normalization stats, label map, model version) -- written to a
caller-chosen directory (ml/artifacts/<name>/ by convention), never copied
into app/ automatically.

The TFLite model is a single-step twin of the trained one (see
model.build_step_model): one epoch in, the two GRU states carried forward by
the caller. The model is trained on whole nights with the state flowing, so
stepping it epoch by epoch on the phone computes exactly what was measured
here; the earlier fixed 20-epoch window with a reset state did not. It
converts with builtin TFLite ops only, so the app needs no Flex delegate."""

import hashlib
import json
import tempfile
from pathlib import Path

import numpy as np
import pandas as pd
import tensorflow as tf

from sleepstage.dataset import (
    HRV_COLUMNS,
    HRV_PRESENT_COLUMN,
    LOG1P_COLUMNS,
    PER_NIGHT_COLUMNS,
    PER_NIGHT_MIN_EPOCHS,
    model_inputs,
)
from sleepstage.model import build_step_model

SIGNATURE_KEY = "step"
MODEL_FILE = "model_step.tflite"


def _step_twin(model: tf.keras.Model) -> tf.keras.Model:
    gru1 = next(layer for layer in model.layers if isinstance(layer, tf.keras.layers.GRU))
    step = build_step_model(
        n_features=model.input_shape[-1], n_classes=model.output_shape[-1], hidden_units=gru1.units
    )
    step.set_weights(model.get_weights())
    return step


def _convert(step: tf.keras.Model) -> bytes:
    """Converts through a Keras ExportArchive with a named endpoint. Wrapping
    the model in a plain tf.Module/tf.function converts without error but
    yields NaN outputs: Keras 3 variables are not captured as constants that
    way. The archive tracks them properly and still lets the signature carry
    the names the phone looks up (x, h1, h2 -> p, h1_next, h2_next)."""
    import keras

    n_features = step.inputs[0].shape[-1]
    h1_units = step.inputs[1].shape[-1]
    h2_units = step.inputs[2].shape[-1]

    def endpoint(x, h1, h2):
        p, h1_next, h2_next = step([x, h1, h2], training=False)
        return {"p": p, "h1_next": h1_next, "h2_next": h2_next}

    archive = keras.export.ExportArchive()
    archive.track(step)
    archive.add_endpoint(
        name=SIGNATURE_KEY,
        fn=endpoint,
        input_signature=[
            tf.TensorSpec([1, n_features], tf.float32, name="x"),
            tf.TensorSpec([1, h1_units], tf.float32, name="h1"),
            tf.TensorSpec([1, h2_units], tf.float32, name="h2"),
        ],
    )
    with tempfile.TemporaryDirectory() as saved:
        archive.write_out(saved, verbose=False)
        converter = tf.lite.TFLiteConverter.from_saved_model(saved, signature_keys=[SIGNATURE_KEY])
        converter.target_spec.supported_ops = [tf.lite.OpsSet.TFLITE_BUILTINS]
        return converter.convert()


def export_model(
    model: tf.keras.Model,
    normalization_stats: dict[str, tuple[float, float]],
    label_map: dict[int, str],
    output_dir: Path,
    feature_order: list[str],
    constant_features: list[str] = (),
    per_night_columns: list[str] = PER_NIGHT_COLUMNS,
) -> str:
    """Writes model_step.tflite, normalization_stats.json, label_map.json and
    model_version.txt; returns the model version (first 12 hex digits of the
    TFLite file's SHA-256).

    feature_order is the column order of the model's input vector. It is
    written out explicitly because reconstructing it from JSON key order on
    the device would be a silent feature-permutation bug.

    constant_features are the columns that never varied in training (see
    dataset.constant_features): the device feeds them as 0."""
    output_dir.mkdir(parents=True, exist_ok=True)
    tflite_model = _convert(_step_twin(model))
    (output_dir / MODEL_FILE).write_bytes(tflite_model)
    version = hashlib.sha256(tflite_model).hexdigest()[:12]
    (output_dir / "model_version.txt").write_text(version + "\n")

    (output_dir / "normalization_stats.json").write_text(
        json.dumps(
            {
                "feature_order": list(feature_order),
                "stats": {k: list(v) for k, v in normalization_stats.items()},
                "constant_in_training": list(constant_features),
                # Before the z-score above, each night's base columns are
                # centred on their median and scaled by their IQR (log1p
                # first for the listed ones); a night shorter than
                # min_epochs is not staged.
                "per_night": {
                    "columns": list(per_night_columns),
                    "log1p": [c for c in LOG1P_COLUMNS if c in per_night_columns],
                    "min_epochs": PER_NIGHT_MIN_EPOCHS,
                },
                # 0/1, fed as is; where 0 every hrv_columns input is 0.
                "hrv_present_feature": HRV_PRESENT_COLUMN,
                "hrv_columns": HRV_COLUMNS,
            },
            indent=2,
        )
    )
    (output_dir / "label_map.json").write_text(
        json.dumps({str(k): v for k, v in label_map.items()}, indent=2)
    )
    return version


def run_step_model(tflite_path: Path, sequence: np.ndarray) -> np.ndarray:
    """Runs the exported model over a [T, n_features] normalized sequence the
    way the phone does: zero state, one epoch at a time. Returns [T, n_classes]."""
    interpreter = tf.lite.Interpreter(model_path=str(tflite_path))
    runner = interpreter.get_signature_runner(SIGNATURE_KEY)
    details = runner.get_input_details()
    h1 = np.zeros(details["h1"]["shape"], np.float32)
    h2 = np.zeros(details["h2"]["shape"], np.float32)
    probabilities = []
    for row in np.asarray(sequence, np.float32):
        out = runner(x=row[None, :], h1=h1, h2=h2)
        h1, h2 = out["h1_next"], out["h2_next"]
        probabilities.append(out["p"][0])
    return np.array(probabilities)


def step_parity_error(model: tf.keras.Model, tflite_path: Path, sequence: np.ndarray) -> float:
    """Largest absolute difference between the trained model on the whole
    sequence and the exported model stepped over it."""
    expected = model(np.asarray(sequence, np.float32)[None], training=False).numpy()[0]
    return float(np.max(np.abs(expected - run_step_model(tflite_path, sequence))))


def write_golden(
    model: tf.keras.Model,
    tflite_path: Path,
    raw_rows: np.ndarray,
    normalization_stats: dict[str, tuple[float, float]],
    feature_order: list[str],
    model_version: str,
    output_path: Path,
    per_night_columns: list[str] = PER_NIGHT_COLUMNS,
) -> None:
    """Fixture for the on-device parity test: raw (not normalized) inputs in
    feature_order, and the trained model's probabilities on them from a zero
    state, the rows normalised as one night (dataset.model_inputs). tflite_path is not read: the expectation comes from the Keras model,
    so the phone is checked against what was measured, not against itself."""
    del tflite_path
    raw = np.asarray(raw_rows, np.float64)
    frame = pd.DataFrame(raw, columns=list(feature_order)).assign(_night=0)
    normalized = model_inputs(frame, normalization_stats, "_night", per_night_columns)[list(feature_order)].to_numpy(
        np.float32
    )
    probabilities = model(normalized[None], training=False).numpy()[0]
    output_path.write_text(
        json.dumps(
            {
                "model_version": model_version,
                "feature_order": list(feature_order),
                "inputs_raw": raw.tolist(),
                "probabilities": probabilities.astype(float).tolist(),
            },
            indent=2,
        )
    )
