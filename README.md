<p align="center">
  <img src="docs/assets/icon/icon-512.png" width="160" alt="SleepMaster icon">
</p>

<h1 align="center">SleepMaster</h1>

<p align="center">
  <b>A private, offline sleep tracker for the Beurer SleepExpert / EarlySense contactless sensor.</b>
</p>

<p align="center">
  <a href="https://github.com/netphantom/Sleep-Master/actions/workflows/tests.yml"><img src="https://github.com/netphantom/Sleep-Master/actions/workflows/tests.yml/badge.svg?branch=main" alt="App tests"></a>
  <a href="https://github.com/netphantom/Sleep-Master/actions/workflows/core-tests.yml"><img src="https://github.com/netphantom/Sleep-Master/actions/workflows/core-tests.yml/badge.svg?branch=main" alt="Core tests"></a>
  <a href="https://github.com/netphantom/Sleep-Master/releases/latest"><img src="https://img.shields.io/github/v/release/netphantom/Sleep-Master?label=download&color=4a6fa5" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-blue" alt="License: GPL-3.0"></a>
  <img src="https://img.shields.io/badge/Android-9%2B-3ddc84?logo=android&logoColor=white" alt="Android 9+">
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7f52ff?logo=kotlin&logoColor=white" alt="Kotlin, Jetpack Compose">
  <img src="https://img.shields.io/badge/C%2B%2B-17-00599c?logo=cplusplus&logoColor=white" alt="C++17">
  <img src="https://img.shields.io/badge/data-stays%20on%20your%20phone-5b6b7f" alt="Your data stays on your phone">
</p>

<p align="center">
  <a href="#for-users">For users</a> ·
  <a href="#for-developers">For developers</a> ·
  <a href="https://github.com/netphantom/Sleep-Master/releases/latest">Download</a>
</p>

<p align="center">
  <img src="docs/screenshots/night.png" width="23%" alt="Night tab: bedtime suggestion, evening notes, last 7 nights">
  <img src="docs/screenshots/night-detail.png" width="23%" alt="Night detail: sleep/wake band, sleep stages, score breakdown">
  <img src="docs/screenshots/history-compare.png" width="23%" alt="History: this week compared with last week">
  <img src="docs/screenshots/ideal-sleep.png" width="23%" alt="Ideal sleep: bedtimes based on 90-minute cycles">
</p>

> **Not affiliated with, endorsed by, or supported by Beurer or EarlySense.**
> Product names are used only to say which hardware this app works with.
> SleepMaster is not a medical device and must not be used for diagnosis or treatment.

---

# For users

SleepMaster connects your phone directly to the under-mattress sensor over Bluetooth and
turns its signal into a picture of your nights: when you fell asleep, how long you slept,
how restless you were, your heart and breathing rate, and an estimate of your sleep stages.
Everything is computed on the phone. There is no account, no cloud and no subscription.

## What you get

| | |
|---|---|
| 🌙 **Automatic nights** | Go to bed: the night starts and ends by itself, naps included. No buttons to press. |
| 📊 **Sleep score** | One number for the night, with what made it: duration, efficiency, time to fall asleep, time awake, awakenings. |
| 🧠 **Sleep stages** | Light, deep and REM sleep, *estimated* from heart, breathing and movement by a small model running on the phone. |
| ❤️ **Heart and breathing** | Heart rate, breathing rate and their variability through the night. |
| 📅 **History** | A calendar with a score ring for each night, week and month comparisons. |
| 📝 **Evening notes** | Mark caffeine, alcohol, exercise, screens or stress, and see how they relate to your nights. |
| ⏰ **Ideal sleep** | When to go to bed or wake up, based on 90-minute cycles and on how long *you* take to fall asleep. |
| 🔒 **Private by design** | Your data is a local database on the phone (internal storage or SD card). Nothing is sent anywhere. |

Available in English, Italian, German, French and Spanish.

<details>
<summary><b>More screenshots</b></summary>
<p align="center">
  <img src="docs/screenshots/history-calendar.png" width="23%" alt="History calendar">
  <img src="docs/screenshots/night-detail-vitals.png" width="23%" alt="Heart rate and breathing through the night">
  <img src="docs/screenshots/settings.png" width="23%" alt="Settings">
</p>
</details>

## What you need

- A **Beurer SleepExpert** (EarlySense-based) under-mattress sensor.
- An **Android 9 or later** phone with Bluetooth Low Energy.
- The phone near the bed and plugged in for the night: the app keeps the connection open
  all night.

