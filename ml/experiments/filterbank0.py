"""A bank of IIR filters (what biquad.cpp would do in the core) against wavelet
and Welch, all else being equal. If the difference is small, the core can
avoid the FFT."""
import sys, time
from pathlib import Path
import numpy as np, pandas as pd, pyedflib, tensorflow as tf
from scipy import signal
sys.path.insert(0, "src")
from sleepstage.features import _bandpass, _find_channel, ECG_CHANNELS
from sleepstage.labels import map_to_four_class, parse_profusion_xml
from sleepstage.dataset import split_subjects, fit_normalization, apply_normalization, build_sequences
from sleepstage.evaluate import evaluate
from sleepstage.train import sample_weights

DATASET = Path("../../research/mesa-dataset"); EPOCH_S, CONTEXT_S, FS = 30.0, 270.0, 4.0
BANDS = {"lf": (0.04, 0.15), "hf": (0.15, 0.4)}      # VLF scartata: discrimina poco
NAMES = ["WAKE", "LIGHT", "DEEP", "REM"]
FB_COLS = ["fbLfE","fbLfCv","fbHfE","fbHfCv","fbLfhfLogMed","fbLfhfLogStd","fbLfhfLogDrift"]
SOS = {n: signal.butter(2, (lo, hi), btype="bandpass", fs=FS, output="sos") for n, (lo, hi) in BANDS.items()}

