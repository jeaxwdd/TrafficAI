# TrafficAI

Android (Kotlin) vehicle recognition app: vehicle boxes and plate info on the camera preview
(vehicle color detection removed); pedestrian/bicycle/motorcycle/traffic light markers, a warning for
pedestrians in our path; video recording with the HUD and saving to the gallery. Make/model recognition removed.
An iPhone version runs as a web app (PWA) from `web/`.

## Build

```bash
unset JAVA_HOME && ./gradlew assembleRelease
```

`JAVA_HOME` must be unset (the path contains spaces and the Gradle script rejects it).
`local.properties` must define `sdk.dir`.

Release builds are shrunk with R8 (`app/proguard-rules.pro`: ONNX Runtime JNI classes are kept).

Output: `app/build/outputs/apk/release/app-release.apk` (the version on the phone is signed with
`trafficai-release.jks`; a debug APK cannot be installed over it).

## Structure

- `app/src/main/java/com/trafficai/lpr/MainActivity.kt` — CameraX: Preview + VideoCapture only (NO ImageAnalysis:
  on LIMITED devices a 3rd stream dropped the video to 720p). The detection frame comes from the preview TextureView (grabPreview, 720p),
  ~10 Hz on an empty road / ~15 Hz normally; when the phone reports thermal MODERATE ~6 Hz, SEVERE ~4 Hz (also while recording). Recording: VideoCapture + OverlayEffect (HUD on the GPU) + microphone, 1080p->720p->480p automatically
- `ml/YoloDetector.kt` — YOLOv8 ONNX detector (vehicles + plates), output decoding independent of layout
- `ml/PlateOcr.kt` — plate OCR: `plate_ocr.onnx` (same model as web; ML Kit removed: it read 0 plates on the same video)
- `ml/PlateRules.kt` — plate validation (`parse`: TR format, `FORMATS` for 42 European countries with strip letters `BAND` dropped and letter/digit fixes only where the format demands, at most 1 for 6-7 chars / 2 for 8+, `parseGeneric` elsewhere) + voting (`bestPlate`), pure Kotlin; web port `web/plate.js` (keep both in sync)
- `track/CameraShake.kt` — camera (hand shake) shift at preview rate from a 72x128 frame; trackers `shift()` boxes with it
- `track/VehicleTracker.kt` — alpha-beta tracking; filter state (state) is separate from the screen box (box), the box approaches the prediction smoothly.
  Camera shift: `shift()` moves boxes at once; `update(dets, frameTime, cam)` gets `cam()` from grab time, so shake during detection is not velocity
- `ui/HudRenderer.kt` — shared HUD drawing for preview and video
- `ui/ControlsView.kt` — REC/STOP/SAVE + hide arrow, animated
- `util/Framing.kt` — portrait 9:16 frame capacity and label text size
- `util/GallerySaver.kt` — `Movies/TrafficAI` via MediaStore
- `util/PlateLogger.kt` — every confirmed plate (2+ consistent reads) is written automatically: `Documents/TrafficAI/plakalar.csv`
  (time;plate;video offset if recording;photo) + vehicle photo `Pictures/TrafficAI/Plakalar/TrafficAI_plaka_*.jpg`; same plate not again within 60 s.
  Deleted within 24 h: `prune` keeps 23 h, runs at startup and hourly via WorkManager (also when the app is closed).
  Logs `PLATELOG`, `PLATEPRUNE`; tests: `--ez platelog true` (with selftestvid), `--ez prunetest true` (prunes as if 24 h passed)

## Assets

`app/src/main/assets/` must contain `yolov8n_int8.onnx` (dynamic input; with `rect=true` it takes 256x448 in the frame's aspect ratio,
`tools/quantize_rect.py`) and `plate_int8.onnx` (640 square, `tools/quantize_int8.py`) (INT8; the FP32 originals are in `_removed/`). `noCompress` covers these extensions.

## Web / iPhone version (`web/`)

