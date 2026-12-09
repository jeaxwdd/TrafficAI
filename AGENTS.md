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
  ~5 Hz on an empty road / ~15 Hz normally. Recording: VideoCapture + OverlayEffect (HUD on the GPU) + microphone, 1080p->720p->480p automatically
- `ml/YoloDetector.kt` — YOLOv8 ONNX detector (vehicles + plates), output decoding independent of layout
- `ml/PlateOcr.kt` — ML Kit OCR + TR plate pattern validation
- `track/VehicleTracker.kt` — alpha-beta tracking; filter state (state) is separate from the screen box (box), the box approaches the prediction smoothly
- `ui/HudRenderer.kt` — shared HUD drawing for preview and video
- `ui/ControlsView.kt` — REC/STOP/SAVE + hide arrow, animated
- `util/Framing.kt` — portrait 9:16 frame capacity and label text size
- `util/GallerySaver.kt` — `Movies/TrafficAI` via MediaStore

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

## Device testing

`adb shell am start -n com.trafficai.lpr/.MainActivity --ez selftest true [--es selftestimg <jpg>] [--es selftestvid <mp4>]`
(video under `/data/local/tmp`, chmod 644). Recording test: `--ez rectest true` (log `record done` with resolution/audio/bitrate).
`--ez dump true` writes HUD frames under `/sdcard/Download/gif/`; in tests detection is delayed by 2 frames (realistic).
Log tag `TrafficAI` (`perf`, `PLATE`, `SELFTEST`, `TRACKTEST`).

## Rules

- Small button at the top right: menu of supported quality x FPS (SharedPreferences "camera": quality, fps).
- Pedestrian: thin white corners + small arrow above the head. Animal (COCO 15-19 -> 16): white ellipse + warning when in our path. Vehicle label 2nd line: MOVING/STOPPED; when our own vehicle moves (background difference, `updateEgoMotion`, EGO_ON/OFF) it is relative: a vehicle whose box grows fast is STOPPED, the others MOVING. A plate is shown only after at least 2 consistent reads (bestPlate).
- STOP sign (COCO 11) is drawn only after it passes the color check (red >=35% + white text, 3 frames).
- The language cannot be changed while recording (recreate would cut the recording).
- Tracking: adaptive gain (0.3 for noise-sized differences, posGain 0.9 for large ones), 3% dead band on velocity, velocity right from the second detection, the screen box is predicted LEAD_MS (preview latency) ahead. Tests use video time (testClock).
- Collision warning: a close vehicle box in the lane straight ahead (x 0.40-0.60) that grows fast (Track.growth > 0.6/s, ~0.3 s EMA, from the raw detection height). Quiet for 1.5 s after a zoom.
- Vehicle label is one line inside the box (#id plate distance), without a background. Boxes never show the class name.
- A motorcycle/bicycle rider is not a pedestrian; their box joins the vehicle. A rider counts only when horizontally over the vehicle with feet at body level (a pedestrian standing beside it does not count); even if the motorcycle is missed, a person 80%+ inside the tracked motorcycle+rider box is tracked as a motorcycle (3). A traffic light is drawn only when a lit lamp is found.
- Vehicle boxes are white; red only for emphasis/warnings. Non-vehicle objects have no text and are thinner.
- When adding a new ONNX model, its input size and output layout must be compatible with `YoloDetector`.
- Recording flow: record to a cache file -> copy to MediaStore with SAVE.
