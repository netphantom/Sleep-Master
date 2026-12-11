# SleepMaster ML — training pipeline

Offline pipeline that turns the MESA PSG dataset into a trained
sleep-phase classifier (Wake/Light/Deep/REM), exported to TFLite for
the Android app to run on the phone. Not needed to build or use
the app itself.

## Setup

```bash
uv sync
```

## Dataset

Requires a local copy of the [MESA](https://sleepdata.org/datasets/mesa)
dataset from the National Sleep Research Resource. Access needs your own
NSRR account and data use agreement (not automatable); the data is never
part of this repository. The `nsrr` gem downloads it once approved. Expected at `../../research/mesa-dataset/` relative to this
file (sibling to `SleepMaster/`, same convention as
`research/core-test-fixtures/`), with:

```
polysomnography/edfs/mesa-sleep-NNNN.edf                      signals
polysomnography/annotations-events-profusion/*-profusion.xml  30s staging
actigraphy/mesa-sleep-NNNN.csv                                movement
overlap/mesa-actigraphy-psg-overlap.csv                       actigraphy↔PSG alignment
```

A subject needs the EDF, the staging file and actigraphy to be used at
all; without an `overlap` row it is still used, just with no movement
information.

## Running the pipeline

```bash
uv run pytest                      # 40 tests; the dataset is only needed by the
                                   # fixture-marked ones, which skip without it

uv run python scripts/smoke_test.py --limit 5     # feature/label sanity check on
                                                  # real subjects, prints distributions

uv run python -m sleepstage.train --output-dir artifacts/$(date +%F)
```

The model shipped in the app (seed 20261011) was trained on MESA plus the
CinC 2018 nights, on each night's sleep period only:

```bash
uv run python -m sleepstage.cinc --help           # downloads the CinC 2018 training
                                                  # records one at a time into a resumable cache
uv run python -m sleepstage.train --output-dir artifacts/cinc-spt20-20261011 --seed 20261011 \
  --cache-path artifacts/dataset-cache-allepochs.csv \
  --extra-cache artifacts/cinc-cache.csv --sleep-period-margin 20
```

CinC nights go to the training split only, so validation and test stay
MESA subjects. Over three seeds this lifts MESA balanced accuracy from
0.49 to 0.54 with HRV and from 0.38 to 0.42 without it.

`train` builds the dataset, splits it by subject (60/20/20), fits
normalization on the train split only, trains the GRU with
class-balanced sample weights, scores the held-out subjects and writes
the artifacts. Flags:

| flag | default | meaning |
|---|---|---|
| `--dataset-dir` | `../../research/mesa-dataset` | the MESA download |
| `--fixtures-dir` | `../../research/core-test-fixtures` | real captures used to calibrate the hardware noise |
| `--output-dir` | *(required)* | where the artifacts land |
| `--epochs` | 20 | training epochs (early stopping on val loss) |
| `--hidden-units` | 64 | first GRU width (second is half) |
| `--limit` | 0 | use at most N subjects (0 = all) |
| `--min-subjects` | 50 | refuse to train on a smaller sample |
| `--seed` | 20260807 | split and noise seed |
| `--no-noise` | off | skip the calibrated hardware-noise injection |

Output in `--output-dir`:

- `model_step.tflite` — a **single-step** copy of the trained model:
  signature `step`, inputs `x[1,28]`, `h1[1,64]`, `h2[1,32]`, outputs
  `p[1,4]`, `h1_next`, `h2_next`. The caller carries the two GRU states
  forward one 30 s epoch at a time from zero, which is exactly what the
  trained model computes over a whole night. Builtin TFLite ops only, so
  the app needs no Flex delegate.
- `model_version.txt` — first 12 hex digits of the SHA-256 of
  `model_step.tflite`.
- `normalization_stats.json` — `feature_order` (the input vector's
  column order — do not infer it from key order) and per-column
  `[mean, std]`.
- `label_map.json` — class index → name.
- `report.json` — accuracy, balanced accuracy, Cohen's κ, confusion
  matrix, per-class F1, which subjects were in which split, which were
  skipped and why, how many epochs were scored, the model version and
  `step_parity_max_abs_error`: the largest difference between the
  stepped `.tflite` and the trained model over the first held-out night
  (`golden_subject`). Above `1e-4` the run exits 1.
- `golden.json` — the first 30 epochs of that night, raw (before
  normalization) in `feature_order`, with the trained model's
  probabilities: the fixture of the app's on-device parity test.
- `model.keras` — the trained model itself, for re-exporting without
  retraining.

`evaluate.py` and `export.py` are libraries used by `train`, not CLIs.

## Native dependency

`beat_detector_ffi.py` loads `core/build-shared/libessensor_core.so` for
both `es_beat_detector_analyze` and the `es_core_*` handle API (the
latter replays real capture fixtures through the production
`SignalProcessor` to calibrate the noise model). Build it first if it
doesn't exist:

```bash
cd ../core
cmake -G Ninja -B build-shared -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=ON
cmake --build build-shared
```

## Train/production parity

Features are deliberately computed the way the device computes them, not
the way that is convenient here: a 30s epoch is six overlapping 12s
sub-windows polled every 5s, a sub-window counts as reliable only if the
periodicity confidence clears 0.15 and the movement gate says quiet, and
the epoch row averages only the reliable sub-windows (0.0 when none is),
exactly as `SleepEpochFeatureAggregator` does on device. Known remaining
gaps are documented in the design spec.

## Beat accuracy

`sleepstage.beat_accuracy` measures the production beat detector against the
R peaks of the MESA ECG: PPV, sensitivity, phase jitter, and the median RMSSD
of the raw detector, of the detector after the core's interval cleaning, and
of the cleaned reference. The decisive number is the distance between the last
two. It runs the detector through the same functions `features.py` uses, so it
measures exactly what feeds the model.

```bash
uv run python -m sleepstage.beat_accuracy --subjects 20 --output artifacts/beat-accuracy.json \
    --max-deviation 0.15 0.20 0.25
```
