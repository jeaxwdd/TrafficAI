# TrafficAI

Android (Kotlin) arac tanima uygulamasi: kamera onizlemesi uzerinde arac kutusu
ve plaka bilgisi (arac rengi tespiti kaldirildi); yaya/bisiklet/motosiklet/trafik isigi isaretleri, yolumuzdaki
yayaya uyari; HUD'lu video
kaydi ve galeriye kaydetme. Marka/model tanima kaldirildi.

## Derleme

```bash
unset JAVA_HOME && ./gradlew assembleRelease
```

`JAVA_HOME` mutlaka unset edilmeli (yol bosluk iceriyor, Gradle betigi reddediyor).
`local.properties` icinde `sdk.dir` tanimli olmali.

Release R8 ile kucultulur (`app/proguard-rules.pro`: ONNX Runtime JNI siniflari korunur).

Cikti: `app/build/outputs/apk/release/app-release.apk` (telefondaki surum
`trafficai-release.jks` ile imzali; debug APK uzerine kurulamaz).

## Yapi

- `app/src/main/java/com/trafficai/lpr/MainActivity.kt` — CameraX: yalnizca Preview + VideoCapture (ImageAnalysis YOK:
  LIMITED cihazda 3. akis videoyu 720p'ye dusuruyordu). Tespit karesi onizleme TextureView'undan (grabPreview, 720p),
  bos yolda ~5 Hz / normal ~15 Hz. Kayit: VideoCapture + OverlayEffect (HUD GPU'da) + mikrofon, 1080p->720p->480p otomatik
- `ml/YoloDetector.kt` — YOLOv8 ONNX dedektoru (arac + plaka), yerlesimden bagimsiz cikis cozumu
- `ml/PlateOcr.kt` — ML Kit OCR + TR plaka kalibi dogrulama
- `track/VehicleTracker.kt` — alfa-beta takip; filtre durumu (state) ile ekran kutusu (box) ayri, kutu tahmine yumusak yaklasir
- `ui/HudRenderer.kt` — onizleme ve video icin ortak HUD cizimi
- `ui/ControlsView.kt` — REC/STOP/SAVE + gizleme oku, animasyonlu
- `util/Framing.kt` — dikey 9:16 cerceve kapasitesi ve etiket punto hesabi
- `util/GallerySaver.kt` — MediaStore ile `Movies/TrafficAI`

## Asset'ler

`app/src/main/assets/` icinde `yolov8n_int8.onnx` (dinamik giris; `rect=true` ile karenin oraninda 256x448,
`tools/quantize_rect.py`), `plate_int8.onnx` (640 kare, `tools/quantize_int8.py`) bulunmalidir (INT8; FP32 asillari `_removed/`). `noCompress` bu uzantilari kapsar.

## Cihaz testi

`adb shell am start -n com.trafficai.lpr/.MainActivity --ez selftest true [--es selftestimg <jpg>] [--es selftestvid <mp4>]`
(video `/data/local/tmp` altinda, chmod 644). Kayit testi: `--ez rectest true` (log `record done` cozunurluk/ses/bit hizi).
`--ez dump true` HUD'lu kareleri `/sdcard/Download/gif/` altina yazar; testte tespit 2 kare gecikmeli (gercekci).
Log etiketi `TrafficAI` (`perf`, `PLATE`, `SELFTEST`, `TRACKTEST`).

## Kurallar

- Sag ustteki kucuk dugme: desteklenen kalite x FPS menusu (SharedPreferences "camera": quality, fps).
- Yaya: ince beyaz koseler + basin ustunde kucuk ok. Hayvan (COCO 15-19 -> 16): beyaz elips + yolumuzdaysa uyari. Arac etiketi 2. satir: HAREKETLI/DURUYOR; kendi aracimiz hareketliyse (arka plan farki, `updateEgoMotion`, EGO_ON/OFF) goreli: kutusu hizla buyuyen arac DURUYOR, digerleri HAREKETLI. Plaka en az 2 tutarli okumayla yazilir (bestPlate).
- DUR levhasi (COCO 11) yalnizca renk dogrulamasindan (kirmizi >=%35 + beyaz yazi, 3 kare) gecince cizilir.
- Kayit sirasinda dil degistirilemez (recreate kaydi keserdi).
- Takip: uyarlanir kazanc (gurultu boyutundaki farkta 0.3, buyuk farkta posGain 0.9), hizda %3 olu bant, hiz ikinci tespitten aninda, ekran kutusu LEAD_MS (onizleme gecikmesi) ileri tahmin edilir. Testte video zamani kullanilir (testClock).
- Carpisma uyarisi: tam onumuzdeki seritte (x 0.40-0.60) yakin arac kutusu hizla buyurse (Track.growth > 0.6/s, ~0.3 sn EMA, ham tespit boyundan). Zoom sonrasi 1.5 sn susar.
- Arac etiketi kutunun icinde tek satir (#id plaka mesafe), zeminsiz. Kutularda sinif adi yazilmaz.
- Motosiklet/bisiklet surucusu yaya sayilmaz, kutusu araca katilir; surucu yalnizca yatayda aracin ustunde ve ayaklari govde hizasindaysa sayilir (yanda duran yaya sayilmaz); motosiklet kacirilsa da takipteki motosiklet+surucu kutusunun %80+ icindeki kisi motosiklet (3) olarak izlenir. Trafik isigi yalnizca yanan lamba bulununca cizilir.
- Arac kutulari beyaz; kirmizi yalnizca vurgu/uyari icin. Arac disi nesneler yazisiz, daha ince.
- Yeni ONNX modeli eklerken giris boyutu ve cikis yerlesimi `YoloDetector` ile uyumlu olmali.
- Kayit akisi: cache dosyasina kaydet -> SAVE ile MediaStore'a kopyala.
