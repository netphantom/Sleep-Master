# Sleep-staging experiments

Throwaway scripts that produced the numbers behind the choice of HRV features
and of the model. They are not production code and have no tests: they are
kept so that those numbers can be reproduced, not to be maintained.

Run them from `ml/` with `uv run python experiments/<name>.py`. They all read
the caches in `artifacts/` (git-ignored, can be regenerated) and use the same
per-subject splits, seed 20260807.

| script | what it measures | result |
|---|---|---|
| `windows.py` | 20-epoch windows instead of whole nights | κ 0.287 against 0.297: the model is not short of data |
| `diag_signal.py` | class separation in the 8 device features, plus a per-epoch MLP baseline | MLP κ 0.278: the GRU adds about 0.02 |
| `classes.py` | 2 and 3 classes instead of 4 | wake/sleep κ 0.500 |
| `bilstm.py` | GRU against biLSTM against concatenated context | biLSTM 0.313, context 0.255: no gain |
| `hrv_features.py` | builds `hrv-cache.csv`: true HRV from the MESA ECG inter-beat intervals, 4.5 min window | 158 806 epochs, 139 subjects |
| `hrv_train.py` | true HRV against the 8 device features | balanced accuracy 0.528 → 0.583 |
| `hrv_configs.py` | class weights and a beat quality filter | without weights κ 0.439; the beat filter makes it worse |
| `final.py` | features × three levels of class balancing | the loss function is the biggest lever |
| `wavelet.py` | builds `wavelet-cache.csv`: Morlet CWT computed via FFT | 152 660 epochs |
| `wavelet_train.py` | Welch against wavelet | wavelet instead of Welch: κ 0.420, REM F1 0.442 |
| `wavelet2.py` | log ratios and multi-scale 2.5/5/10 min windows | longer windows make it worse |
| `filterbank.py` | causal IIR filter bank against wavelet | REM F1 0.374: the gain is lost |
| `filterbank0.py` | zero-phase filter bank | REM F1 0.259: the worst of all |
| `peak_detector_parity.py` | beat detection on the MESA ECG: `scipy.find_peaks` (used in these experiments) against the core's `BeatDetector` (production) | checked before moving the HRV computation into the core |
| `tune_tracked_peaks.py` | grid of λ × μ × candidate threshold for the dynamic-programming beat detector, on subjects 1-20 | no gain over the greedy detector, which the core kept |

The two filter-bank variants are why the core computes the HRV spectrum with
an FFT instead of the filter bank first suggested.