JS port of the Android code (PWA, Safari "Add to Home Screen"). Independent of the Android project; no build step,
the `web/` folder is served as-is from a static HTTPS host (GitHub Pages / Netlify). Everything runs on the device.

- `app.js` (MainActivity), `tracker.js` (VehicleTracker), `hud.js` (HudRenderer), `plate.js` (PlateOcr validation + bestPlate), `i18n.js` (strings.xml)
- `detector-worker.js` — ONNX Runtime Web (WASM) worker: vehicle detection in one worker, plate detector + OCR in a second worker
- Plate OCR: ML Kit is not available on the web; `models/plate_ocr.onnx` (fast-plate-ocr `cct_s_v2_global`, MIT, 128x64 RGB uint8). Tesseract was tried and could not read real plates.
- `sw.js` — offline cache + COOP/COEP headers (for multithreaded WASM; the page reloads once on first launch). Bump the `SHELL` version when code changes.
- Safari/iOS (`SAFARI` in app.js + sw.js): no isolation, single thread (multithreaded WASM with SharedArrayBuffer can crash the tab on iOS). The camera works only over HTTPS; a warning is shown when opened via http://IP.
- Recording: video frame + HUD on one canvas -> `captureStream` + MediaRecorder (mp4); SAVE opens the iOS share sheet ("Save Video"). An unsaved recording is kept in IndexedDB.
- If the Android models change, the `web/models/` copies must be updated too.
- Tests: `node web/test.mjs`; a video instead of the camera in the browser: `index.html?src=<video.mp4>` (logs `perf`, `PLATE`, `record done`).
- On GitHub the web app lives in `docs/` and is served by GitHub Pages (main branch, `/docs`).

## Tests

- Shared plate cases: `testdata/plate_cases.tsv` is read by both `web/test.mjs` (`node web/test.mjs`) and
  `app/src/test/.../PlateRulesTest.kt` (`./gradlew testReleaseUnitTest`). A plate rule change goes in both ports + this file.
- Git: the signing key (`*.jks`, `keystore.properties`) is git-ignored; a backup is in `Documents/TrafficAI-imza-yedek/`.

## Device testing

`adb shell am start -n com.trafficai.lpr/.MainActivity --ez selftest true [--es selftestimg <jpg>] [--es selftestvid <mp4>]`
(video under `/data/local/tmp`, chmod 644). Recording test: `--ez rectest true` (log `record done` with resolution/audio/bitrate).
`--ez dump true` writes HUD frames under `/sdcard/Download/gif/`; in tests detection is delayed by 2 frames (realistic).
Log tag `TrafficAI` (`perf`, `PLATE`, `SELFTEST`, `TRACKTEST`). TRACKTEST `rjit` = box wobble relative to the scene
(what the eye sees); A/B flags: `--ez noshake true` (no shake compensation).

## Rules

