"""1) wavelet with the ratios on a log scale (heavy tails spoil the
      z normalization)
   2) HRV features on multi-scale windows (2.5 / 5 / 10 min), which the BCG
      work with 232 features points to as the most informative
"""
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

DATASET = Path("../../research/mesa-dataset"); EPOCH_S = 30.0; FS = 4.0
SCALES = {"2m5": 150.0, "5m": 300.0, "10m": 600.0}
BANDS = {"vlf": (0.003, 0.04), "lf": (0.04, 0.15), "hf": (0.15, 0.4)}
FREQS = np.geomspace(0.01, 0.45, 24)
NAMES = ["WAKE", "LIGHT", "DEEP", "REM"]

def morlet(x, freqs, w0=6.0):
    n = len(x); xf = np.fft.fft(x); omega = 2*np.pi*np.fft.fftfreq(n, d=1.0/FS)
    out = np.empty((len(freqs), n))
    for i, f in enumerate(freqs):
        s = w0/(2*np.pi*f)
        psi = np.sqrt(2*np.pi*s*FS)*np.pi**-0.25*np.exp(-0.5*(s*omega-w0)**2)
        out[i] = np.abs(np.fft.ifft(xf*psi))
    return out

def window_features(ibis, times, tag):
    hr = 60.0/ibis; d = np.diff(ibis)
    f = {f"hr_{tag}": hr.mean(), f"hrStd_{tag}": hr.std(), f"sdnn_{tag}": ibis.std()*1000,
         f"rmssd_{tag}": np.sqrt(np.mean(d**2))*1000, f"pnn50_{tag}": float(np.mean(np.abs(d) > 0.05))}
    grid = np.arange(times[0], times[-1], 1.0/FS)
    if len(grid) < 128: return None
    series = np.interp(grid, times, ibis); series -= series.mean()
    p = morlet(series, FREQS)**2; total = p.sum() + 1e-12
    for name, (lo, hi) in BANDS.items():
        sel = (FREQS >= lo) & (FREQS < hi)
        band = p[sel].mean(axis=0)
        f[f"wv{name}E_{tag}"] = float(np.log1p(band.mean()/total*p.shape[1]*1e3))
        f[f"wv{name}Cv_{tag}"] = float(band.std()/(band.mean()+1e-12))
    lf = p[(FREQS >= BANDS["lf"][0]) & (FREQS < BANDS["lf"][1])].mean(axis=0)
    hf = p[(FREQS >= BANDS["hf"][0]) & (FREQS < BANDS["hf"][1])].mean(axis=0)
    ratio = np.log((lf + 1e-12)/(hf + 1e-12))          # log: la coda pesante sparisce
    f[f"wvLfhfLogMed_{tag}"] = float(np.median(ratio))
    f[f"wvLfhfLogStd_{tag}"] = float(np.std(ratio))
    f[f"wvLfhfLogDrift_{tag}"] = float(np.mean(np.abs(np.diff(ratio))))
    return f

def beats_of(subject):
    reader = pyedflib.EdfReader(str(DATASET/"polysomnography"/"edfs"/f"{subject}.edf"))
    try:
        i = _find_channel(reader, ECG_CHANNELS); fs = reader.getSampleFrequency(i); ecg = reader.readSignal(i)
    finally:
        reader.close()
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
        centre = (epoch+0.5)*EPOCH_S; row = {}
        ok = True
        for tag, span in SCALES.items():
            bt = beats[(beats >= centre-span/2) & (beats <= centre+span/2)]
            ibis = np.diff(bt); keep = (ibis > 0.35) & (ibis < 1.3)
            ibis, times = ibis[keep], bt[1:][keep]
            if len(ibis) < 60: ok = False; break
            f = window_features(ibis, times, tag)
            if f is None: ok = False; break
            row.update(f)
        if ok:
            rows.append({**row, "subject_id": subject, "epoch_index": epoch, "label": labels[epoch]})
    return pd.DataFrame(rows)

subjects = sorted(p.stem for p in (DATASET/"polysomnography"/"edfs").glob("*.edf"))
frames, start = [], time.time()
for i, s in enumerate(subjects, 1):
    try:
        f = subject_frame(s)
        if len(f): frames.append(f)
    except Exception as e: print(f"  {s}: {type(e).__name__}", flush=True)
    if i % 25 == 0: print(f"  {i}/{len(subjects)}, {time.time()-start:.0f}s", flush=True)
df = pd.concat(frames, ignore_index=True)
df.to_csv("artifacts/multiscale-cache.csv", index=False)
ALL = [c for c in df.columns if c not in ("subject_id","epoch_index","label")]
print(f"\n{len(df)} epochs, {len(ALL)} features", flush=True)

splits = split_subjects(sorted(df.subject_id.unique().tolist()), train_frac=0.6, val_frac=0.2, seed=20260807)
def run(label, cols):
    d = df.copy()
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
    m = tf.keras.Model(i, tf.keras.layers.Dense(4, activation="softmax")(x))
    m.compile(optimizer="adam", loss="sparse_categorical_crossentropy", metrics=["sparse_categorical_accuracy"])
    m.fit(Xtr, ytr, sample_weight=sample_weights(ytr,ltr,4,mode="sqrt"),
          validation_data=(Xva,yva,sample_weights(yva,lva,4,mode="sqrt")), epochs=150, verbose=0,
          callbacks=[tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=8, restore_best_weights=True)])
    flat = lambda a,L: np.concatenate([r[:l] for r,l in zip(a,L)])
    r = evaluate(flat(yte,lte), flat(np.argmax(m.predict(Xte,verbose=0),axis=-1),lte), n_classes=4)
    print(f"### {label} ({len(cols)} feature): kappa {r.cohens_kappa:.3f}  accuracy {r.accuracy:.3f}  bilanciata {r.balanced_accuracy:.3f}")
    print("    F1:", {NAMES[k]: round(v,3) for k,v in r.per_class_f1.items()}, flush=True)

run("2.5 min window only", [c for c in ALL if c.endswith("_2m5")])
run("5 min window only",   [c for c in ALL if c.endswith("_5m")])
run("10 min window only",  [c for c in ALL if c.endswith("_10m")])
run("multi-scala 2.5+5+10 min", ALL)
