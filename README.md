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

🌍 **English** · [Türkçe](#-türkçe) · [中文](#-中文) · [हिन्दी](#-हिन्दी) · [Español](#-español) · [Français](#-français) · [العربية](#-العربية) · [Português](#-português) · [Русский](#-русский) · [Deutsch](#-deutsch) · [日本語](#-日本語)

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
- [Other languages](#-other-languages)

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

🚗 **Ego-motion aware.** Tap **GPS** to show your speed on the HUD (and in the video). With GPS on, each car's own speed is worked out from yours, so MOVING / STOPPED is right while you drive too (see [Limitations](#-limitations)).

🏍️ **Rider-aware.** A rider and the motorcycle share one box, and the rider is never flagged as a pedestrian.

🎥 **Pro recording.** 1080p / 720p / 480p × 30 / 60 FPS (whatever the camera supports), with audio. The HUD is drawn on the GPU into the video.

🌐 **Bilingual UI.** English and Turkish, one tap to switch.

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
| 🚗 Car / bus / truck | White corner brackets + `#id plate ~distance` | Plate shown only after ≥2 consistent reads; MOVING / STOPPED label |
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
| **Ego-motion** | Background change outside object boxes shows whether you are driving. While driving, a car that keeps its size is moving with you. |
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
| **TR / EN** | Switch the language |
| **▾** | Hide the controls |

Mount the phone on the windshield in portrait or landscape.

### 🌍 Country settings

Location permission is required: without it the app does not open. Every launch the app finds the country you are in **on the phone** (built-in Natural Earth borders, no internet, no map service), deletes the old one and keeps only the new country code. Until the location arrives it uses the SIM / phone-language country.

**Country button** (left of GPS, shows the code in use). To read plates from another country, for example a French car in Turkey, tap it and pick the country. The list has only the countries whose plates the app can read: Turkey and the 42 European countries. The choice lasts until the app is closed. On the next launch the country follows the location again. A hand-picked country shows in cyan.

| Setting | Turkey | Elsewhere |
|---|---|---|
| Plate reading | Turkish format check | Exact national format in 42 European countries (below); generic check elsewhere: 4–10 letters and digits with both. Always needs 2 consistent reads |
| Speed unit | km/h | mph in the US, UK, Liberia and US/UK territories; km/h elsewhere |
| Language (if you never pressed TR/EN) | Turkish | English |

**European plates.** With the country known, the plate text must match that country's format, and the country strip letters (D, F, NL, …) are dropped. Letter/digit mix-ups (O/0, I/1, B/8, S/5, Z/2, G/6) are corrected only where the format says a letter or a digit must be, at most 1 fix for 6–7 characters and 2 for 8+, never for short reads, so a sign or sticker is not turned into a plate.

Germany, Austria, Switzerland, Liechtenstein, France, Italy, San Marino, Spain, Portugal, Netherlands, Belgium, Luxembourg, UK, Ireland, Denmark, Norway, Sweden, Finland, Iceland, Poland, Czechia, Slovakia, Hungary, Slovenia, Croatia, Romania, Bulgaria, Greece, Cyprus, Malta, Estonia, Latvia, Lithuania, Serbia, Bosnia, Montenegro, North Macedonia, Albania, Kosovo, Moldova, Ukraine, Belarus.

Tested on real car photos from Wikimedia Commons: all 73 current plates from 21 countries read correctly, 0 wrong; of 52 other reads (signs, stickers, old and special plates) 10 were accepted as plates instead of 38 with the generic check.

### 🛰️ With and without GPS

GPS speed is on by default (tap **GPS** to turn it off). Without a GPS fix everything still works. Your real speed makes some things more accurate:

| | GPS off | GPS on |
|---|---|---|
| Your speed | — | km/h at the top left, also in the video |
| MOVING / STOPPED while you drive | Guessed from the background; a car moving with you can read as STOPPED | Each car's own speed is worked out from yours: parked cars STOPPED, traffic MOVING |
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
| `ControlsView.kt` | REC / STOP / SAVE, zoom, quality, GPS, language |
| `yolov8n_int8.onnx` · `plate_int8.onnx` | INT8 models |
| `strings_en.xml` · `strings_tr.xml` | UI texts |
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

On Android, briefly. Every confirmed plate (read the same way at least twice) is written to `Documents/TrafficAI/plakalar.csv` (time, plate, position in the recording) with a photo of the vehicle in `Pictures/TrafficAI/Plakalar/`, for example to note a car that drives off after an accident. Nothing leaves the phone, and every record is deleted automatically within 24 hours, also when the app is closed.
</details>

<details><summary><b>Which plates can it read?</b></summary>

Plate detection works on any plate. The text is checked against the exact format of the country you are in: Turkey and 42 European countries (see [Country settings](#-country-settings)). Elsewhere a generic check is used. Diplomatic, military, temporary and most special plates are not read.
</details>

<details><summary><b>Will it drain my battery?</b></summary>

Detection slows down automatically when the road is empty, and the ONNX threads do not spin while idle. Plug the phone in for long drives, like any dashcam.
</details>

<details><summary><b>Why is the label MOVING when the car is parked?</b></summary>

Without GPS, TrafficAI guesses your own motion from the background, and busy traffic can fool it. Tap **GPS**: with your real speed the label is worked out per car. If it is still wrong with GPS on, please open an issue with a short clip.
</details>

## 🔒 Privacy

All detection, tracking and plate reading happen **on the phone**. Camera frames and videos are never uploaded. Videos stay in the app until you press SAVE. Location is used for your speed and to find your country on the phone: it is never sent anywhere, the position is never stored, only the country code (replaced every launch). GPS stops when the app goes to the background.

## 🚧 Limitations

- **Single camera, no calibration.** Distance and the closing-vehicle warning come from how fast a box grows in the image (warning above 0.6/s, about 1.7 s to contact). Phone angle, mount height and zoom change the result; there is no radar or lidar.
- **False alarms.** On our test clips the closing-vehicle warning fired on 0 frames in normal traffic and on 21 frames in a shaky, handheld walking video. This is a small set of clips, not a benchmark.
- **No precision/recall yet.** Detection, STOP sign, traffic light and plate OCR accuracy have not been measured on a labeled dataset. Night, rain and glare are untested.
- **Plates.** Exact format checks for Turkey and 42 European countries; elsewhere a generic check that lets more misreads through. Diplomatic, military, temporary and most special or vanity plates are not read; the OCR has no Cyrillic or Greek-only letters, and umlauts read as plain letters (RÜG → RUG). A plate can be misread now and then, so the same car may appear twice in the plate log. The plate log is on Android only.
- **Other cars' speed** (GPS on) uses the estimated distance, so treat it as a rough figure (±25%), not a speed measurement.
- **Following distance and tunnel speed** are estimates: the distance to the car ahead comes from its box size (±25%), and in a tunnel the speed is held from the last fix, so slowing down inside a tunnel shows late.
- **Country** comes from simplified borders (~1 km): right at a border it can pick the neighbour.
- **MOVING / STOPPED** needs **GPS** to be reliable while you drive; without it, a car moving with you can read as STOPPED. With GPS, the label uses the estimated distance, so a car very far away (or a wrong distance guess) can still be off. Indoors and in tunnels there is no usable GPS speed.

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

Issues and pull requests are welcome. Please test changes with the on-device harness and keep new UI strings in both English and Turkish.

## 📄 License

**GNU AGPL-3.0.** The bundled YOLOv8 weights by [Ultralytics](https://github.com/ultralytics/ultralytics) are AGPL-3.0. ONNX Runtime and ONNX Runtime Web are MIT. The plate OCR model ([fast-plate-ocr](https://github.com/ankandrew/fast-plate-ocr) `cct_s_v2_global`) is MIT. AndroidX, CameraX and WorkManager are Apache-2.0.

Full texts: [`LICENSE`](LICENSE) (AGPL-3.0), [`NOTICE`](NOTICE) and [`THIRD_PARTY_LICENSES.txt`](THIRD_PARTY_LICENSES.txt). Both apps also show them in-app: quality button (top right) → **About & licenses**.

---

## 🌍 Other languages

<details>
<summary><b>🇹🇷 Türkçe</b></summary>

### 🇹🇷 Türkçe

**📱 iPhone:** App Store gerekmez. [Web uygulamasını][web] **Safari**'de aç, kameraya izin ver, sonra **Paylaş → Ana Ekrana Ekle**. Her şey yine telefonda çalışır; modeller (~26 MB) bir kez iner, sonra çevrimdışı açılır. **🤖 Android:** APK'yı [Releases](../../releases/latest) sayfasından indir.

**TrafficAI**, tamamen telefon üzerinde çalışan gerçek zamanlı bir trafik görüş uygulamasıdır: Android'de uygulama olarak, iPhone'da Safari'den.

- **Algılar:** araçlar, plakalar, yayalar, motosikletler, trafik ışıkları, DUR levhaları ve hayvanlar.
- **Kayıt:** HUD'u videonun içine işlenmiş, sesli 1080p video.
- **Hız:** YOLOv8n INT8 (ONNX Runtime) ile 30 FPS önizleme ve tespit başına ~60 ms (Android).
- **Takip:** Gecikme telafisi sayesinde kutular nesnenin tam üstünde durur.
- **Akıllı:** GPS olmadan da her şey çalışır. **GPS** tuşuyla hızın ekranda (ve videoda) görünür; GPS açıkken her aracın kendi hızı senin hızından hesaplanır: HAREKETLI / DURUYOR sürerken de doğru olur ve hareketli araçların tahmini hızı (`~40 KM/SA`, 5 km/sa'e yuvarlı) etiketin altında yazar. Konum yalnızca hız için kullanılır, saklanmaz ve gönderilmez.
- **Uyarılar:** şeridindeki yaya, yoldaki hayvan ve hızla yaklaşan araç.
- **Ülke ayarları:** Konum izni zorunludur, verilmezse uygulama açılmaz. Her girişte bulunduğun ülke telefonun içinde bulunur (internet yok), eskisi silinir, yalnızca ülke kodu saklanır. GPS'in solundaki ülke tuşundan başka bir ülke (örneğin Türkiye'de Fransız plakası için Fransa) elle seçilebilir; listede sadece plakası okunabilen ülkeler var, seçim uygulama kapanana kadar geçerli. Türkiye'de TR plaka kuralı ve km/sa; 42 Avrupa ülkesinde (Almanya, Fransa, İtalya, İspanya, Hollanda, İngiltere, Polonya, Yunanistan, Bulgaristan…) o ülkenin plaka formatı, diğer ülkelerde genel plaka kuralı, ABD/İngiltere'de mph, dil seçmediysen İngilizce.
- **Takip mesafesi ve tünel:** 30 km/sa üstünde öndeki araçla aran 2 saniyenin altına inerse uyarı verir. Tünelde GPS kesilince son hız, görüntü hâlâ hareket ediyorsa korunur (`~50 KM/SA // GPS YOK // TAHMINI`).
- **Kurulum:** APK'yı [Releases](../../releases/latest) sayfasından indir. Android 8.0+ gerekir, kamera ve konum izni zorunlu, mikrofon izni ses için.
- **Gizlilik:** Tüm analiz cihazda yapılır, hiçbir görüntü yüklenmez. Konum hiçbir yere gönderilmez; yalnızca ülke kodu saklanır.
- **Uyarı:** Sertifikalı bir güvenlik sistemi değildir; sürerken telefonu kullanma.
- **Lisans:** GNU AGPL-3.0.

</details>

<details>
<summary><b>🇨🇳 中文</b></summary>

### 🇨🇳 中文

**📱 iPhone：** 无需 App Store。在 **Safari** 中打开[网页应用][web]，允许使用相机，然后点 **分享 → 添加到主屏幕**。所有处理仍在手机本地完成；模型（约 26 MB）只下载一次，之后可离线打开。**🤖 Android：** 从 [Releases](../../releases/latest) 下载 APK。

**TrafficAI** 是一款完全在手机本地运行的实时交通视觉应用：Android 上是 App，iPhone 上直接在 Safari 中运行。

- **检测：** 车辆、车牌、行人、摩托车、交通信号灯、STOP 标志和动物。
- **录制：** 带声音的 1080p 视频，HUD 直接绘制到视频中。
- **性能：** YOLOv8n INT8 (ONNX Runtime)，预览 30 FPS，每次检测约 60 ms。
- **跟踪：** 带延迟补偿，检测框紧贴目标。
- **智能：** 点按 **GPS** 显示车速；开启 GPS 后，行驶中的 MOVING / STOPPED 也准确，并显示其他车辆的估计速度。位置仅用于车速，不保存、不上传。 需要位置权限（否则无法打开）：每次启动在手机上离线识别所在国家，只保存国家代码；按国家调整车牌规则、速度单位和语言。车距过近（低于 2 秒）会提醒；隧道中 GPS 中断时估算车速。
- **警告：** 本车道行人、路上的动物以及快速接近的车辆。
- **安装：** 从 [Releases](../../releases/latest) 下载 APK。需要 Android 8.0+，并授予相机和麦克风权限。
- **隐私：** 所有分析都在手机本地完成，不上传任何画面。
- **声明：** 本项目不是经过认证的安全系统，驾驶时请勿操作手机。
- **许可证：** GNU AGPL-3.0。

</details>

<details>
<summary><b>🇮🇳 हिन्दी</b></summary>

### 🇮🇳 हिन्दी

**📱 iPhone:** App Store की ज़रूरत नहीं। [वेब ऐप][web] को **Safari** में खोलें, कैमरा की अनुमति दें, फिर **Share → Add to Home Screen** दबाएँ। सब कुछ फ़ोन पर ही चलता है; मॉडल (~26 MB) एक बार डाउनलोड होते हैं, फिर ऐप ऑफ़लाइन भी खुलता है। **🤖 Android:** APK [Releases](../../releases/latest) से डाउनलोड करें।

**TrafficAI** एक रियल-टाइम ट्रैफ़िक विज़न ऐप है जो पूरी तरह फ़ोन पर चलता है: Android पर ऐप के रूप में, iPhone पर सीधे Safari में।

- **पहचान:** वाहन, नंबर प्लेट, पैदल यात्री, मोटरसाइकिल, ट्रैफ़िक लाइट, STOP साइन और जानवर।
- **रिकॉर्डिंग:** आवाज़ के साथ 1080p वीडियो, जिसमें HUD सीधे वीडियो में बनता है।
- **प्रदर्शन:** YOLOv8n INT8 (ONNX Runtime) के साथ 30 FPS प्रीव्यू और हर पहचान लगभग 60 ms।
- **ट्रैकिंग:** लेटेंसी की भरपाई के कारण बॉक्स वस्तु पर टिका रहता है।
- **स्मार्ट:** **GPS** दबाएँ तो आपकी गति दिखती है; GPS चालू होने पर गाड़ी चलाते समय भी MOVING / STOPPED सही रहता है और दूसरी गाड़ियों की अनुमानित गति दिखती है। लोकेशन सिर्फ़ गति के लिए है, न सहेजी जाती है न भेजी जाती है। लोकेशन अनुमति ज़रूरी है (इसके बिना ऐप नहीं खुलता): हर बार फ़ोन पर ही देश पहचाना जाता है, सिर्फ़ देश कोड सहेजा जाता है; प्लेट नियम, गति इकाई और भाषा देश के अनुसार। आगे वाली गाड़ी से 2 सेकंड से कम दूरी पर चेतावनी; सुरंग में GPS न होने पर गति का अनुमान।
- **चेतावनियाँ:** आपकी लेन में पैदल यात्री, सड़क पर जानवर और तेज़ी से पास आता वाहन।
- **इंस्टॉल:** APK [Releases](../../releases/latest) से डाउनलोड करें। Android 8.0+ चाहिए, साथ में कैमरा और माइक्रोफ़ोन की अनुमति।
- **गोपनीयता:** सारा विश्लेषण फ़ोन पर होता है, कोई तस्वीर अपलोड नहीं होती।
- **अस्वीकरण:** यह प्रमाणित सुरक्षा प्रणाली नहीं है। गाड़ी चलाते समय फ़ोन न चलाएँ।
- **लाइसेंस:** GNU AGPL-3.0।

</details>

<details>
<summary><b>🇪🇸 Español</b></summary>

### 🇪🇸 Español

**📱 iPhone:** sin App Store. Abre la [app web][web] en **Safari**, permite la cámara y toca **Compartir → Añadir a pantalla de inicio**. Todo sigue funcionando en el teléfono; los modelos (~26 MB) se descargan una vez y después abre sin conexión. **🤖 Android:** descarga el APK desde [Releases](../../releases/latest).

**TrafficAI** es una app de visión de tráfico en tiempo real que funciona completamente en el teléfono: como app en Android y desde Safari en iPhone.

- **Detecta:** vehículos, matrículas, peatones, motos, semáforos, señales de STOP y animales.
- **Graba:** vídeo 1080p con audio y el HUD integrado.
- **Rendimiento:** YOLOv8n INT8 (ONNX Runtime). Vista previa a 30 FPS y ~60 ms por detección.
- **Seguimiento:** compensa la latencia, así las cajas quedan pegadas al objeto.
- **Inteligente:** pulsa **GPS** para ver tu velocidad; con GPS, MOVING / STOPPED es correcto también mientras conduces y se muestra la velocidad estimada de los demás coches. La ubicación solo se usa para la velocidad: no se guarda ni se envía. El permiso de ubicación es obligatorio: en cada inicio detecta el país en el teléfono (sin internet), guarda solo el código del país y ajusta matrículas, unidad de velocidad e idioma. Avisa si vas a menos de 2 s del coche de delante y estima la velocidad en túneles.
- **Avisos:** peatón en tu carril, animal en la vía y vehículo que se acerca rápido.
- **Instalación:** descarga el APK desde [Releases](../../releases/latest). Requiere Android 8.0+ y permisos de cámara y micrófono.
- **Privacidad:** todo el análisis ocurre en el dispositivo y no se sube ninguna imagen.
- **Aviso:** no es un sistema de seguridad certificado; no uses el teléfono mientras conduces.
- **Licencia:** GNU AGPL-3.0.

</details>

<details>
<summary><b>🇫🇷 Français</b></summary>

### 🇫🇷 Français

**📱 iPhone :** sans App Store. Ouvrez l'[application web][web] dans **Safari**, autorisez la caméra, puis touchez **Partager → Sur l'écran d'accueil**. Tout fonctionne toujours sur le téléphone ; les modèles (~26 Mo) sont téléchargés une fois, ensuite l'app s'ouvre hors ligne. **🤖 Android :** téléchargez l'APK depuis [Releases](../../releases/latest).

**TrafficAI** est une application de vision routière en temps réel qui fonctionne entièrement sur le téléphone : en app sur Android, et depuis Safari sur iPhone.

- **Détecte :** véhicules, plaques, piétons, motos, feux tricolores, panneaux STOP et animaux.
- **Enregistre :** vidéo 1080p avec le son et le HUD intégré.
- **Performances :** YOLOv8n INT8 (ONNX Runtime). Aperçu à 30 FPS et ~60 ms par détection.
- **Suivi :** la latence est compensée, les cadres restent collés aux objets.
- **Intelligent :** touchez **GPS** pour afficher votre vitesse ; avec le GPS, MOVING / STOPPED reste juste en roulant et la vitesse estimée des autres voitures s'affiche. La position sert uniquement à la vitesse : ni stockée ni envoyée. L'autorisation de localisation est obligatoire : à chaque lancement, le pays est détecté sur le téléphone (sans internet), seul le code pays est conservé ; plaques, unité de vitesse et langue suivent le pays. Alerte si vous suivez à moins de 2 s et vitesse estimée dans les tunnels.
- **Alertes :** piéton sur votre voie, animal sur la route et véhicule qui se rapproche vite.
- **Installation :** téléchargez l'APK depuis [Releases](../../releases/latest). Android 8.0+ requis, avec les autorisations caméra et micro.
- **Confidentialité :** toute l'analyse se fait sur l'appareil et aucune image n'est envoyée.
- **Avertissement :** ce n'est pas un système de sécurité certifié ; ne manipulez pas le téléphone en conduisant.
- **Licence :** GNU AGPL-3.0.

</details>

<details>
<summary><b>🇸🇦 العربية</b></summary>

<div dir="rtl">

### 🇸🇦 العربية

**📱 iPhone:** بدون App Store. افتح [تطبيق الويب][web] في **Safari**، واسمح بالكاميرا، ثم اضغط **مشاركة ← إضافة إلى الشاشة الرئيسية**. كل شيء يعمل على الهاتف؛ تُنزَّل النماذج (~26 ميغابايت) مرة واحدة، وبعدها يفتح التطبيق دون اتصال. **🤖 Android:** نزّل ملف APK من [Releases](../../releases/latest).

**TrafficAI** تطبيق رؤية مرورية فورية يعمل بالكامل على الهاتف: كتطبيق على Android، ومن Safari مباشرة على iPhone.

- **يكتشف:** المركبات، اللوحات، المشاة، الدراجات النارية، إشارات المرور، لافتات STOP والحيوانات.
- **التسجيل:** فيديو بدقة 1080p مع الصوت، وواجهة HUD مرسومة داخل الفيديو.
- **الأداء:** نموذج YOLOv8n بدقة INT8 عبر ONNX Runtime، مع معاينة 30 إطارًا في الثانية ونحو 60 مللي ثانية لكل اكتشاف.
- **التتبع:** يعوّض التأخير، لذا يبقى المربع ملتصقًا بالجسم.
- **ذكي:** اضغط **GPS** لعرض سرعتك؛ مع GPS تبقى تسمية MOVING / STOPPED صحيحة أثناء القيادة وتظهر السرعة التقديرية للسيارات الأخرى. يُستخدم الموقع للسرعة فقط، ولا يُحفظ ولا يُرسل. إذن الموقع إلزامي: عند كل تشغيل يُحدَّد البلد على الهاتف دون إنترنت ويُحفظ رمز البلد فقط؛ تتبع قواعد اللوحات ووحدة السرعة واللغة البلد. تنبيه عند مسافة أقل من ثانيتين عن السيارة الأمامية وتقدير السرعة في الأنفاق.
- **التحذيرات:** مشاة في مسارك، حيوان على الطريق، ومركبة تقترب بسرعة.
- **التثبيت:** نزّل ملف APK من [Releases](../../releases/latest). يتطلب Android 8.0 أو أحدث، مع إذن الكاميرا والميكروفون.
- **الخصوصية:** كل التحليل يتم على الجهاز ولا تُرفع أي صورة.
- **تنبيه:** ليس نظام أمان معتمدًا، ولا تستخدم الهاتف أثناء القيادة.
- **الترخيص:** GNU AGPL-3.0.

</div>

</details>

<details>
<summary><b>🇧🇷 Português</b></summary>

### 🇧🇷 Português

**📱 iPhone:** sem App Store. Abra o [app web][web] no **Safari**, permita a câmera e toque em **Compartilhar → Adicionar à Tela de Início**. Tudo continua rodando no celular; os modelos (~26 MB) são baixados uma vez e depois o app abre offline. **🤖 Android:** baixe o APK em [Releases](../../releases/latest).

**TrafficAI** é um app de visão de trânsito em tempo real que roda inteiramente no celular: como app no Android e direto do Safari no iPhone.

- **Detecta:** veículos, placas, pedestres, motos, semáforos, placas de PARE (STOP) e animais.
- **Grava:** vídeo 1080p com áudio e o HUD já embutido.
- **Desempenho:** YOLOv8n INT8 (ONNX Runtime). Prévia a 30 FPS e ~60 ms por detecção.
- **Rastreamento:** compensa a latência, então as caixas ficam grudadas no objeto.
- **Inteligente:** toque em **GPS** para ver sua velocidade; com GPS, MOVING / STOPPED fica correto também enquanto você dirige e a velocidade estimada dos outros carros aparece. A localização é usada só para a velocidade: não é salva nem enviada. A permissão de localização é obrigatória: a cada abertura o país é detectado no telefone (sem internet) e só o código do país é guardado; placas, unidade de velocidade e idioma seguem o país. Alerta de distância abaixo de 2 s e velocidade estimada em túneis.
- **Alertas:** pedestre na sua faixa, animal na pista e veículo se aproximando rápido.
- **Instalação:** baixe o APK em [Releases](../../releases/latest). Requer Android 8.0+ e permissões de câmera e microfone.
- **Privacidade:** toda a análise acontece no aparelho e nenhuma imagem é enviada.
- **Aviso:** não é um sistema de segurança certificado; não mexa no celular enquanto dirige.
- **Licença:** GNU AGPL-3.0.

</details>

<details>
<summary><b>🇷🇺 Русский</b></summary>

### 🇷🇺 Русский

**📱 iPhone:** без App Store. Откройте [веб-приложение][web] в **Safari**, разрешите доступ к камере и нажмите **Поделиться → На экран «Домой»**. Всё по-прежнему работает на телефоне; модели (~26 МБ) скачиваются один раз, дальше приложение открывается офлайн. **🤖 Android:** скачайте APK в [Releases](../../releases/latest).

**TrafficAI** — приложение для распознавания дорожной обстановки в реальном времени, которое работает полностью на смартфоне: как приложение на Android и прямо из Safari на iPhone.

- **Распознаёт:** автомобили, номера, пешеходов, мотоциклы, светофоры, знаки STOP и животных.
- **Запись:** видео 1080p со звуком, HUD встроен прямо в видео.
- **Производительность:** YOLOv8n INT8 (ONNX Runtime). Превью 30 FPS и ~60 мс на одно распознавание.
- **Трекинг:** компенсирует задержку, поэтому рамки не отстают от объектов.
- **Умная логика:** нажмите **GPS**, чтобы видеть свою скорость; с GPS метка MOVING / STOPPED верна и во время движения, а также показывается примерная скорость других машин. Геопозиция нужна только для скорости: не сохраняется и не отправляется. Доступ к геопозиции обязателен: при каждом запуске страна определяется на телефоне (без интернета), сохраняется только её код; номера, единицы скорости и язык настраиваются по стране. Предупреждение о дистанции меньше 2 с и оценка скорости в туннелях.
- **Предупреждения:** пешеход на вашей полосе, животное на дороге и быстро приближающийся автомобиль.
- **Установка:** скачайте APK в [Releases](../../releases/latest). Нужны Android 8.0+ и разрешения на камеру и микрофон.
- **Конфиденциальность:** весь анализ выполняется на устройстве, изображения никуда не загружаются.
- **Внимание:** это не сертифицированная система безопасности; не пользуйтесь телефоном за рулём.
- **Лицензия:** GNU AGPL-3.0.

</details>

<details>
<summary><b>🇩🇪 Deutsch</b></summary>

### 🇩🇪 Deutsch

**📱 iPhone:** kein App Store nötig. Öffne die [Web-App][web] in **Safari**, erlaube die Kamera und tippe auf **Teilen → Zum Home-Bildschirm**. Alles läuft weiterhin auf dem Handy; die Modelle (~26 MB) werden einmal geladen, danach startet die App auch offline. **🤖 Android:** APK unter [Releases](../../releases/latest) herunterladen.

**TrafficAI** ist eine Echtzeit-Verkehrserkennung, die vollständig auf dem Smartphone läuft: als App auf Android und direkt aus Safari auf dem iPhone.

- **Erkennt:** Fahrzeuge, Kennzeichen, Fußgänger, Motorräder, Ampeln, STOP-Schilder und Tiere.
- **Aufnahme:** 1080p-Video mit Ton, das HUD ist direkt im Video.
- **Leistung:** YOLOv8n INT8 (ONNX Runtime). 30 FPS Vorschau und ~60 ms pro Erkennung.
- **Tracking:** gleicht die Latenz aus, damit die Boxen am Objekt bleiben.
- **Intelligent:** Tippe auf **GPS**, um deine Geschwindigkeit zu sehen; mit GPS stimmt MOVING / STOPPED auch während der Fahrt, und die geschätzte Geschwindigkeit anderer Autos wird angezeigt. Der Standort dient nur der Geschwindigkeit: nicht gespeichert, nicht gesendet. Standortzugriff ist Pflicht: Bei jedem Start wird das Land auf dem Handy erkannt (ohne Internet), nur der Ländercode wird gespeichert; Kennzeichen, Tempo-Einheit und Sprache folgen dem Land. Warnung bei weniger als 2 s Abstand und geschätzte Geschwindigkeit im Tunnel.
- **Warnungen:** Fußgänger in deiner Spur, Tier auf der Straße und schnell näherkommendes Fahrzeug.
- **Installation:** APK unter [Releases](../../releases/latest) herunterladen. Benötigt Android 8.0+ sowie Kamera- und Mikrofonberechtigung.
- **Datenschutz:** Die gesamte Analyse läuft auf dem Gerät, es werden keine Bilder hochgeladen.
- **Hinweis:** kein zertifiziertes Sicherheitssystem; das Handy während der Fahrt nicht bedienen.
- **Lizenz:** GNU AGPL-3.0.

</details>

<details>
<summary><b>🇯🇵 日本語</b></summary>

### 🇯🇵 日本語

**📱 iPhone：** App Store は不要です。**Safari** で[ウェブアプリ][web]を開き、カメラを許可して **共有 → ホーム画面に追加** をタップします。処理はすべて端末内で行われます。モデル（約 26 MB）は初回のみダウンロードされ、その後はオフラインでも起動します。**🤖 Android：** [Releases](../../releases/latest) から APK をダウンロード。

**TrafficAI** は、スマートフォン上だけで動作するリアルタイム交通認識アプリです。Android ではアプリとして、iPhone では Safari から直接動作します。

- **検出：** 車両、ナンバープレート、歩行者、バイク、信号機、STOP 標識、動物。
- **録画：** 音声付きの 1080p 動画。HUD は動画に直接描き込まれます。
- **性能：** YOLOv8n INT8 (ONNX Runtime)。プレビュー 30 FPS、1 回の検出は約 60 ms。
- **追跡：** 遅延を補正するため、枠が対象に吸い付くように追従します。
- **スマート：** **GPS** をタップすると自車の速度を表示。GPS オン時は走行中も MOVING / STOPPED が正確で、他車の推定速度も表示します。位置情報は速度にのみ使い、保存も送信もしません。 位置情報の許可は必須です。起動のたびに端末上で国を判定し（通信なし）、国コードだけを保存。ナンバー規則・速度単位・言語が国に合わせて変わります。車間 2 秒未満で警告し、トンネル内では速度を推定します。
- **警告：** 自車線の歩行者、路上の動物、急接近する車両。
- **インストール：** [Releases](../../releases/latest) から APK をダウンロード。Android 8.0 以上と、カメラ・マイクの権限が必要です。
- **プライバシー：** 解析はすべて端末内で行われ、画像はアップロードされません。
- **注意：** 認証済みの安全システムではありません。運転中はスマートフォンを操作しないでください。
- **ライセンス：** GNU AGPL-3.0。

</details>

---

<div align="center">

### ⭐ If TrafficAI is useful to you, please give it a star

It helps other drivers and developers find the project.

<sub>Built with Kotlin · CameraX · ONNX Runtime · YOLOv8 · ONNX Runtime Web (iPhone)</sub>

</div>

[web]: https://jeaxwdd.github.io/TrafficAI/
