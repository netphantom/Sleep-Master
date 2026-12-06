"""Unidirectional GRU (current) vs biLSTM vs biLSTM with +-4 epochs of context.
Same cache, same splits, same class weights, same early stopping."""
import sys, numpy as np, pandas as pd, tensorflow as tf
sys.path.insert(0, "src")
from sleepstage.dataset import EPOCH_FEATURE_COLUMNS, split_subjects, fit_normalization, apply_normalization, build_sequences
from sleepstage.evaluate import evaluate
from sleepstage.train import sample_weights

NAMES = ["WAKE", "LIGHT", "DEEP", "REM"]
CTX = int(sys.argv[1]) if len(sys.argv) > 1 else 0   # epochs of context per side

base = pd.read_csv("artifacts/dataset-cache.csv")
splits = split_subjects(sorted(base["subject_id"].unique().tolist()), train_frac=0.6, val_frac=0.2, seed=20260807)
stats = fit_normalization(base[base["subject_id"].isin(splits["train"])][EPOCH_FEATURE_COLUMNS])
base[EPOCH_FEATURE_COLUMNS] = apply_normalization(base[EPOCH_FEATURE_COLUMNS], stats)

def sequences(ctx):
    out = {}
    for split, ids in splits.items():
        part = base[base.subject_id.isin(ids)]
        X, y, order = build_sequences(part, "subject_id", "epoch_index", "label", EPOCH_FEATURE_COLUMNS)
        if ctx:
            # +-ctx epochs of context concatenated on every timestep: approximates
            # the literature's 4.5 min window without touching the device
            X = np.concatenate([np.roll(X, shift, axis=1) for shift in range(ctx, -ctx - 1, -1)], axis=-1)
        lens = [int((part.subject_id == s).sum()) for s in order]
        out[split] = (X.astype(np.float32), y, lens)
    return out

def gru(n_features):
    i = tf.keras.Input(shape=(None, n_features))
    x = tf.keras.layers.Masking(mask_value=0.0)(i)
    x = tf.keras.layers.GRU(64, return_sequences=True)(x)
    x = tf.keras.layers.GRU(32, return_sequences=True)(x)
    return tf.keras.Model(i, tf.keras.layers.Dense(4, activation="softmax")(x), name="gru_unidirezionale")

def bilstm(n_features):
    i = tf.keras.Input(shape=(None, n_features))
    x = tf.keras.layers.Masking(mask_value=0.0)(i)
    x = tf.keras.layers.Dense(32, activation="relu")(x)          # Radha's "domain layer"
    x = tf.keras.layers.Dropout(0.2)(x)
    x = tf.keras.layers.Bidirectional(tf.keras.layers.LSTM(64, return_sequences=True, dropout=0.5))(x)
    x = tf.keras.layers.Dense(32, activation="relu")(x)
    return tf.keras.Model(i, tf.keras.layers.Dense(4, activation="softmax")(x), name="bilstm")

def run(name, build, seqs):
    Xtr, ytr, ltr = seqs["train"]; Xva, yva, lva = seqs["val"]; Xte, yte, lte = seqs["test"]
    model = build(Xtr.shape[-1])
    model.compile(optimizer="adam", loss="sparse_categorical_crossentropy", metrics=["sparse_categorical_accuracy"])
    model.fit(Xtr, ytr, sample_weight=sample_weights(ytr, ltr, 4),
              validation_data=(Xva, yva, sample_weights(yva, lva, 4)), epochs=150, verbose=0,
              callbacks=[tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=8, restore_best_weights=True)])
    flat = lambda a, L: np.concatenate([r[:l] for r, l in zip(a, L)])
    r = evaluate(flat(yte, lte), flat(np.argmax(model.predict(Xte, verbose=0), axis=-1), lte), n_classes=4)
    print(f"\n### {name} ({model.count_params()} parametri, {Xtr.shape[-1]} feature/timestep)")
    print(f"    accuracy {r.accuracy:.3f}  balanced {r.balanced_accuracy:.3f}  kappa {r.cohens_kappa:.3f}")
    print("    F1:", {NAMES[k]: round(v, 3) for k, v in r.per_class_f1.items()}, flush=True)
    return r.cohens_kappa

s0 = sequences(0)
run("GRU unidirezionale 64/32 (riferimento)", gru, s0)
run("biLSTM 2x64 + dense", bilstm, s0)
if CTX:
    run(f"biLSTM 2x64 + context +-{CTX} epochs", bilstm, sequences(CTX))
