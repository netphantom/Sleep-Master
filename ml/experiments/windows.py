"""Experiment: windows of N epochs instead of whole nights. Same data, same
split, same model -- only the number of examples the GRU sees changes."""
import sys
import numpy as np, pandas as pd, tensorflow as tf
sys.path.insert(0, "src")
from sleepstage.dataset import EPOCH_FEATURE_COLUMNS, split_subjects, fit_normalization, apply_normalization
from sleepstage.evaluate import evaluate
from sleepstage.train import train_model, sample_weights

WINDOW = int(sys.argv[1]) if len(sys.argv) > 1 else 20
STRIDE = int(sys.argv[2]) if len(sys.argv) > 2 else 10
df = pd.read_csv("artifacts/dataset-cache.csv")
splits = split_subjects(sorted(df["subject_id"].unique().tolist()), train_frac=0.6, val_frac=0.2, seed=20260807)
stats = fit_normalization(df[df["subject_id"].isin(splits["train"])][EPOCH_FEATURE_COLUMNS])
df[EPOCH_FEATURE_COLUMNS] = apply_normalization(df[EPOCH_FEATURE_COLUMNS], stats)

def windows(subject_ids, stride):
    X, y = [], []
    for s in subject_ids:
        g = df[df["subject_id"] == s].sort_values("epoch_index")
        feats = g[EPOCH_FEATURE_COLUMNS].to_numpy(np.float32)
        labels = g["label"].to_numpy(np.int64)
        for start in range(0, len(g) - WINDOW + 1, stride):
            X.append(feats[start:start + WINDOW]); y.append(labels[start:start + WINDOW])
    return np.stack(X), np.stack(y)

Xtr, ytr = windows(splits["train"], STRIDE)
Xva, yva = windows(splits["val"], STRIDE)
Xte, yte = windows(splits["test"], WINDOW)   # no overlap: every epoch counted once
print(f"finestra {WINDOW} passo {STRIDE}: train {Xtr.shape}, val {Xva.shape}, test {Xte.shape}", flush=True)

model = train_model(
    Xtr, ytr, Xva, yva, n_classes=4, epochs=100, hidden_units=64,
    train_sample_weight=sample_weights(ytr, [WINDOW] * len(ytr), 4),
    val_sample_weight=sample_weights(yva, [WINDOW] * len(yva), 4),
)
pred = np.argmax(model.predict(Xte, verbose=0), axis=-1)
r = evaluate(yte.reshape(-1), pred.reshape(-1), n_classes=4)
print(f"\nFINESTRA {WINDOW} passo {STRIDE}: accuracy {r.accuracy:.3f}  balanced {r.balanced_accuracy:.3f}  kappa {r.cohens_kappa:.3f}")
print("F1:", {k: round(v, 3) for k, v in r.per_class_f1.items()})
print(r.confusion_matrix)