def filterbank_features(series):
    env = {}
    for name, sos in SOS.items():
        y = signal.sosfiltfilt(sos, series)                 # zero phase: filtfilt_like, already in the core
        # smoothed power envelope: a 30 s moving average (120 samples at 4 Hz)
        p = y ** 2
        k = min(40, max(4, len(p) // 8))
        env[name] = np.convolve(p, np.ones(k) / k, mode="valid")
    n = min(len(env["lf"]), len(env["hf"]))
    lf, hf = env["lf"][:n], env["hf"][:n]
    total = lf.mean() + hf.mean() + 1e-12
    ratio = np.log((lf + 1e-12) / (hf + 1e-12))
    return [float(np.log1p(lf.mean() / total * 1e3)), float(lf.std() / (lf.mean() + 1e-12)),
            float(np.log1p(hf.mean() / total * 1e3)), float(hf.std() / (hf.mean() + 1e-12)),
            float(np.median(ratio)), float(np.std(ratio)), float(np.mean(np.abs(np.diff(ratio))))]

def beats_of(subject):
    r = pyedflib.EdfReader(str(DATASET/"polysomnography"/"edfs"/f"{subject}.edf"))
    try:
        i = _find_channel(r, ECG_CHANNELS); fs = r.getSampleFrequency(i); ecg = r.readSignal(i)
    finally:
        r.close()
    band = _bandpass(ecg, fs, (5.0, 20.0)); env = np.abs(band)
    thr = np.median(env) + 3.0*(np.percentile(env,75)-np.percentile(env,25))
    peaks, _ = signal.find_peaks(band, height=max(thr,1e-9), distance=int(0.35*fs))
    return peaks/fs, len(ecg)/fs

def subject_frame(subject):
    beats, dur = beats_of(subject)
    xml = DATASET/"polysomnography"/"annotations-events-profusion"/f"{subject}-profusion.xml"
    labels = {i: int(c) for i, raw in parse_profusion_xml(xml.read_text(encoding="utf-8", errors="replace"))
              if (c := map_to_four_class(raw)) is not None}
    rows = []
    for epoch in range(int(dur//EPOCH_S)):
        if epoch not in labels: continue
        c = (epoch+0.5)*EPOCH_S
        bt = beats[(beats >= c-CONTEXT_S/2) & (beats <= c+CONTEXT_S/2)]
        ibis = np.diff(bt); keep = (ibis > 0.35) & (ibis < 1.3)
        ibis, times = ibis[keep], bt[1:][keep]
        if len(ibis) < 60: continue
        grid = np.arange(times[0], times[-1], 1.0/FS)
        if len(grid) < 256: continue
        series = np.interp(grid, times, ibis); series = series - series.mean()
        rows.append(dict(zip(FB_COLS, filterbank_features(series)),
                         **{"subject_id": subject, "epoch_index": epoch}))
    return pd.DataFrame(rows)

subjects = sorted(p.stem for p in (DATASET/"polysomnography"/"edfs").glob("*.edf"))
frames, start = [], time.time()
for i, s in enumerate(subjects, 1):
    try:
        f = subject_frame(s)
        if len(f): frames.append(f)
    except Exception as e: print(f"  {s}: {type(e).__name__}", flush=True)
    if i % 30 == 0: print(f"  {i}/{len(subjects)}, {time.time()-start:.0f}s", flush=True)
fb = pd.concat(frames, ignore_index=True)
fb.to_csv("artifacts/filterbank0-cache.csv", index=False)

hrv = pd.read_csv("artifacts/hrv-cache.csv")
wv = pd.read_csv("artifacts/wavelet-cache.csv").drop(columns=["label"])
m = hrv.merge(wv, on=["subject_id","epoch_index"]).merge(fb, on=["subject_id","epoch_index"])
HRV = [c for c in hrv.columns if c not in ("subject_id","epoch_index","label")]
WV = [c for c in wv.columns if c not in ("subject_id","epoch_index")]
SPECTRAL = ["lfPower","hfPower","lfhfRatio","vlfPower"]
NONSPEC = [c for c in HRV if c not in SPECTRAL]
print(f"\n{len(m)} common epochs, {m.subject_id.nunique()} subjects", flush=True)
splits = split_subjects(sorted(m.subject_id.unique().tolist()), train_frac=0.6, val_frac=0.2, seed=20260807)

def run(label, cols):
    d = m.copy()
    stats = fit_normalization(d[d.subject_id.isin(splits["train"])][cols])
    d[cols] = apply_normalization(d[cols], stats); d["isReal"] = 1.0
    seqs = {}
    for split, ids in splits.items():
        part = d[d.subject_id.isin(ids)]
        X, y, order = build_sequences(part, "subject_id", "epoch_index", "label", cols+["isReal"])
        seqs[split] = (X, y, [int((part.subject_id == s).sum()) for s in order])
    Xtr,ytr,ltr = seqs["train"]; Xva,yva,lva = seqs["val"]; Xte,yte,lte = seqs["test"]
    i = tf.keras.Input(shape=(None, Xtr.shape[-1])); x = tf.keras.layers.Masking(0.0)(i)
    x = tf.keras.layers.GRU(64, return_sequences=True)(x); x = tf.keras.layers.GRU(32, return_sequences=True)(x)
    mo = tf.keras.Model(i, tf.keras.layers.Dense(4, activation="softmax")(x))
    mo.compile(optimizer="adam", loss="sparse_categorical_crossentropy", metrics=["sparse_categorical_accuracy"])
    mo.fit(Xtr, ytr, sample_weight=sample_weights(ytr,ltr,4,mode="sqrt"),
           validation_data=(Xva,yva,sample_weights(yva,lva,4,mode="sqrt")), epochs=150, verbose=0,
           callbacks=[tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=8, restore_best_weights=True)])
    flat = lambda a,L: np.concatenate([r[:l] for r,l in zip(a,L)])
    r = evaluate(flat(yte,lte), flat(np.argmax(mo.predict(Xte,verbose=0),axis=-1),lte), n_classes=4)
    print(f"### {label} ({len(cols)} feature): kappa {r.cohens_kappa:.3f}  accuracy {r.accuracy:.3f}  bilanciata {r.balanced_accuracy:.3f}")
    print("    F1:", {NAMES[k]: round(v,3) for k,v in r.per_class_f1.items()}, flush=True)

run("Welch (riferimento)", HRV)
run("Morlet wavelet", NONSPEC + WV)
run("zero-phase filter bank, 10s envelope", NONSPEC + FB_COLS)