## Install

1. Open the [latest release](https://github.com/netphantom/Sleep-Master/releases/latest)
   on your phone and download the `SleepMaster-x.y.z.apk` file.
2. Open the file. Android asks you to allow installing apps from your browser or file
   manager: allow it for this install.
3. Open SleepMaster and follow the three setup steps: **language**, **sensor** and
   **where to keep your data**.

New versions appear on the same page, each with a list of what changed.

## Using it

1. **Before bed**, open the **Night** tab: it shows whether the sensor is connected and
   suggests a bedtime. Optionally add your evening notes.
2. **Sleep.** You don't need to start anything: the night is detected from the sensor.
   A notification shows that SleepMaster is listening.
3. **In the morning**, open the night from **Night** or **History** to see the score,
   the stages and the vitals.

**Permissions.** SleepMaster asks for Bluetooth (to talk to the sensor), notifications
(for the all-night connection) and, on older Android versions, location, which Android
requires for any Bluetooth scan. It never uses your location.

**Battery.** Exclude SleepMaster from battery optimisation if your phone stops apps
during the night (common on Xiaomi, Huawei and Samsung phones).

## Your data

All data stays in a database on your phone. In **Settings → Data storage** you can move
it to the SD card; uninstalling the app deletes it. SleepMaster has no servers, no
analytics and no advertising.

---

# For developers

Contributions are welcome: new sensors, better signal processing, a better model, new
screens or translations. This section explains how the project is put together and
where each kind of change goes.

## Architecture

```
 sensor ──BLE──▶ app (Kotlin) ──JNI──▶ core (C++17)
                  │                     ├─ band-pass filters, beat and breath detection
                  │                     ├─ heart / breathing rate, movement gate
                  │                     └─ HRV features over a 270 s window
                  ├─ session detection, 30 s epochs, Room database
                  ├─ sleep-stage model (LiteRT, trained in ml/)
                  └─ Jetpack Compose UI
```

The signal processing lives in **one** C++ library, used by the phone through JNI and by
the training pipeline through `ctypes`. The model is therefore trained on exactly the
features the phone computes.

| Folder | What it is |
|---|---|
| [`app/`](app) | Android app: Kotlin, Jetpack Compose, Room, LiteRT. |
| [`core/`](core) | DSP core in C++17 with no external dependencies, plus its GoogleTest suite. |
| [`ml/`](ml) | Sleep-stage model: feature extraction on the [MESA](https://sleepdata.org/datasets/mesa) dataset (plus the open [PhysioNet/CinC 2018](https://physionet.org/content/challenge-2018/1.0.0/) nights), training (TensorFlow), export to LiteRT. |

### Inside the app

| Package | Responsibility |
|---|---|
| `SensorConnectionService` | Foreground service that owns the BLE link for the night. |
| `BleGattClient` | Bluetooth scan and GATT connection, driven by the sensor's driver. |
| `sensor/` | What the UI knows about the sensor (descriptor, link state, persistence, service binding); `sensor/driver/` holds the sensor drivers. |
| `EssensorCoreBridge` | JNI bridge to the C++ core. |
| `recording/` | Readings, 30 s epochs and session bookkeeping while a night is recorded. |
| `staging/` | Sleep-stage inference with LiteRT. |
| `nights/` | Night assembly, scoring, period comparisons, habits. |
| `home/`, `history/`, `calculator/`, `settings/`, `onboarding/` | One package per screen, each with its ViewModel. |
| `SleepStore`, `SleepDatabase`, `Migrations` | Room database with exported schemas and tested migrations. |

## Building

Requirements: JDK 21, the Android SDK with NDK and CMake (Android Studio installs them),
and Ninja plus GoogleTest for the core's host tests.

```bash
# App
cd app
./gradlew assembleDebug               # debug APK
./gradlew testDebugUnitTest           # JVM unit tests
./gradlew connectedDebugAndroidTest   # instrumented tests on a device

# Core, without Android
cd core
cmake -G Ninja -B build -DCMAKE_BUILD_TYPE=Debug
cmake --build build && ctest --test-dir build --output-on-failure

# Training pipeline
cd ml
uv sync && uv run pytest
```

> ⚠️ `connectedDebugAndroidTest` **uninstalls the app** when it finishes, deleting its data.
> Back up the phone's data first if you test on the phone you sleep with.

Some core integration tests replay real sensor captures, which are personal data and are
not in this repository; they are skipped when the captures are missing.

## Extending SleepMaster

| You want to… | Start here |
|---|---|
| **Support another sensor** | Implement `SensorDriver` (`app/…/sensor/driver/`): how to recognise the device from its advertisement (name, services, manufacturer data), an optional scan filter, its GATT profile (data and firmware characteristics, start commands, keep-alive, write types) and a `FrameDecoder` for its notifications; then add it to `SensorDrivers.all`. `EsSensorDriver` is the reference. The BLE client and the service need no changes. A sensor whose signal is not the ES-Sensor's piezo format also needs a new entry point in the core: open an issue first. |
| **Improve signal processing** | `core/src/`. Every stage has its own class and tests in `core/test/`. The HRV fields are declared once in the `ES_HRV_FIELDS` X-macro in `core/include/essensor_core.h`: the C struct, the JNI array, the Room columns' order and the Python feature names all derive from it, and contract tests fail if a copy drifts. |
| **Retrain or change the model** | [`ml/README.md`](ml/README.md). You need your own access to MESA through the NSRR. The exported model and its normalisation statistics go to `app/app/src/main/assets/sleepstage/`. |
| **Add a translation** | Copy `app/app/src/main/res/values/strings.xml` into `values-<lang>/` and translate it; add the language to `onboarding/OnboardingLanguages.kt`. |
| **Add a screen** | A package with a `Screen` composable and its `ViewModel`; top-level tabs are one table (`TopLevelTab` in `MainActivity.kt`). |
| **Change the database** | Bump the version in `SleepDatabase`, add the migration to `Migrations.kt` and a migration test next to the existing ones in `app/app/src/androidTest/` (for example `HrvColumnsMigrationTest`); the schema JSON under `app/app/schemas/` is generated by the build. |

### Conventions

- Small classes with one job; shared logic in one place rather than copied.
- Behaviour changes come with tests; refactors keep the tests green and unchanged.
- Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/)
  (`feat(app): …`, `fix(core): …`, `refactor(ml): …`).

## Acknowledgements

The sleep-stage model was trained on data from the Multi-Ethnic Study of Atherosclerosis
(MESA) Sleep study, obtained from the National Sleep Research Resource (NSRR). No MESA data
is included in this repository.

- Zhang GQ, Cui L, Mueller R, et al. *The National Sleep Research Resource: towards a sleep
  data commons.* J Am Med Inform Assoc. 2018;25(10):1351–1358.
- Chen X, Wang R, Zee P, et al. *Racial/Ethnic Differences in Sleep Disturbances: The
  Multi-Ethnic Study of Atherosclerosis (MESA).* Sleep. 2015;38(6):877–888.

MESA and NSRR are supported by the National Heart, Lung, and Blood Institute; see the
[MESA dataset page](https://sleepdata.org/datasets/mesa) for the full funding
acknowledgement.

The training split also includes the open training nights of the PhysioNet/Computing in
Cardiology Challenge 2018 (994 polysomnography recordings, Open Data Commons Attribution
License v1.0). No CinC data is included in this repository either.

- Ghassemi MM, Moody BE, Lehman LH, et al. *You Snooze, You Win: the PhysioNet/Computing in
  Cardiology Challenge 2018.* Comput Cardiol. 2018;45.
- Goldberger AL, Amaral LAN, Glass L, et al. *PhysioBank, PhysioToolkit, and PhysioNet:
  components of a new research resource for complex physiologic signals.* Circulation.
  2000;101(23):e215–e220.

Background reading that shaped the approach:

- [Validation of a contact-free sleep monitoring device against polysomnography](https://pmc.ncbi.nlm.nih.gov/articles/PMC5337599/)
- [Deep learning sleep staging from cardiorespiratory and body movement activity](https://pmc.ncbi.nlm.nih.gov/articles/PMC10584883/)
- [Sleep stage classification from heart-rate variability using LSTM networks](https://www.nature.com/articles/s41598-019-49703-y)
- [Respiratory signals for multimodal sleep stage classification (SLEEP, 2025)](https://academic.oup.com/sleep/article/48/9/zsaf091/8112037)

## License

SleepMaster is free software, released under the [GNU General Public License v3.0](LICENSE).
You may use, study, modify and share it; versions you distribute must stay under the same
license, with their source code.