- Small button at the top right: menu of supported quality x FPS (SharedPreferences "camera": quality, fps).
- Pedestrian: thin white corners + small arrow above the head. Animal (COCO 15-19 -> 16): white ellipse + warning when in our path. Vehicle label 2nd line: MOVING/STOPPED; when our own vehicle moves (background difference, `updateEgoMotion`, EGO_ON/OFF) without GPS our speed is estimated from the image (`MotionRules.imageEgoSpeed`: the fastest closing track, growth x distance, is a parked car, 3..20 m/s) and the GPS rule `movingByGps` runs with it (shared cases in MotionRulesTest + test.mjs). With GPS on (button left of the quality chip, pref "gps" / localStorage `gps`) our speed replaces the background guess (go 2.0 / stop 1.0 m/s) and `MotionRules.movingByGps` (web `movingByGps` in tracker.js, shared cases in MotionRulesTest + test.mjs) gives each vehicle its own speed from growth x distance; HUD shows km/h top left; with GPS each track gets `speedMs` (`MotionRules.ownSpeed`, EMA 0.3), shown as `MOVING ~40 KM/H` rounded to 5 km/h. Without GPS everything takes the old path (speedMs NaN). Android: LocationManager GPS_PROVIDER (+ NETWORK_PROVIDER only while no GPS fix for 5 s; no INTERNET permission), stopped in onStop. A fix with no usable speed counts as 0 when the image is still (else ignored), and 0 km/h holds up to 10 min without new fixes (phones send few at rest): no endless GPS SEARCHING indoors. Web ignores watchPosition timeouts (code 3). Speed: Doppler, 0 unless > 2x speedAccuracy (indoors the chip said 2.8 ± 1.9 m/s at rest; web: position accuracy > 30 m and < 3 m/s = 0), brought to now with `speedNow` (acceleration x fix age, only from good fixes), interval 0 on GPS_PROVIDER. Log `GPSFIX` (speed/accuracy only, never the position). Tests: `--ef gpsspeed <m/s>` / web `?gps=<m/s>`; tunnel `--ei gpscut <s>` / `?gpscut=<s>`.
- Location permission is REQUIRED (Android: dialog `loc_gate_*`, exit or settings; web: `requireLocation()` status gate). Each launch the stored country is deleted and found again offline: `util/Country.kt` / `web/country.js` on `countries.json` (Natural Earth 1:50m, `tools/make_countries.py`, shared cases `testdata/country_cases.tsv`); SIM / browser-language country until a fix. Per country: plate rules (`PlateRules.country`, TR format, European `FORMATS` or `parseGeneric`; web `setPlateCountry`; Android test `--es testcountry DE`, web: emulated geolocation). Country button left of GPS (`ControlsView.setCountry`, web `#cc` + `#ccPanel` select): only TR + `FORMATS` countries; hand pick lasts for the process (companion `manualCountry`, web sessionStorage `cc_manual`), language still follows the location, mph (US/GB/...), language only while the user never pressed TR/EN (`lang_auto`). Only the code is stored/logged (`COUNTRY`), never the position.
- Tunnel: GPS lost -> `MotionRules.deadReckon` holds the last speed while the image ego (`imgEgo`, kept apart from the GPS override) moves, decays otherwise; HUD dimmed `~` + `hud_gps_lost`, 2 min max. Following distance: nearest in-lane track (`inLane`, 1.5 m sideways), `headwayClose` < 2 s (off 2.5 s) above 30 km/h for 2 s -> `hud_headway_warning`. A plate is shown only after at least 2 consistent reads (bestPlate).
- STOP sign (COCO 11) is drawn only after it passes the color check (red >=35% + white text, 3 frames).
- The language cannot be changed while recording (recreate would cut the recording).
- Tracking: adaptive gain (0.3 for noise-sized differences, posGain 0.9 for large ones), 3% dead band on velocity, velocity right from the second detection, the screen box is predicted LEAD_MS (preview latency) ahead. Tests use video time (testClock).
- Collision warning: a close vehicle box in our lane (x laneCenter ±0.10; while driving the lane bends with the turn, `yawFlow`) that grows fast (Track.growth > 0.6/s = least-squares slope of ln(width/height) over the last 0.7 s of raw detections; a single box jump cannot trigger it). Quiet for 1.5 s after a zoom.
- Vehicle label is one line inside the box (#id plate distance), without a background. Boxes never show the class name.
- A motorcycle/bicycle rider is not a pedestrian; their box joins the vehicle. A rider counts only when horizontally over the vehicle with feet at body level (a pedestrian standing beside it does not count); even if the motorcycle is missed, a person 80%+ inside the tracked motorcycle+rider box is tracked as a motorcycle (3). A traffic light is drawn only when a lit lamp is found.
- Vehicle boxes are white; red only for emphasis/warnings. Non-vehicle objects have no text and are thinner.
- When adding a new ONNX model, its input size and output layout must be compatible with `YoloDetector`.
- Recording flow: record to a cache file -> copy to MediaStore with SAVE.
