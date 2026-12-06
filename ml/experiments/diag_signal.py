"""How much information separates the classes in the 8 features? Two views:
per-class conditional means (with Cohen's d against Wake) and a per-epoch
baseline without temporal context, to find out whether the bottleneck is
the sequence model or the features themselves."""
import sys
import numpy as np, pandas as pd, tensorflow as tf
sys.path.insert(0, "src")
from sleepstage.dataset import EPOCH_FEATURE_COLUMNS, split_subjects, fit_normalization, apply_normalization
from sleepstage.evaluate import evaluate

NAMES = {0: "WAKE", 1: "LIGHT", 2: "DEEP", 3: "REM"}
df = pd.read_csv("artifacts/dataset-cache.csv")
print("class distribution:", {NAMES[k]: f"{v*100:.1f}%" for k, v in df["label"].value_counts(normalize=True).sort_index().items()})
print(f"\nmeans per class ({len(df)} epochs, 139 subjects):")
print(f"{'feature':<28} " + "".join(f"{NAMES[c]:>11}" for c in range(4)) + "   |d| max vs WAKE")
for col in EPOCH_FEATURE_COLUMNS:
    means = [df.loc[df.label == c, col].mean() for c in range(4)]
    sd = df[col].std()
    d = max(abs(means[c] - means[0]) / sd for c in (1, 2, 3)) if sd > 0 else 0.0
    print(f"{col:<28} " + "".join(f"{m:>11.2f}" for m in means) + f"   {d:>8.2f}")

splits = split_subjects(sorted(df["subject_id"].unique().tolist()), train_frac=0.6, val_frac=0.2, seed=20260807)
stats = fit_normalization(df[df["subject_id"].isin(splits["train"])][EPOCH_FEATURE_COLUMNS])
df[EPOCH_FEATURE_COLUMNS] = apply_normalization(df[EPOCH_FEATURE_COLUMNS], stats)
part = lambda name: (df[df.subject_id.isin(splits[name])][EPOCH_FEATURE_COLUMNS].to_numpy(np.float32),
                     df[df.subject_id.isin(splits[name])]["label"].to_numpy(np.int64))
Xtr, ytr = part("train"); Xva, yva = part("val"); Xte, yte = part("test")
counts = np.bincount(ytr, minlength=4).astype(float)
w = counts.sum() / (4 * counts)
mlp = tf.keras.Sequential([tf.keras.layers.Input((8,)), tf.keras.layers.Dense(64, activation="relu"),
                           tf.keras.layers.Dense(32, activation="relu"), tf.keras.layers.Dense(4, activation="softmax")])
mlp.compile(optimizer="adam", loss="sparse_categorical_crossentropy", metrics=["sparse_categorical_accuracy"])
mlp.fit(Xtr, ytr, validation_data=(Xva, yva), epochs=40, batch_size=256, verbose=0,
        sample_weight=w[ytr], callbacks=[tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=5, restore_best_weights=True)])
r = evaluate(yte, np.argmax(mlp.predict(Xte, verbose=0), axis=-1), n_classes=4)
print(f"\nper-epoch MLP baseline (no temporal context): accuracy {r.accuracy:.3f}  balanced {r.balanced_accuracy:.3f}  kappa {r.cohens_kappa:.3f}")
print("F1:", {NAMES[k]: round(v, 3) for k, v in r.per_class_f1.items()})
