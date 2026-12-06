"""Does the wavelet add information? Same splits, same GRU, 'sqrt' weights.
  A) 16 HRV features (Welch)              -> reference
  B) HRV + 9 wavelet features             -> does the wavelet add?
  C) wavelet only + non-spectral features -> does the wavelet replace Welch?
"""
import sys, numpy as np, pandas as pd, tensorflow as tf
sys.path.insert(0, "src")
from sleepstage.dataset import split_subjects, fit_normalization, apply_normalization, build_sequences
from sleepstage.evaluate import evaluate
from sleepstage.train import sample_weights

NAMES = ["WAKE", "LIGHT", "DEEP", "REM"]
hrv = pd.read_csv("artifacts/hrv-cache.csv")
wv = pd.read_csv("artifacts/wavelet-cache.csv").drop(columns=["label"])
merged = hrv.merge(wv, on=["subject_id", "epoch_index"], how="inner")
HRV_COLS = [c for c in hrv.columns if c not in ("subject_id", "epoch_index", "label")]
WV_COLS = [c for c in wv.columns if c not in ("subject_id", "epoch_index")]
SPECTRAL = ["lfPower", "hfPower", "lfhfRatio", "vlfPower"]
print(f"{len(merged)} common epochs, {merged.subject_id.nunique()} subjects")
print("medie wavelet per classe:")
for c in WV_COLS:
    m = [merged.groupby("label")[c].mean()[k] for k in range(4)]
    print(f"  {c:<12}" + "".join(f"{v:>11.3f}" for v in m))

CONFIGS = {
    "A) HRV with Welch (reference)": HRV_COLS,
    "B) HRV + wavelet": HRV_COLS + WV_COLS,
    "C) wavelet instead of Welch": [c for c in HRV_COLS if c not in SPECTRAL] + WV_COLS,
}
splits = split_subjects(sorted(merged.subject_id.unique().tolist()), train_frac=0.6, val_frac=0.2, seed=20260807)

for label, cols in CONFIGS.items():
    df = merged.copy()
    stats = fit_normalization(df[df.subject_id.isin(splits["train"])][cols])
    df[cols] = apply_normalization(df[cols], stats)
    df["isReal"] = 1.0
    seqs = {}
    for split, ids in splits.items():
        part = df[df.subject_id.isin(ids)]
        X, y, order = build_sequences(part, "subject_id", "epoch_index", "label", cols + ["isReal"])
        seqs[split] = (X, y, [int((part.subject_id == s).sum()) for s in order])
    Xtr, ytr, ltr = seqs["train"]; Xva, yva, lva = seqs["val"]; Xte, yte, lte = seqs["test"]
    i = tf.keras.Input(shape=(None, Xtr.shape[-1]))
    x = tf.keras.layers.Masking(mask_value=0.0)(i)
    x = tf.keras.layers.GRU(64, return_sequences=True)(x)
    x = tf.keras.layers.GRU(32, return_sequences=True)(x)
    m = tf.keras.Model(i, tf.keras.layers.Dense(4, activation="softmax")(x))
    m.compile(optimizer="adam", loss="sparse_categorical_crossentropy", metrics=["sparse_categorical_accuracy"])
    m.fit(Xtr, ytr, sample_weight=sample_weights(ytr, ltr, 4, mode="sqrt"),
          validation_data=(Xva, yva, sample_weights(yva, lva, 4, mode="sqrt")), epochs=150, verbose=0,
          callbacks=[tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=8, restore_best_weights=True)])
    flat = lambda a, L: np.concatenate([r[:l] for r, l in zip(a, L)])
    r = evaluate(flat(yte, lte), flat(np.argmax(m.predict(Xte, verbose=0), axis=-1), lte), n_classes=4)
    print(f"\n### {label} ({len(cols)} feature): kappa {r.cohens_kappa:.3f}  accuracy {r.accuracy:.3f}  bilanciata {r.balanced_accuracy:.3f}")
    print("    F1:", {NAMES[k]: round(v, 3) for k, v in r.per_class_f1.items()}, flush=True)
