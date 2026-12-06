"""Does the wavelet help? A comparison with all else equal:
  A) 16 HRV features with band powers from Welch (reference)
  B) A + wavelet features on the IBI series: energy per band AND its variability
     over time inside the window (what Welch, assuming stationarity, cannot
     give)
  C) wavelet features only (+ the non-spectral ones)
Morlet CWT implemented with the FFT in numpy, no new dependency.
"""
import sys, time
from pathlib import Path
import numpy as np, pandas as pd, pyedflib, tensorflow as tf
from scipy import signal
sys.path.insert(0, "src")
from sleepstage.features import _bandpass, _find_channel, ECG_CHANNELS, RESP_EFFORT_CHANNELS
from sleepstage.labels import map_to_four_class, parse_profusion_xml
from sleepstage.dataset import split_subjects, fit_normalization, apply_normalization, build_sequences
from sleepstage.evaluate import evaluate
from sleepstage.train import sample_weights

DATASET = Path("../../research/mesa-dataset")
EPOCH_S, CONTEXT_S, FS_IBI = 30.0, 270.0, 4.0
BANDS = {"vlf": (0.003, 0.04), "lf": (0.04, 0.15), "hf": (0.15, 0.4)}
NAMES = ["WAKE", "LIGHT", "DEEP", "REM"]

def morlet_cwt(x, fs, freqs, w0=6.0):
    """Morlet CWT via the FFT: returns |W| with shape (len(freqs), len(x))."""
    n = len(x)
    xf = np.fft.fft(x, n)
    omega = 2 * np.pi * np.fft.fftfreq(n, d=1.0 / fs)
    out = np.empty((len(freqs), n))
    for i, f in enumerate(freqs):
        scale = w0 / (2 * np.pi * f)
        # Morlet in the Fourier domain (energy-normalized)
        psi = np.sqrt(2 * np.pi * scale * fs) * np.pi ** -0.25 * np.exp(-0.5 * (scale * omega - w0) ** 2)
        out[i] = np.abs(np.fft.ifft(xf * psi))
    return out

FREQS = np.geomspace(0.01, 0.45, 24)

def wavelet_features(series):
    power = morlet_cwt(series, FS_IBI, FREQS) ** 2
    total = power.sum() + 1e-12
    feats = []
    for lo, hi in BANDS.values():
        sel = (FREQS >= lo) & (FREQS < hi)
        band = power[sel].mean(axis=0) if sel.any() else np.zeros(power.shape[1])
        feats += [float(band.mean() / total * power.shape[1]),            # energia relativa
                  float(band.std() / (band.mean() + 1e-12))]             # non-stationarity (CV over time)
    sel_lf = (FREQS >= BANDS["lf"][0]) & (FREQS < BANDS["lf"][1])
    sel_hf = (FREQS >= BANDS["hf"][0]) & (FREQS < BANDS["hf"][1])
    ratio = power[sel_lf].mean(axis=0) / (power[sel_hf].mean(axis=0) + 1e-12)
    feats += [float(np.median(ratio)), float(np.std(ratio)),
              float(np.mean(np.abs(np.diff(ratio))))]                     # quanto LF/HF si muove
    return feats

WAVELET_COLS = ["wvVlfE","wvVlfCv","wvLfE","wvLfCv","wvHfE","wvHfCv","wvLfhfMed","wvLfhfStd","wvLfhfDrift"]

def beat_times(ecg, fs):
    band = _bandpass(ecg, fs, (5.0, 20.0))
    env = np.abs(band)
    thr = np.median(env) + 3.0 * (np.percentile(env, 75) - np.percentile(env, 25))
    peaks, _ = signal.find_peaks(band, height=max(thr, 1e-9), distance=int(0.35 * fs))
    return peaks / fs

def subject_frame(subject):
    edf = DATASET / "polysomnography" / "edfs" / f"{subject}.edf"
    xml = DATASET / "polysomnography" / "annotations-events-profusion" / f"{subject}-profusion.xml"
    reader = pyedflib.EdfReader(str(edf))
    try:
        ei = _find_channel(reader, ECG_CHANNELS)
        efs, ecg = reader.getSampleFrequency(ei), reader.readSignal(ei)
    finally:
        reader.close()
    beats = beat_times(ecg, efs)
    labels = {i: int(c) for i, raw in parse_profusion_xml(xml.read_text(encoding="utf-8", errors="replace"))
              if (c := map_to_four_class(raw)) is not None}
    rows = []
    for epoch in range(int(len(ecg) / efs // EPOCH_S)):
        if epoch not in labels:
            continue
        centre = (epoch + 0.5) * EPOCH_S
        bt = beats[(beats >= centre - CONTEXT_S / 2) & (beats <= centre + CONTEXT_S / 2)]
        ibis = np.diff(bt)
        keep = (ibis > 0.35) & (ibis < 1.3)
        ibis, times = ibis[keep], bt[1:][keep]
        if len(ibis) < 60:
            continue
        grid = np.arange(times[0], times[-1], 1.0 / FS_IBI)
        if len(grid) < 128:
            continue
        series = np.interp(grid, times, ibis); series = series - series.mean()
        rows.append(dict(zip(WAVELET_COLS, wavelet_features(series)),
                         **{"subject_id": subject, "epoch_index": epoch, "label": labels[epoch]}))
    return pd.DataFrame(rows)

subjects = sorted(p.stem for p in (DATASET / "polysomnography" / "edfs").glob("*.edf"))
frames, start = [], time.time()
for i, s in enumerate(subjects, 1):
    try:
        f = subject_frame(s)
        if len(f): frames.append(f)
    except Exception as exc:
        print(f"  {s}: saltato ({type(exc).__name__})", flush=True)
    if i % 25 == 0: print(f"  {i}/{len(subjects)}, {time.time()-start:.0f}s", flush=True)
wv = pd.concat(frames, ignore_index=True)
wv.to_csv("artifacts/wavelet-cache.csv", index=False)
print(f"wavelet: {len(wv)} epochs from {wv.subject_id.nunique()} subjects", flush=True)
