<div align="center">

<img src="banner.svg" width="100%" alt="TrafficAI: real-time, on-device traffic vision for Android and iPhone">

<br>

<img src="https://readme-typing-svg.demolab.com?font=JetBrains+Mono&weight=600&size=20&pause=900&color=FF3B3B&center=true&vCenter=true&width=720&lines=Detects+vehicles%2C+plates+and+pedestrians;Tracks+motorcycles+together+with+their+riders;Reads+traffic+lights+and+verifies+STOP+signs;Warns+about+animals+and+closing+vehicles;100%25+on-device+%E2%80%A2+no+cloud+%E2%80%A2+no+account" alt="Animated feature list">

<br>

[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#-install)
[![iPhone](https://img.shields.io/badge/iPhone-Safari_web_app-000000?style=for-the-badge&logo=apple&logoColor=white)][web]
[![Kotlin](https://img.shields.io/badge/Kotlin-Android-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](#-architecture)
[![ONNX Runtime](https://img.shields.io/badge/ONNX_Runtime-INT8-005CED?style=for-the-badge&logo=onnx&logoColor=white)](#-architecture)
[![YOLOv8](https://img.shields.io/badge/YOLOv8-n-111111?style=for-the-badge)](#-architecture)
[![PWA](https://img.shields.io/badge/PWA-iPhone-5A0FC8?style=for-the-badge&logo=pwa&logoColor=white)][web]
<br>
[![CameraX](https://img.shields.io/badge/CameraX-1.4-4285F4?style=for-the-badge&logo=google&logoColor=white)](#-architecture)
[![On-device](https://img.shields.io/badge/AI-on--device-FF3B3B?style=for-the-badge)](#-privacy)
[![License](https://img.shields.io/badge/License-AGPL_v3-blue?style=for-the-badge)](#-license)

<br>

<a href="../../releases/latest"><img src="https://img.shields.io/badge/Android-Download_APK-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android: Download APK" height="44"></a>
&nbsp;&nbsp;
<a href="https://jeaxwdd.github.io/TrafficAI/"><img src="https://img.shields.io/badge/iPhone-Open_in_Safari-000000?style=for-the-badge&logo=apple&logoColor=white" alt="iPhone: Open in Safari" height="44"></a>

<br>

**📱 Now on iPhone, no App Store needed.**<br>
Open the [web app][web] in **Safari** → allow the camera → **Share → Add to Home Screen**.<br>
<sub>Everything still runs on your phone. The models (~26 MB) are downloaded once, and after that the app opens offline.</sub>

<br>


<img src="city.gif" width="760" alt="TrafficAI detecting cars, plates, traffic lights, pedestrians and a scooter in city traffic">

<sub><i>Real app output on a phone: plate reading, a lit green light, pedestrians, a scooter merged with its rider, MOVING / STOPPED labels.</i></sub>

</div>

<br>

<table align="center">
<tr>
<td align="center" width="180"><h2>30</h2><sub>FPS preview</sub></td>
<td align="center" width="180"><h2>~60 ms</h2><sub>per detection</sub></td>
<td align="center" width="180"><h2>2.3×</h2><sub>more distant objects</sub></td>
<td align="center" width="180"><h2>1080p</h2><sub>HUD video + audio</sub></td>
<td align="center" width="180"><h2>0</h2><sub>bytes sent to a server</sub></td>
</tr>
</table>

<details>
<summary><b>📑 Table of contents</b></summary>

- [Why TrafficAI?](#-why-trafficai)
- [Demo](#-demo)
- [HUD at a glance](#-hud-at-a-glance)
- [What it detects](#-what-it-detects)
- [Longer detection range](#-longer-detection-range)
- [Architecture](#-architecture)
- [TrafficAI vs. typical dashcam AI](#-trafficai-vs-typical-dashcam-ai)
- [Performance](#-performance)
- [Install](#-install) · [Usage](#️-usage) · [Files](#-files) · [Build](#️-build-from-source)
- [FAQ](#-faq) · [Privacy](#-privacy) · [Limitations](#-limitations) · [Disclaimer](#️-disclaimer) · [Roadmap](#️-roadmap) · [License](#-license)

</details>

---

## ✨ Why TrafficAI?

Most "dashcam AI" projects need a laptop GPU or send video to the cloud. **TrafficAI runs entirely on a mid-range phone: as an Android app, or on iPhone straight from Safari.** It detects, tracks and labels everything on the road at camera frame rate, and it records a clean 1080p video with the HUD already in it.

<table>
<tr>
<td width="50%" valign="top">

🧠 **On-device AI.** YOLOv8n in INT8 on ONNX Runtime. No server, no account, no upload.

⚡ **Fast.** 30 FPS preview and about 60 ms per detection on a mid-range phone.

🎯 **Sticky tracking.** An alpha-beta tracker with latency compensation keeps every box *on* its object instead of chasing it.

🔭 **Longer range.** The model takes the frame in its real aspect ratio, so distant cars stay visible.

</td>
<td width="50%" valign="top">

🚗 **Ego-motion aware.** Tap **GPS** to show your speed on the HUD (and in the video). With GPS on, each car's own speed is worked out from yours, so MOVING / STOPPED is right while you drive too. Without GPS your speed is estimated from how fast parked cars close in. A label is shown only when the measurement is clear (never a guess) and changes only after the new state holds for 1 s, so it does not flicker (see [Limitations](#-limitations)).

🏍️ **Rider-aware.** A rider and the motorcycle share one box, and the rider is never flagged as a pedestrian.

🎥 **Pro recording.** 1080p / 720p / 480p × 30 / 60 FPS (whatever the camera supports), with audio. The HUD is drawn on the GPU into the video. The video is recorded at the FPS you pick (30 or 60), on Android and iPhone. On screen the boxes always move at the display rate (60 Hz or more).

🌐 **17 languages.** English, Turkish, Spanish, Chinese, Hindi, Arabic, French, German, Italian, Portuguese, Russian, Polish, Dutch, Ukrainian, Romanian, Greek and Swedish. The app starts in the language of the country you are in; tap the language button to pick another from a short list.

</td>
</tr>
</table>

## 🎬 Demo

<table>
<tr>
<td align="center"><img src="motorcycle.gif" width="400" alt="Motorcycles tracked with their riders"><br><b>Motorcycles + riders</b><br><sub>Rider merged into one box.</sub></td>
<td align="center"><img src="pedestrian.gif" width="260" alt="Pedestrian warning"><br><b>Pedestrian warning</b><br><sub>Turns red when in your path.</sub></td>
</tr>
<tr>
<td align="center"><img src="animal.gif" width="300" alt="Animal on the road warning"><br><b>Animal on the road</b><br><sub>Dogs, cats, horses, sheep, cows.</sub></td>
<td align="center"><img src="stop_sign.jpg" width="300" alt="Verified STOP sign"><br><b>Verified STOP sign</b><br><sub>Color-checked before it is shown.</sub></td>
</tr>
<tr>
<td align="center"><img src="real_drive_1.jpg" width="400" alt="Real drive, city traffic"><br><b>Real drive</b><br><sub>Phone on the dashboard, live HUD.</sub></td>
<td align="center"><img src="real_drive_2.jpg" width="400" alt="Real drive, multi-lane road"><br><b>Real drive</b><br><sub>Several vehicles tracked at once.</sub></td>
</tr>
</table>

<div align="center">
<img src="gallery.jpg" width="100%" alt="Gallery of detections: pedestrians, plates, traffic lights, motorcycles, animals">
<br><sub><i>Gallery: pedestrians, plates, traffic lights, motorcycles and animals, all drawn by the app itself.</i></sub>
</div>

## 🧭 HUD at a glance

<div align="center">
<img src="hud_legend.svg" width="100%" alt="HUD legend: vehicle, pedestrian, motorcycle, traffic light, STOP sign, animal">
</div>

## 🔍 What it detects

| Object | On-screen marker | Smart logic |
|---|---|---|
| 🚗 Car / bus / truck | White corner brackets + `#id` (cyan) `plate` (white) `~distance`, with a MOVING (cyan) / STOPPED (amber) tag under it | Plate shown only after ≥2 consistent reads; the tag appears about 0.5 s after the car is first seen, only when the call is clear |
| 🏍️ Motorcycle / bicycle | Thin corners + short red bar | Rider merged into the vehicle box, never counted as a pedestrian |
| 🚶 Pedestrian | Thin corners + small ▼ above the head | Turns red with **CAUTION // PEDESTRIAN** when in your lane |
| 🚦 Traffic light | Rounded frame + lit color dot | Drawn only when a lit red / yellow / green lamp is found |
| 🛑 STOP sign | Red octagon | Needs a red + white color check held for 3 frames |
| 🐕 Animal | White ellipse | **CAUTION // ANIMAL** when on the road ahead |
| ⚠️ Closing vehicle | Red box | **CAUTION // CLOSING VEHICLE** when the car straight ahead approaches fast (about 1.7 s to contact) |

## 🔭 Longer detection range

A phone frame is 9:16, but most mobile detectors squeeze it into a padded square, and almost half of the input becomes grey padding. TrafficAI exports YOLOv8n with a **dynamic input** and feeds the frame in its own aspect ratio (256×448). The compute cost stays almost the same, while the scene gets about 1.4× more pixels in each direction.

<div align="center">
<img src="range_chart.svg" width="90%" alt="Chart: 256x448 input finds 2.3x more small objects than 320x320">
</div>

## 🧠 Architecture

```mermaid
flowchart LR
    A[CameraX Preview 1080p] -->|frame grab 720p| B[YOLOv8n INT8<br/>256×448 dynamic]
    B --> C[Rules<br/>riders · lights · STOP · animals]
    C --> D[Alpha-beta tracker<br/>latency lead · ego-motion]
    D --> E[HUD renderer]
    E --> F[Screen]
    E --> G[OverlayEffect GPU]
    A --> G
    G --> H[VideoCapture 1080p + audio]
    D --> I[Plate detector + OCR<br/>per-vehicle voting]
    I --> D
```

| Idea | How |
|---|---|
| **Two camera streams only** | Preview + VideoCapture. Detection frames are grabbed from the preview, so limited cameras never drop the video to 720p. |
| **Latency compensation** | The filter state is separate from the drawn box. The drawn box is predicted ~70 ms ahead, and velocity is known from the second hit. |
| **Ego-motion** | Background change outside object boxes shows whether you are driving. Each car's motion is a line fit over 1.5 s: closing speed from its box height (distance) and sideways speed from its position, each with an error bar. Parked cars all show the same motion (yours, reversed); while driving without GPS that shared motion is your speed. A car is MOVING when its motion differs from a parked car's by more than the threshold and the error bar. |
| **Plate voting** | A dedicated plate detector runs on the sharpest crop of each car, then OCR and format validation. A plate is shown only after consistent reads. |
| **Battery and heat aware** | Detection slows down on an empty road and when the phone reports it is getting hot; full rate when objects appear. |

## 🥊 TrafficAI vs. typical dashcam AI

| | Typical demo | **TrafficAI** |
|---|:---:|:---:|
| Runs on the phone, no cloud | ❌ | ✅ |
| Boxes stay on fast objects (latency compensated) | ❌ | ✅ |
| Knows when *you* are driving (ego-motion) | ❌ | ✅ |
| Motorcycle rider ≠ pedestrian | ❌ | ✅ |
| STOP sign verified before display | ❌ | ✅ |
| HUD burned into 1080p video with audio | ❌ | ✅ |
| Quality and FPS picked from real camera capabilities | ❌ | ✅ |
| Test harness that replays videos through the real pipeline | ❌ | ✅ |

## 📊 Performance

<sub>Measured with the Android app on a Samsung SM-A176B (mid-range), on recorded Istanbul traffic clips.</sub>

| Metric | Value |
|---|---|
| Preview | 30 FPS |
| Detection latency | ~60 ms (2 threads, INT8) |
| Detection rate | ~10–15 Hz (fewer runs on an empty road to save battery) |
| Recording | 1080×1920, ~18 Mbps, AAC audio |
| RAM | ~150–180 MB, stable over time |
| APK size | ~45 MB (arm64-v8a + armeabi-v7a) |

## 📥 Install

### 📱 iPhone (web app)

1. Open the **[web app][web]** in **Safari**.
2. Allow the **Camera**. The first launch downloads the models (~26 MB).
3. Tap **Share → Add to Home Screen**. TrafficAI then opens full screen from its own icon and also works offline.
4. **SAVE** opens the share sheet. Pick **Save Video** to put the recording in Photos.

Requirements: iOS 16.4+ (Safari). It also opens in any modern browser on Android or a computer.
The web app is a JavaScript port of the Android app (ONNX Runtime Web), and its source is in [`docs/`](docs).

### 🤖 Android (APK)

1. Download the APK from **[Releases](../../releases/latest)**.
2. Open it on your phone and allow *Install unknown apps* if asked.
3. Grant **Camera**, **Location** (both required: the app does not open without them) and **Microphone** (for audio in videos).

Requirements: Android 8.0+ (API 26), ARM64 or ARMv7 phone.

## ▶️ Usage

| Control | Action |
|---|---|
| **REC** | Start recording |
| **STOP** | Stop recording |
| **SAVE** | Android: copies the video to `Movies/TrafficAI`. iPhone: opens the share sheet, pick **Save Video** for Photos. While recording, it stops the recording and saves it. |
| **− / +** | Zoom |
| Top-right chip | Pick video quality and FPS; **About & licenses** at the bottom of the menu |
| **GPS** | Your speed in km/h at the top left, and accurate MOVING / STOPPED (green when on) |
| **Language** (EN, TR, …) | Opens a small list of 17 languages. Not while recording |
| **PLATES** | Saved plates with their time, newest first, and where they are kept |
| **▾** | Hide the controls |

Mount the phone on the windshield in portrait or landscape.

### 🌍 Country settings

Location permission is required: without it the app does not open. Every launch the app finds the country you are in **on the phone** (built-in Natural Earth borders, no internet, no map service), deletes the old one and keeps only the new country code. Until the location arrives it uses the SIM / phone-language country.

**Country button** (left of GPS, shows the code in use). To read plates from another country, for example a French car in Turkey, tap it and pick the country. The list has only the countries whose plates the app can read: Turkey and the 42 European countries. The choice lasts until the app is closed. On the next launch the country follows the location again. A hand-picked country shows in cyan.

| Setting | Turkey | Elsewhere |
|---|---|---|
| Plate reading | Turkish format check | Exact national format in 42 European countries (below); generic check elsewhere: 4–10 letters and digits with both. Always needs 2 consistent reads |
| Speed unit | km/h | mph in the US, UK, Liberia and US/UK territories; km/h elsewhere |

The app language follows the country (Turkish in Turkey, German in Germany, English where none of the 17 languages is spoken) until you pick one with the language button.

**European plates.** With the country known, the plate text must match that country's format, and the country strip letters (D, F, NL, …) are dropped. Letter/digit mix-ups (O/0, I/1, B/8, S/5, Z/2, G/6) are corrected only where the format says a letter or a digit must be, at most 1 fix for 6–7 characters and 2 for 8+, never for short reads, so a sign or sticker is not turned into a plate.

Germany, Austria, Switzerland, Liechtenstein, France, Italy, San Marino, Spain, Portugal, Netherlands, Belgium, Luxembourg, UK, Ireland, Denmark, Norway, Sweden, Finland, Iceland, Poland, Czechia, Slovakia, Hungary, Slovenia, Croatia, Romania, Bulgaria, Greece, Cyprus, Malta, Estonia, Latvia, Lithuania, Serbia, Bosnia, Montenegro, North Macedonia, Albania, Kosovo, Moldova, Ukraine, Belarus.

Tested on real car photos from Wikimedia Commons: all 73 current plates from 21 countries read correctly, 0 wrong; of 52 other reads (signs, stickers, old and special plates) 10 were accepted as plates instead of 38 with the generic check.

### 🛰️ With and without GPS

GPS speed is on by default (tap **GPS** to turn it off). Without a GPS fix everything still works. Your real speed makes some things more accurate:

| | GPS off | GPS on |
|---|---|---|
| Your speed | — | km/h at the top left, also in the video |
| MOVING / STOPPED while you drive | Your speed is estimated from parked cars closing in; good in traffic, can be off with no parked car in view | Each car's own speed is worked out from yours: parked cars STOPPED, traffic MOVING |
| Other cars' speed | — | `MOVING ~40 KM/H` under the label, rounded to 5 km/h (an estimate: distance comes from the box size) |
| Are *you* moving? (lane bending, labels) | Guessed from the background | From the GPS: go above 7 km/h, stop below 3.6 km/h |
| Bus / truck distance | 2.5 m wide from behind (was 1.8 m, read 30% too close) | same |
| **Following distance** | — | Above 30 km/h: `FOLLOWING TOO CLOSE // 1.2 S` when the time gap to the car ahead in your lane stays under 2 s (the 2-second rule) for 2 s; off again above 2.5 s |
| **Tunnel** (GPS lost) | — | The last speed is kept while the image shows you still moving and falls to 0 when it shows you stopped; shown dimmed as `~50 KM/H // NO GPS // ESTIMATED`, for up to 2 min |

**How the speed is read.** The speed is the GPS chip's own Doppler measurement, which is more accurate than measuring distance between fixes. Raw GPS is used, not the smoothed "fused" location, and as many fixes as the chip gives (1–10 per second). A fix is about 0.5–1 s old when it arrives, so its age is made up for with the measured acceleration. A speed the chip itself is not sure of (indoors, weak signal) reads 0 instead of a false 3–20 km/h. Indoors, where the GPS gets no fix, the phone's own network location (on the phone, no internet used by the app) shows 0 while the camera is still, instead of searching forever; at rest 0 stays on screen even when the phone sends no new fixes. In a tunnel the speed is estimated as above; after 2 min without GPS the app falls back to the GPS-off behaviour.

## 📁 Files

All source files sit in the repository root for easy browsing:

| File | Role |
|---|---|
| `MainActivity.kt` | Camera, detection loop, rules, warnings, recording |
| `VehicleTracker.kt` | Alpha-beta tracker, latency lead, MOVING / STOPPED |
| `MotionRules.kt` | MOVING / STOPPED, other cars' speed, tunnel speed, following distance |
| `Country.kt` · `countries.json` | Offline country lookup and per-country settings |
| `YoloDetector.kt` | ONNX Runtime detector with aspect-aware input |
| `HudRenderer.kt` | HUD drawing shared by screen and video |
| `PlateOcr.kt` · `plate_ocr.onnx` | Plate OCR (same ONNX model as the iPhone app) |
| `PlateRules.kt` | Plate format validation (Turkey + 42 European countries) and per-vehicle voting |
| `CameraShake.kt` | Hand-shake compensation: boxes follow the camera between detections |
| `PlateLogger.kt` | Plate log (CSV + photo), deleted automatically within 24 h |
| `ControlsView.kt` | REC / STOP / SAVE, zoom, quality, GPS, country, language, plates |
| `LocaleHelper.kt` | The 17 app languages |
| `yolov8n_int8.onnx` · `plate_int8.onnx` | INT8 models |
| `strings_*.xml` | UI texts (`strings_en.xml` is the default; one file per language) |
| **`TrafficAI-source.zip`** | The same project in the standard Android Gradle layout, ready to build |
| **`docs/`** | The iPhone / web version (PWA), served by GitHub Pages |
| `LICENSE` · `NOTICE` · `THIRD_PARTY_LICENSES.txt` | AGPL-3.0 text, notices and third-party license texts |

## 🛠️ Build from source

```bash
unzip TrafficAI-source.zip && cd TrafficAI
echo "sdk.dir=/path/to/Android/sdk" > local.properties
./gradlew assembleRelease
```

- JDK 17 and Android SDK 34 are required.
- Without a `keystore.properties` file, the release build is signed with the debug key.
- Never commit your keystore or its passwords.

<details>
<summary><b>🧪 On-device test harness</b></summary>

```bash
adb push clip.mp4 /data/local/tmp/ && adb shell chmod 644 /data/local/tmp/clip.mp4
adb shell am start -n com.trafficai.lpr/.MainActivity \
  --ez selftest true --es selftestvid /data/local/tmp/clip.mp4 --ez dump true
adb logcat -s TrafficAI
```

It replays a video through the real detection, tracking and warning pipeline, with realistic latency (Android 9+). It then prints a `TRACKTEST` summary (IDs, warnings, lights, ego-motion). `dump` writes HUD frames for GIFs.

</details>

## ❓ FAQ

<details><summary><b>Does it work on iPhone?</b></summary>

Yes, as a web app with no App Store and no install file. Open the [web app][web] in Safari, then use **Share → Add to Home Screen**. It runs the same detection, tracking and warning logic with the same YOLOv8 models, in the browser on the phone. Plate text is read by the same small on-device ONNX OCR model as in the Android app. On iPhone it uses a single CPU thread, so detection may be a bit slower than in the Android app.
</details>

<details><summary><b>Does it need an internet connection?</b></summary>

No. Detection, tracking and plate reading all run on the phone, and the APK has no internet permission at all. The iPhone web app needs the internet only once, to download the app and its models (~26 MB); after that it also opens offline.
</details>

<details><summary><b>Does it keep the plates it reads?</b></summary>

Briefly, on the phone only. Every confirmed plate (read the same way at least twice) is saved with its time, for example to note a car that drives off after an accident. Tap **PLATES** (top right) to see them, newest first, with a photo of the vehicle and the place in the recording.

- **Android:** `Documents/TrafficAI/plakalar.csv` (time, plate, position in the recording) and photos in `Pictures/TrafficAI/Plakalar/`.
- **iPhone:** in the browser storage of the web app; **Download CSV** in the list exports them.

Nothing leaves the phone, and every record is deleted automatically within 24 hours (on Android also when the app is closed).
</details>

<details><summary><b>Which plates can it read?</b></summary>

Plate detection works on any plate. The text is checked against the exact format of the country you are in: Turkey and 42 European countries (see [Country settings](#-country-settings)). Elsewhere a generic check is used. Diplomatic, military, temporary and most special plates are not read.
</details>

<details><summary><b>Will it drain my battery?</b></summary>

Detection slows down automatically when the road is empty, and the ONNX threads do not spin while idle. Plug the phone in for long drives, like any dashcam.
</details>

<details><summary><b>Why is the label MOVING when the car is parked?</b></summary>

Without GPS, TrafficAI needs at least two cars that move alike (parked cars) to learn your speed; with fewer, the label stays empty rather than guessing. Walking with the phone in your hand, turning it and cars coming into view fake motion for a moment, so there MOVING shows only after it has held for 1 s; with GPS on, walking works best. Tap **GPS**: with your real speed the label is worked out per car. If it is still wrong with GPS on, please open an issue with a short clip.
</details>

## 🔒 Privacy

All detection, tracking and plate reading happen **on the phone**. Camera frames and videos are never uploaded. Videos stay in the app until you press SAVE. Location is used for your speed and to find your country on the phone: it is never sent anywhere, the position is never stored, only the country code (replaced every launch). GPS stops when the app goes to the background.

## 🚧 Limitations

- **Single camera, no calibration.** Distance and the closing-vehicle warning come from how fast a box grows in the image (warning above 0.6/s, about 1.7 s to contact). Phone angle, mount height and zoom change the result; there is no radar or lidar.
- **False alarms.** On our test clips the closing-vehicle warning fired on 0 frames in normal traffic and on 21 frames in a shaky, handheld walking video. This is a small set of clips, not a benchmark.
- **No precision/recall yet.** Detection, STOP sign, traffic light and plate OCR accuracy have not been measured on a labeled dataset. Night, rain and glare are untested.
- **Plates.** Exact format checks for Turkey and 42 European countries; elsewhere a generic check that lets more misreads through. Diplomatic, military, temporary and most special or vanity plates are not read; the OCR has no Cyrillic or Greek-only letters, and umlauts read as plain letters (RÜG → RUG). A plate can be misread now and then, so the same car may appear twice in the plate log.
- **Other cars' speed** (GPS on) uses the estimated distance, so treat it as a rough figure (±25%), not a speed measurement.
- **Following distance and tunnel speed** are estimates: the distance to the car ahead comes from its box size (±25%), and in a tunnel the speed is held from the last fix, so slowing down inside a tunnel shows late.
- **Country** comes from simplified borders (~1 km): right at a border it can pick the neighbour.
- **MOVING / STOPPED** is most reliable with **GPS** while you drive; without it, your speed is estimated from parked cars closing in, so with no parked car in view a label can be off. A label changes only after 0.7 s of clear disagreement, so a real change shows about 0.7 s late. While you drive, cars farther than about 40 m and cars whose measurement is too close to call get no tag rather than a wrong one. With GPS, the label uses the estimated distance, so a wrong distance guess can still be off. Indoors and in tunnels there is no usable GPS speed.

## ⚠️ Disclaimer

TrafficAI is a research and driver-awareness project, **not a certified safety system**. Keep your eyes on the road and do not operate the phone while driving. Recording people and reading license plates may be regulated where you live.

## 🗺️ Roadmap

- [x] Vehicles, plates, pedestrians, motorcycles, lights, STOP signs, animals
- [x] Latency-compensated tracking and ego-motion
- [x] Aspect-aware model input for longer range
- [x] GPS speed overlay and GPS-based MOVING / STOPPED
- [x] Following-distance warning, tunnel speed, per-country settings
- [ ] Speed-limit sign reading
- [ ] Lane-departure warning
- [x] European plate formats (42 countries)
- [ ] More plate formats (US, Middle East)

## 🤝 Contributing

Issues and pull requests are welcome. Please test changes with the on-device harness and keep new UI strings in English and Turkish at least (other languages fall back to English).

## 📄 License

**GNU AGPL-3.0.** The bundled YOLOv8 weights by [Ultralytics](https://github.com/ultralytics/ultralytics) are AGPL-3.0. ONNX Runtime and ONNX Runtime Web are MIT. The plate OCR model ([fast-plate-ocr](https://github.com/ankandrew/fast-plate-ocr) `cct_s_v2_global`) is MIT. AndroidX, CameraX and WorkManager are Apache-2.0.

Full texts: [`LICENSE`](LICENSE) (AGPL-3.0), [`NOTICE`](NOTICE) and [`THIRD_PARTY_LICENSES.txt`](THIRD_PARTY_LICENSES.txt). Both apps also show them in-app: quality button (top right) → **About & licenses**.

---

<div align="center">

### ⭐ If TrafficAI is useful to you, please give it a star

It helps other drivers and developers find the project.

<sub>Built with Kotlin · CameraX · ONNX Runtime · YOLOv8 · ONNX Runtime Web (iPhone)</sub>

</div>

[web]: https://jeaxwdd.github.io/TrafficAI/
