"""Four configurations of the HRV features: class weights yes/no, and a quality
filter on beat detection yes/no. Separates 'the model does not learn' from
'the metrics measure different things' and from 'the intervals are noisy'."""
import sys, numpy as np, pandas as pd, tensorflow as tf
sys.path.insert(0, "src")
from sleepstage.dataset import split_subjects, fit_normalization, apply_normalization, build_sequences
from sleepstage.evaluate import evaluate
from sleepstage.train import sample_weights

NAMES = ["WAKE", "LIGHT", "DEEP", "REM"]
raw = pd.read_csv("artifacts/hrv-cache.csv")
COLS = [c for c in raw.columns if c not in ("subject_id", "epoch_index", "label")]

def prepare(filtered):
    df = raw.copy()
    if filtered:
        keep = df.reliableFraction.between(0.85, 1.15) & (df.ibiRange < 600)
        df = df[keep].reset_index(drop=True)
    splits = split_subjects(sorted(df.subject_id.unique().tolist()), train_frac=0.6, val_frac=0.2, seed=20260807)
    stats = fit_normalization(df[df.subject_id.isin(splits["train"])][COLS])
    df[COLS] = apply_normalization(df[COLS], stats)
    df["isReal"] = 1.0
    cols = COLS + ["isReal"]
    seqs = {}
    for split, ids in splits.items():
        part = df[df.subject_id.isin(ids)]
        X, y, order = build_sequences(part, "subject_id", "epoch_index", "label", cols)
        seqs[split] = (X, y, [int((part.subject_id == s).sum()) for s in order])
    return seqs, len(df) / len(raw)

def run(label, seqs, weighted, coverage):
    Xtr, ytr, ltr = seqs["train"]; Xva, yva, lva = seqs["val"]; Xte, yte, lte = seqs["test"]
    i = tf.keras.Input(shape=(None, Xtr.shape[-1]))
    x = tf.keras.layers.Masking(mask_value=0.0)(i)
    x = tf.keras.layers.GRU(64, return_sequences=True)(x)
    x = tf.keras.layers.GRU(32, return_sequences=True)(x)
    model = tf.keras.Model(i, tf.keras.layers.Dense(4, activation="softmax")(x))
    model.compile(optimizer="adam", loss="sparse_categorical_crossentropy", metrics=["sparse_categorical_accuracy"])
    wtr = sample_weights(ytr, ltr, 4) if weighted else None
    wva = sample_weights(yva, lva, 4) if weighted else None
    model.fit(Xtr, ytr, sample_weight=wtr,
              validation_data=(Xva, yva, wva) if weighted else (Xva, yva), epochs=150, verbose=0,
              callbacks=[tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=8, restore_best_weights=True)])
    flat = lambda a, L: np.concatenate([r[:l] for r, l in zip(a, L)])
    r = evaluate(flat(yte, lte), flat(np.argmax(model.predict(Xte, verbose=0), axis=-1), lte), n_classes=4)
    print(f"### {label}: kappa {r.cohens_kappa:.3f}  accuracy {r.accuracy:.3f}  balanced {r.balanced_accuracy:.3f}  coverage {coverage*100:.0f}%")
    print("    F1:", {NAMES[k]: round(v, 3) for k, v in r.per_class_f1.items()}, flush=True)

for filtered in (False, True):
    seqs, cov = prepare(filtered)
    tag = "filtered beats" if filtered else "all epochs"
    run(f"{tag}, with class weights", seqs, True, cov)
    run(f"{tag}, WITHOUT class weights", seqs, False, cov)
