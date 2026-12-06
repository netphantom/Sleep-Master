"""How many classes can these features separate? Same GRU, same splits, same
pipeline: only the granularity of the labels changes."""
import sys
import numpy as np, pandas as pd
sys.path.insert(0, "src")
from sleepstage.dataset import EPOCH_FEATURE_COLUMNS, split_subjects, fit_normalization, apply_normalization, build_sequences
from sleepstage.evaluate import evaluate
from sleepstage.train import train_model, sample_weights

SCHEMES = {
    "2 classes (Wake/Sleep)": ({0: 0, 1: 1, 2: 1, 3: 1}, ["WAKE", "SLEEP"]),
    "3 classes (Wake/NREM/REM)": ({0: 0, 1: 1, 2: 1, 3: 2}, ["WAKE", "NREM", "REM"]),
    "3 classes (Wake/Light/Deep+REM)": ({0: 0, 1: 1, 2: 2, 3: 2}, ["WAKE", "LIGHT", "DEEP+REM"]),
}
base = pd.read_csv("artifacts/dataset-cache.csv")
splits = split_subjects(sorted(base["subject_id"].unique().tolist()), train_frac=0.6, val_frac=0.2, seed=20260807)
stats = fit_normalization(base[base["subject_id"].isin(splits["train"])][EPOCH_FEATURE_COLUMNS])
base[EPOCH_FEATURE_COLUMNS] = apply_normalization(base[EPOCH_FEATURE_COLUMNS], stats)

for name, (mapping, labels) in SCHEMES.items():
    df = base.copy()
    df["label"] = df["label"].map(mapping)
    n = len(labels)
    seqs = {}
    for split, ids in splits.items():
        part = df[df.subject_id.isin(ids)]
        X, y, order = build_sequences(part, "subject_id", "epoch_index", "label", EPOCH_FEATURE_COLUMNS)
        seqs[split] = (X, y, [int((part.subject_id == s).sum()) for s in order])
    Xtr, ytr, ltr = seqs["train"]; Xva, yva, lva = seqs["val"]; Xte, yte, lte = seqs["test"]
    model = train_model(Xtr, ytr, Xva, yva, n_classes=n, epochs=100, hidden_units=64,
                        train_sample_weight=sample_weights(ytr, ltr, n),
                        val_sample_weight=sample_weights(yva, lva, n))
    flat = lambda a, L: np.concatenate([r[:l] for r, l in zip(a, L)])
    pred = np.argmax(model.predict(Xte, verbose=0), axis=-1)
    r = evaluate(flat(yte, lte), flat(pred, lte), n_classes=n)
    print(f"\n### {name}: accuracy {r.accuracy:.3f}  balanced {r.balanced_accuracy:.3f}  kappa {r.cohens_kappa:.3f}", flush=True)
    print("   F1:", {labels[k]: round(v, 3) for k, v in r.per_class_f1.items()})
    print("   confusione:", r.confusion_matrix.tolist())
