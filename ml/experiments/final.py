"""Device features vs HRV features, with three levels of class balancing, to
separate the effect of the features from that of the loss function."""
import sys, numpy as np, pandas as pd, tensorflow as tf
sys.path.insert(0, "src")
from sleepstage.dataset import EPOCH_FEATURE_COLUMNS, split_subjects, fit_normalization, apply_normalization, build_sequences
from sleepstage.evaluate import evaluate

NAMES = ["WAKE", "LIGHT", "DEEP", "REM"]

def weights_for(y, lengths, mode):
    mask = np.zeros(y.shape); [mask[r, :l].fill(1.0) for r, l in enumerate(lengths)]
    if mode == "none":
        return None
    real = mask > 0
    counts = np.array([float(((y == c) & real).sum()) for c in range(4)])
    inv = counts.sum() / (4 * np.where(counts > 0, counts, np.inf))
    if mode == "sqrt":
        inv = np.sqrt(inv)
    w = np.zeros(y.shape)
    for c in range(4):
        w[(y == c) & real] = inv[c]
    return w

def prepare(path, cols):
    df = pd.read_csv(path)
    splits = split_subjects(sorted(df.subject_id.unique().tolist()), train_frac=0.6, val_frac=0.2, seed=20260807)
    stats = fit_normalization(df[df.subject_id.isin(splits["train"])][cols])
    df[cols] = apply_normalization(df[cols], stats)
    df["isReal"] = 1.0
    seqs = {}
    for split, ids in splits.items():
        part = df[df.subject_id.isin(ids)]
        X, y, order = build_sequences(part, "subject_id", "epoch_index", "label", cols + ["isReal"])
        seqs[split] = (X, y, [int((part.subject_id == s).sum()) for s in order])
    return seqs

def run(label, seqs, mode):
    Xtr, ytr, ltr = seqs["train"]; Xva, yva, lva = seqs["val"]; Xte, yte, lte = seqs["test"]
    i = tf.keras.Input(shape=(None, Xtr.shape[-1]))
    x = tf.keras.layers.Masking(mask_value=0.0)(i)
    x = tf.keras.layers.GRU(64, return_sequences=True)(x)
    x = tf.keras.layers.GRU(32, return_sequences=True)(x)
    m = tf.keras.Model(i, tf.keras.layers.Dense(4, activation="softmax")(x))
    m.compile(optimizer="adam", loss="sparse_categorical_crossentropy", metrics=["sparse_categorical_accuracy"])
    wtr, wva = weights_for(ytr, ltr, mode), weights_for(yva, lva, mode)
    m.fit(Xtr, ytr, sample_weight=wtr, validation_data=(Xva, yva, wva) if wva is not None else (Xva, yva),
          epochs=150, verbose=0, callbacks=[tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=8, restore_best_weights=True)])
    flat = lambda a, L: np.concatenate([r[:l] for r, l in zip(a, L)])
    r = evaluate(flat(yte, lte), flat(np.argmax(m.predict(Xte, verbose=0), axis=-1), lte), n_classes=4)
    print(f"### {label} | pesi: {mode:<8} kappa {r.cohens_kappa:.3f}  accuracy {r.accuracy:.3f}  balanced {r.balanced_accuracy:.3f}")
    print("    F1:", {NAMES[k]: round(v, 3) for k, v in r.per_class_f1.items()}, flush=True)

device = prepare("artifacts/dataset-cache.csv", EPOCH_FEATURE_COLUMNS)
hrv_cols = [c for c in pd.read_csv("artifacts/hrv-cache.csv", nrows=1).columns if c not in ("subject_id","epoch_index","label")]
hrv = prepare("artifacts/hrv-cache.csv", hrv_cols)
for mode in ("none", "sqrt", "full"):
    run("8 feature device  ", device, mode)
    run("16 feature HRV    ", hrv, mode)
