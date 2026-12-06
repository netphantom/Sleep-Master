"""Trains on the real HRV features (4.5 min window, LF/HF) and compares with the
device's 8 features. Same per-subject splits, same class weights."""
import sys, numpy as np, pandas as pd, tensorflow as tf
sys.path.insert(0, "src")
from sleepstage.dataset import split_subjects, fit_normalization, apply_normalization, build_sequences
from sleepstage.evaluate import evaluate
from sleepstage.train import sample_weights

NAMES = ["WAKE", "LIGHT", "DEEP", "REM"]
df = pd.read_csv("artifacts/hrv-cache.csv")
COLS = [c for c in df.columns if c not in ("subject_id", "epoch_index", "label")]
print(f"{len(df)} epochs, {df.subject_id.nunique()} subjects, {len(COLS)} features: {COLS}")
print("distribuzione:", {NAMES[k]: f"{v*100:.1f}%" for k, v in df.label.value_counts(normalize=True).sort_index().items()})

splits = split_subjects(sorted(df.subject_id.unique().tolist()), train_frac=0.6, val_frac=0.2, seed=20260807)
stats = fit_normalization(df[df.subject_id.isin(splits["train"])][COLS])
df[COLS] = apply_normalization(df[COLS], stats)
# normalized features can be 0 by chance: padding is told apart by a
# sentinel column that is always 1 on real timesteps
df["isReal"] = 1.0
cols = COLS + ["isReal"]
seqs = {}
for split, ids in splits.items():
    part = df[df.subject_id.isin(ids)]
    X, y, order = build_sequences(part, "subject_id", "epoch_index", "label", cols)
    seqs[split] = (X, y, [int((part.subject_id == s).sum()) for s in order])

print("\nmedie per classe (feature chiave):")
for c in ["hrMean", "sdnn", "rmssd", "lfhfRatio", "lfPower", "hfPower", "respRateStd", "moved"]:
    if c in COLS:
        m = [pd.read_csv("artifacts/hrv-cache.csv").groupby("label")[c].mean()[k] for k in range(4)]
        print(f"  {c:<14}" + "".join(f"{v:>11.3f}" for v in m))

def build(n_features, kind):
    i = tf.keras.Input(shape=(None, n_features))
    x = tf.keras.layers.Masking(mask_value=0.0)(i)
    if kind == "bilstm":
        x = tf.keras.layers.Dense(32, activation="relu")(x)
        x = tf.keras.layers.Dropout(0.2)(x)
        x = tf.keras.layers.Bidirectional(tf.keras.layers.LSTM(64, return_sequences=True, dropout=0.5))(x)
        x = tf.keras.layers.Dense(32, activation="relu")(x)
    else:
        x = tf.keras.layers.GRU(64, return_sequences=True)(x)
        x = tf.keras.layers.GRU(32, return_sequences=True)(x)
    return tf.keras.Model(i, tf.keras.layers.Dense(4, activation="softmax")(x), name=kind)

for kind in ("gru", "bilstm"):
    Xtr, ytr, ltr = seqs["train"]; Xva, yva, lva = seqs["val"]; Xte, yte, lte = seqs["test"]
    model = build(Xtr.shape[-1], kind)
    model.compile(optimizer="adam", loss="sparse_categorical_crossentropy", metrics=["sparse_categorical_accuracy"])
    model.fit(Xtr, ytr, sample_weight=sample_weights(ytr, ltr, 4),
              validation_data=(Xva, yva, sample_weights(yva, lva, 4)), epochs=150, verbose=0,
              callbacks=[tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=8, restore_best_weights=True)])
    flat = lambda a, L: np.concatenate([r[:l] for r, l in zip(a, L)])
    pred = np.argmax(model.predict(Xte, verbose=0), axis=-1)
    r = evaluate(flat(yte, lte), flat(pred, lte), n_classes=4)
    print(f"\n### HRV vera + {kind} ({model.count_params()} parametri)")
    print(f"    accuracy {r.accuracy:.3f}  balanced {r.balanced_accuracy:.3f}  kappa {r.cohens_kappa:.3f}")
    print("    F1:", {NAMES[k]: round(v, 3) for k, v in r.per_class_f1.items()})
    print("    confusione:", r.confusion_matrix.tolist(), flush=True)
