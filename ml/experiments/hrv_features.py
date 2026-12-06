"""Upper bound: how much is gained with REAL HRV (inter-beat intervals, a
4.5 min window, LF/HF) instead of the device's 8 raw features?

Decides WHETHER changing the core is worth it. Here scipy detects the beats on
the MESA ECG: it measures the reachable ceiling, not the production pipeline
(the device would need its own equivalent in core/).
"""
import sys, time
from pathlib import Path
import numpy as np, pandas as pd, pyedflib
from scipy import signal
sys.path.insert(0, "src")
from sleepstage.features import _bandpass, _find_channel, ECG_CHANNELS, RESP_EFFORT_CHANNELS
from sleepstage.labels import map_to_four_class, parse_profusion_xml
from sleepstage.actigraphy import movement_flags_for_subject

DATASET = Path("../../research/mesa-dataset")
EPOCH_S, CONTEXT_S = 30.0, 270.0           # 4.5 min centred, as Radha and Sun
VLF, LF, HF = (0.003, 0.04), (0.04, 0.15), (0.15, 0.4)
COLUMNS = ["hrMean","hrStd","sdnn","rmssd","pnn50","ibiP10","ibiP90","ibiRange",
           "lfPower","hfPower","lfhfRatio","vlfPower","respRateMean","respRateStd","moved","reliableFraction"]

def beat_times(ecg, fs):
    band = _bandpass(ecg, fs, (5.0, 20.0)) if fs > 45 else ecg
    env = np.abs(band)
    thr = np.median(env) + 3.0 * (np.percentile(env, 75) - np.percentile(env, 25))
    peaks, _ = signal.find_peaks(band, height=max(thr, 1e-9), distance=int(0.35 * fs))
    return peaks / fs

def breath_times(resp, fs):
    peaks, _ = signal.find_peaks(resp, distance=int(1.67 * fs))
    return peaks / fs

def hrv_features(ibis, times):
    if len(ibis) < 8:
        return None
    hr = 60.0 / ibis
    diffs = np.diff(ibis)
    feats = [hr.mean(), hr.std(), ibis.std() * 1000, np.sqrt(np.mean(diffs ** 2)) * 1000,
             float(np.mean(np.abs(diffs) > 0.05)), np.percentile(ibis, 10) * 1000,
             np.percentile(ibis, 90) * 1000, (ibis.max() - ibis.min()) * 1000]
    grid = np.arange(times[0], times[-1], 0.25)                  # serie IBI interpolata a 4 Hz
    if len(grid) < 32:
        return None
    series = np.interp(grid, times, ibis)
    series = series - series.mean()
    freqs, psd = signal.welch(series, fs=4.0, nperseg=min(len(series), 256))
    power = lambda lo, hi: float(np.trapezoid(psd[(freqs >= lo) & (freqs < hi)], freqs[(freqs >= lo) & (freqs < hi)]))
    lf, hf, vlf = power(*LF), power(*HF), power(*VLF)
    total = lf + hf + vlf
    if total <= 0:
        return None
    return feats + [lf / total, hf / total, lf / hf if hf > 0 else 0.0, vlf / total]

def subject_frame(subject):
    edf = DATASET / "polysomnography" / "edfs" / f"{subject}.edf"
    xml = DATASET / "polysomnography" / "annotations-events-profusion" / f"{subject}-profusion.xml"
    reader = pyedflib.EdfReader(str(edf))
    try:
        ei, ri = _find_channel(reader, ECG_CHANNELS), _find_channel(reader, RESP_EFFORT_CHANNELS)
        efs, rfs = reader.getSampleFrequency(ei), reader.getSampleFrequency(ri)
        ecg, resp = reader.readSignal(ei), reader.readSignal(ri)
    finally:
        reader.close()
    beats = beat_times(ecg, efs)
    breaths = breath_times(_bandpass(resp, rfs, (0.12, 0.6)), rfs)
    flags = movement_flags_for_subject(DATASET, subject) or []
    labels = {i: int(c) for i, raw in parse_profusion_xml(xml.read_text(encoding="utf-8", errors="replace"))
              if (c := map_to_four_class(raw)) is not None}
    n_epochs = int(min(len(ecg) / efs, len(resp) / rfs) // EPOCH_S)
    rows = []
    for epoch in range(n_epochs):
        if epoch not in labels:
            continue
        centre = (epoch + 0.5) * EPOCH_S
        lo, hi = centre - CONTEXT_S / 2, centre + CONTEXT_S / 2
        bt = beats[(beats >= lo) & (beats <= hi)]
        ibis = np.diff(bt)
        keep = (ibis > 0.35) & (ibis < 1.3)                       # the core's physiological band
        ibis, times = ibis[keep], bt[1:][keep]
        feats = hrv_features(ibis, times) if len(ibis) >= 8 else None
        if feats is None:
            continue
        br = breaths[(breaths >= lo) & (breaths <= hi)]
        bi = np.diff(br); bi = bi[(bi > 1.67) & (bi < 8.33)]
        if len(bi) < 4:
            continue
        moved = bool(flags[epoch]) if epoch < len(flags) else False
        rows.append(dict(zip(COLUMNS, feats + [60.0 / bi.mean(), bi.std() * 1000, float(moved),
                                               len(ibis) / (CONTEXT_S / 60.0 * 70)]),
                         **{"subject_id": subject, "epoch_index": epoch, "label": labels[epoch]}))
    return pd.DataFrame(rows)

subjects = sorted(p.stem for p in (DATASET / "polysomnography" / "edfs").glob("*.edf"))
frames, start = [], time.time()
for i, s in enumerate(subjects, 1):
    try:
        f = subject_frame(s)
        if len(f):
            frames.append(f)
    except Exception as exc:
        print(f"  {s}: saltato ({type(exc).__name__}: {exc})", flush=True)
    if i % 20 == 0:
        print(f"  {i}/{len(subjects)} subjects, {time.time()-start:.0f}s", flush=True)
out = pd.concat(frames, ignore_index=True)
out.to_csv("artifacts/hrv-cache.csv", index=False)
print(f"wrote {len(out)} epochs from {out.subject_id.nunique()} subjects to artifacts/hrv-cache.csv")
