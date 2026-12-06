# SleepMaster

**A private, offline sleep tracker for the Beurer SleepExpert / EarlySense contactless sensor.**

SleepMaster talks to the under-mattress sensor directly over Bluetooth Low Energy and does
everything on the phone: signal processing, sleep detection, scoring and sleep-stage
estimation. No account, no cloud, no data leaving the device.

> **Not affiliated with, endorsed by, or supported by Beurer or EarlySense.**
> Product names are used only to say which hardware this app works with.
> SleepMaster is not a medical device and must not be used for diagnosis.

<p align="center">
  <img src="docs/screenshots/night.png" width="23%" alt="Night tab: bedtime suggestion, evening notes, last 7 nights">
  <img src="docs/screenshots/night-detail.png" width="23%" alt="Night detail: sleep/wake band, sleep stages, score breakdown">
  <img src="docs/screenshots/history-compare.png" width="23%" alt="History: this week compared with last week">
  <img src="docs/screenshots/ideal-sleep.png" width="23%" alt="Ideal sleep: bedtimes based on 90-minute cycles">
</p>

## Features

- **Direct BLE connection** to the sensor, kept alive by a foreground service all night,
  with automatic reconnection.
- **On-device signal processing** (C++17 core, no dependencies): heart rate, breathing rate,
  movement and heart-rate variability from the raw piezo signal.
- **Automatic sleep sessions**: the night opens and closes by itself, naps included.
- **Sleep score** from duration, efficiency, time to fall asleep, time awake and awakenings,
  with the breakdown of each part.
- **Sleep stages** (light / deep / REM, an *estimate*): a small recurrent network running
  on the phone with LiteRT, trained on heart, breathing and movement features only, no EEG.
- **History**: calendar with a score ring per night, week/month comparison, and notes
  (caffeine, alcohol, exercise, screens, stress) correlated with your nights.
- **Ideal sleep**: bedtime or wake-up time based on 90-minute cycles and on how long *you*
  usually take to fall asleep.
- **Your data stays yours**: a local SQLite database, on internal storage or the SD card.
- Available in English, Italian, German, French and Spanish.

<details>
<summary>More screenshots</summary>
<p align="center">
  <img src="docs/screenshots/history-calendar.png" width="23%" alt="History calendar">
  <img src="docs/screenshots/night-detail-vitals.png" width="23%" alt="Heart rate and breathing through the night">
  <img src="docs/screenshots/settings.png" width="23%" alt="Settings">
</p>
</details>

## How it works

```
 sensor ──BLE──▶ app (Kotlin) ──JNI──▶ core (C++17)
                  │                     ├─ band-pass filters, beat and breath detection
                  │                     ├─ heart / breathing rate, movement gate
                  │                     └─ HRV features over a 270 s window
                  ├─ session detection, 30 s epochs, Room database
                  ├─ sleep-stage model (LiteRT, trained in ml/)
                  └─ Jetpack Compose UI
```

| Folder | What it is |
|---|---|
| [`app/`](app) | Android app (Kotlin, Jetpack Compose, Room, LiteRT). |
| [`core/`](core) | DSP core in C++17, no external dependencies; called from the app through JNI and from `ml/` through ctypes, so training and the phone use the very same code. |
| [`ml/`](ml) | Sleep-stage model training (Python, TensorFlow) on the [MESA](https://sleepdata.org/datasets/mesa) polysomnography dataset, and export to the app. |

## Building

### App

Requirements: Android Studio (or the Android SDK) with the NDK and CMake, JDK 21.
Android 9 (API 28) or later on the phone.

```bash
cd app
./gradlew assembleDebug          # build
./gradlew testDebugUnitTest      # JVM unit tests
./gradlew connectedDebugAndroidTest   # instrumented tests (uninstalls the app afterwards!)
```

### Core only

For working on the signal processing without Android:

```bash
cd core
cmake -G Ninja -B build -DCMAKE_BUILD_TYPE=Debug
cmake --build build
ctest --test-dir build --output-on-failure
```

A few integration tests replay real sensor captures, which are personal data and are not
in this repository; they are skipped when the captures are missing.

### Sleep-stage model

The trained model ships in `app/app/src/main/assets/sleepstage/`. To retrain it you need
your own access to MESA through the National Sleep Research Resource (free, but it requires
a data use agreement); see [`ml/README.md`](ml/README.md). No MESA data is included here.

## Status

Personal project, in active development, tested on a Redmi Note 8T (Android 16).
Next: longer validation nights with the sensor, and support for other sensors.

## Acknowledgements

The sleep-stage model was trained on data from the Multi-Ethnic Study of Atherosclerosis
(MESA) Sleep study, obtained from the National Sleep Research Resource (NSRR):

- Zhang GQ, Cui L, Mueller R, et al. *The National Sleep Research Resource: towards a sleep
  data commons.* J Am Med Inform Assoc. 2018;25(10):1351–1358.
- Chen X, Wang R, Zee P, et al. *Racial/Ethnic Differences in Sleep Disturbances: The
  Multi-Ethnic Study of Atherosclerosis (MESA).* Sleep. 2015;38(6):877–888.

MESA and NSRR are supported by the National Heart, Lung, and Blood Institute; see the
[MESA dataset page](https://sleepdata.org/datasets/mesa) for the full funding
acknowledgement.

Background reading that shaped the approach:

- [Validation of a contact-free sleep monitoring device against polysomnography](https://pmc.ncbi.nlm.nih.gov/articles/PMC5337599/)
- [Deep learning sleep staging from cardiorespiratory and body movement activity](https://pmc.ncbi.nlm.nih.gov/articles/PMC10584883/)
- [Sleep stage classification from heart-rate variability using LSTM networks](https://www.nature.com/articles/s41598-019-49703-y)
- [Respiratory signals for multimodal sleep stage classification (SLEEP, 2025)](https://academic.oup.com/sleep/article/48/9/zsaf091/8112037)
