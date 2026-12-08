<div align="center">

# 🚦 TrafficAI

### Real-time, on-device traffic vision for Android

**Vehicles · License plates · Pedestrians · Motorcycles · Traffic lights · STOP signs · Animals**

Smart warnings and a HUD burned straight into your 1080p video, all running on the phone.

[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](#-install)
[![Kotlin](https://img.shields.io/badge/Kotlin-100%25-7F52FF?logo=kotlin&logoColor=white)](#-architecture)
[![ONNX Runtime](https://img.shields.io/badge/ONNX%20Runtime-INT8-005CED?logo=onnx&logoColor=white)](#-architecture)
[![CameraX](https://img.shields.io/badge/CameraX-1.4-4285F4?logo=google&logoColor=white)](#-architecture)
[![On-device AI](https://img.shields.io/badge/AI-on--device-111111)](#-privacy)
[![License: AGPL v3](https://img.shields.io/badge/License-AGPL%20v3-blue.svg)](#-license)

**[⬇️ Download the latest APK](../../releases/latest)**

🌍 English · [Türkçe](#-türkçe) · [中文](#-中文) · [हिन्दी](#-हिन्दी) · [Español](#-español) · [Français](#-français) · [العربية](#-العربية) · [Português](#-português) · [Русский](#-русский) · [Deutsch](#-deutsch) · [日本語](#-日本語)

</div>

---

## ✨ Why TrafficAI?

Most "dashcam AI" demos need a laptop GPU or send video to the cloud. **TrafficAI runs entirely on a mid-range Android phone.** It detects, tracks and labels everything on the road at camera frame rate, and it records a clean 1080p video with the HUD already in it.

| | |
|---|---|
| 🧠 **On-device AI** | YOLOv8n (INT8, ONNX Runtime). No server, no account, no upload. |
| ⚡ **Fast** | 30 FPS preview, ~60 ms per detection on a mid-range phone. |
| 🎯 **Sticky tracking** | Alpha-beta tracker with latency compensation, so boxes sit *on* the object instead of chasing it. |
| 🔭 **Longer range** | Aspect-aware model input (256×448 instead of a padded 320×320) finds about 2× more small, distant objects. |
| 🚗 **Ego-motion aware** | Knows whether *your* car is moving, so MOVING / STOPPED stays correct while you drive. |
| 🎥 **Pro recording** | 1080p / 720p / 480p × 30 / 60 FPS (whatever the camera supports), with audio. HUD drawn on the GPU into the video. |
| 🌐 **Bilingual UI** | English and Turkish, switchable in one tap. |

## 🔍 What it detects

| Object | On-screen marker | Smart logic |
|---|---|---|
| 🚗 Car / bus / truck | White corner brackets + `#id plate ~distance` | Plate shown only after ≥2 consistent reads; MOVING / STOPPED label |
| 🏍️ Motorcycle / bicycle | Thin corners + short red bar | Rider merged into the vehicle box, never counted as a pedestrian |
| 🚶 Pedestrian | Thin corners + small ▼ above the head | Turns red with **CAUTION // PEDESTRIAN** when in your lane |
| 🚦 Traffic light | Rounded frame + lit color dot | Drawn only when a lit red / yellow / green lamp is found |
| 🛑 STOP sign | Red octagon | Needs a red + white color check held for 3 frames |
| 🐕 Animal | White ellipse | **CAUTION // ANIMAL** when on the road ahead |
| ⚠️ Closing vehicle | Red box | **CAUTION // CLOSING VEHICLE** when the car ahead approaches fast (≈2 s to contact) |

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

- **Two camera streams only** (Preview + VideoCapture), so limited cameras never drop the video to 720p.
- **Tracker:** the filter state is separate from the drawn box. The drawn box is predicted ~70 ms ahead to cancel preview and inference latency.
- **Ego-motion:** change in the background (outside object boxes) tells whether you are driving.
- **Plates:** a dedicated plate detector on the sharpest crop of each car, OCR, format validation and voting.

## 📊 Performance (mid-range phone)

| Metric | Value |
|---|---|
| Preview | 30 FPS |
| Detection latency | ~60 ms (2 threads, INT8) |
| Detection rate | ~10–15 Hz (fewer runs on an empty road to save battery) |
| Recording | 1080×1920, ~18 Mbps, AAC audio |
| RAM | ~140 MB |
| APK size | ~57 MB (arm64-v8a + armeabi-v7a) |

## 📥 Install

1. Download the APK from **[Releases](../../releases/latest)**.
2. Open it on your phone and allow *Install unknown apps* if asked.
3. Grant **Camera** (required) and **Microphone** (for audio in videos).

Requirements: Android 8.0+ (API 26), ARM64 or ARMv7 phone.

## ▶️ Usage

- Mount the phone on the windshield, in portrait or landscape.
- **REC** starts recording, **STOP** ends it, and **SAVE** copies the video to `Movies/TrafficAI`. Pressing SAVE while recording stops the recording and saves it.
- Use **− / +** to zoom. The top-right chip picks quality and FPS, and **TR / EN** switches the language.
- The ▾ button hides the controls.

## 🛠️ Build from source

```bash
git clone https://github.com/<owner>/TrafficAI.git
cd TrafficAI
echo "sdk.dir=/path/to/Android/sdk" > local.properties
./gradlew assembleRelease
```

- JDK 17 and Android SDK 34 are required.
- Without a `keystore.properties` file, the release build is signed with the debug key.
- Never commit your keystore or its passwords.

## 🔒 Privacy

All detection, tracking and plate reading happen **on the phone**. Camera frames and videos are never uploaded. The `INTERNET` permission in the APK is added by Google's ML Kit library, not by TrafficAI code.

## ⚠️ Disclaimer

TrafficAI is a research and driver-awareness project, **not a certified safety system**. Keep your eyes on the road and do not operate the phone while driving. Recording people and reading license plates may be regulated where you live.

## 🗺️ Roadmap

- [ ] Speed-limit sign reading
- [ ] Lane-departure warning
- [ ] GPS speed overlay
- [ ] More plate formats (EU, US)

## 🤝 Contributing

Issues and pull requests are welcome. Keep new UI strings in both English and Turkish.

## 📄 License

**GNU AGPL-3.0.** The bundled YOLOv8 weights by [Ultralytics](https://github.com/ultralytics/ultralytics) are AGPL-3.0. ONNX Runtime is MIT. AndroidX and CameraX are Apache-2.0. ML Kit is covered by Google's terms.

---

## 🌍 Other languages

<details>
<summary><b>🇹🇷 Türkçe</b></summary>

### 🇹🇷 Türkçe

**TrafficAI**, tamamen Android telefon üzerinde çalışan gerçek zamanlı bir trafik görüş uygulamasıdır.

- **Algılar:** araçlar, plakalar, yayalar, motosikletler, trafik ışıkları, DUR levhaları ve hayvanlar.
- **Kayıt:** HUD'u videonun içine işlenmiş, sesli 1080p video.
- **Hız:** YOLOv8n INT8 (ONNX Runtime) ile 30 FPS önizleme ve tespit başına ~60 ms.
- **Takip:** Gecikme telafisi sayesinde kutular nesnenin tam üstünde durur.
- **Akıllı:** Aracının hareket edip etmediğini bilir; HAREKETLI / DURUYOR etiketi doğru kalır.
- **Uyarılar:** şeridindeki yaya, yoldaki hayvan ve hızla yaklaşan araç.
- **Kurulum:** APK'yı [Releases](../../releases/latest) sayfasından indir. Android 8.0+ gerekir, kamera ve mikrofon izni verilmelidir.
- **Gizlilik:** Tüm analiz cihazda yapılır, hiçbir görüntü yüklenmez.
- **Uyarı:** Sertifikalı bir güvenlik sistemi değildir; sürerken telefonu kullanma.
- **Lisans:** GNU AGPL-3.0.

</details>

<details>
<summary><b>🇨🇳 中文</b></summary>

### 🇨🇳 中文

**TrafficAI** 是一款完全在 Android 手机本地运行的实时交通视觉应用。

- **检测：** 车辆、车牌、行人、摩托车、交通信号灯、STOP 标志和动物。
- **录制：** 带声音的 1080p 视频，HUD 直接绘制到视频中。
- **性能：** YOLOv8n INT8 (ONNX Runtime)，预览 30 FPS，每次检测约 60 ms。
- **跟踪：** 带延迟补偿，检测框紧贴目标。
- **智能：** 能判断自车是否在行驶，MOVING / STOPPED 标签更准确。
- **警告：** 本车道行人、路上的动物以及快速接近的车辆。
- **安装：** 从 [Releases](../../releases/latest) 下载 APK。需要 Android 8.0+，并授予相机和麦克风权限。
- **隐私：** 所有分析都在手机本地完成，不上传任何画面。
- **声明：** 本项目不是经过认证的安全系统，驾驶时请勿操作手机。
- **许可证：** GNU AGPL-3.0。

</details>

<details>
<summary><b>🇮🇳 हिन्दी</b></summary>

### 🇮🇳 हिन्दी

**TrafficAI** एक रियल-टाइम ट्रैफ़िक विज़न ऐप है जो पूरी तरह Android फ़ोन पर चलता है।

- **पहचान:** वाहन, नंबर प्लेट, पैदल यात्री, मोटरसाइकिल, ट्रैफ़िक लाइट, STOP साइन और जानवर।
- **रिकॉर्डिंग:** आवाज़ के साथ 1080p वीडियो, जिसमें HUD सीधे वीडियो में बनता है।
- **प्रदर्शन:** YOLOv8n INT8 (ONNX Runtime) के साथ 30 FPS प्रीव्यू और हर पहचान लगभग 60 ms।
- **ट्रैकिंग:** लेटेंसी की भरपाई के कारण बॉक्स वस्तु पर टिका रहता है।
- **स्मार्ट:** ऐप जानता है कि आपकी गाड़ी चल रही है या नहीं, इसलिए MOVING / STOPPED लेबल सही रहता है।
- **चेतावनियाँ:** आपकी लेन में पैदल यात्री, सड़क पर जानवर और तेज़ी से पास आता वाहन।
- **इंस्टॉल:** APK [Releases](../../releases/latest) से डाउनलोड करें। Android 8.0+ चाहिए, साथ में कैमरा और माइक्रोफ़ोन की अनुमति।
- **गोपनीयता:** सारा विश्लेषण फ़ोन पर होता है, कोई तस्वीर अपलोड नहीं होती।
- **अस्वीकरण:** यह प्रमाणित सुरक्षा प्रणाली नहीं है। गाड़ी चलाते समय फ़ोन न चलाएँ।
- **लाइसेंस:** GNU AGPL-3.0।

</details>

<details>
<summary><b>🇪🇸 Español</b></summary>

### 🇪🇸 Español

**TrafficAI** es una app de visión de tráfico en tiempo real que funciona completamente en el teléfono Android.

- **Detecta:** vehículos, matrículas, peatones, motos, semáforos, señales de STOP y animales.
- **Graba:** vídeo 1080p con audio y el HUD integrado.
- **Rendimiento:** YOLOv8n INT8 (ONNX Runtime). Vista previa a 30 FPS y ~60 ms por detección.
- **Seguimiento:** compensa la latencia, así las cajas quedan pegadas al objeto.
- **Inteligente:** sabe si tu coche se mueve, así que la etiqueta MOVING / STOPPED es fiable.
- **Avisos:** peatón en tu carril, animal en la vía y vehículo que se acerca rápido.
- **Instalación:** descarga el APK desde [Releases](../../releases/latest). Requiere Android 8.0+ y permisos de cámara y micrófono.
- **Privacidad:** todo el análisis ocurre en el dispositivo y no se sube ninguna imagen.
- **Aviso:** no es un sistema de seguridad certificado; no uses el teléfono mientras conduces.
- **Licencia:** GNU AGPL-3.0.

</details>

<details>
<summary><b>🇫🇷 Français</b></summary>

### 🇫🇷 Français

**TrafficAI** est une application de vision routière en temps réel qui fonctionne entièrement sur le téléphone Android.

- **Détecte :** véhicules, plaques, piétons, motos, feux tricolores, panneaux STOP et animaux.
- **Enregistre :** vidéo 1080p avec le son et le HUD intégré.
- **Performances :** YOLOv8n INT8 (ONNX Runtime). Aperçu à 30 FPS et ~60 ms par détection.
- **Suivi :** la latence est compensée, les cadres restent collés aux objets.
- **Intelligent :** l'app sait si votre voiture roule, donc l'étiquette MOVING / STOPPED reste juste.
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

**TrafficAI** تطبيق رؤية مرورية فورية يعمل بالكامل على هاتف Android.

- **يكتشف:** المركبات، اللوحات، المشاة، الدراجات النارية، إشارات المرور، لافتات STOP والحيوانات.
- **التسجيل:** فيديو بدقة 1080p مع الصوت، وواجهة HUD مرسومة داخل الفيديو.
- **الأداء:** نموذج YOLOv8n بدقة INT8 عبر ONNX Runtime، مع معاينة 30 إطارًا في الثانية ونحو 60 مللي ثانية لكل اكتشاف.
- **التتبع:** يعوّض التأخير، لذا يبقى المربع ملتصقًا بالجسم.
- **ذكي:** يعرف ما إذا كانت سيارتك تتحرك، فتبقى تسمية MOVING / STOPPED صحيحة.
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

**TrafficAI** é um app de visão de trânsito em tempo real que roda inteiramente no celular Android.

- **Detecta:** veículos, placas, pedestres, motos, semáforos, placas de PARE (STOP) e animais.
- **Grava:** vídeo 1080p com áudio e o HUD já embutido.
- **Desempenho:** YOLOv8n INT8 (ONNX Runtime). Prévia a 30 FPS e ~60 ms por detecção.
- **Rastreamento:** compensa a latência, então as caixas ficam grudadas no objeto.
- **Inteligente:** sabe se o seu carro está em movimento, então o rótulo MOVING / STOPPED fica correto.
- **Alertas:** pedestre na sua faixa, animal na pista e veículo se aproximando rápido.
- **Instalação:** baixe o APK em [Releases](../../releases/latest). Requer Android 8.0+ e permissões de câmera e microfone.
- **Privacidade:** toda a análise acontece no aparelho e nenhuma imagem é enviada.
- **Aviso:** não é um sistema de segurança certificado; não mexa no celular enquanto dirige.
- **Licença:** GNU AGPL-3.0.

</details>

<details>
<summary><b>🇷🇺 Русский</b></summary>

### 🇷🇺 Русский

**TrafficAI** — приложение для распознавания дорожной обстановки в реальном времени, которое работает полностью на Android-смартфоне.

- **Распознаёт:** автомобили, номера, пешеходов, мотоциклы, светофоры, знаки STOP и животных.
- **Запись:** видео 1080p со звуком, HUD встроен прямо в видео.
- **Производительность:** YOLOv8n INT8 (ONNX Runtime). Превью 30 FPS и ~60 мс на одно распознавание.
- **Трекинг:** компенсирует задержку, поэтому рамки не отстают от объектов.
- **Умная логика:** знает, едет ли ваш автомобиль, поэтому метка MOVING / STOPPED остаётся верной.
- **Предупреждения:** пешеход на вашей полосе, животное на дороге и быстро приближающийся автомобиль.
- **Установка:** скачайте APK в [Releases](../../releases/latest). Нужны Android 8.0+ и разрешения на камеру и микрофон.
- **Конфиденциальность:** весь анализ выполняется на устройстве, изображения никуда не загружаются.
- **Внимание:** это не сертифицированная система безопасности; не пользуйтесь телефоном за рулём.
- **Лицензия:** GNU AGPL-3.0.

</details>

<details>
<summary><b>🇩🇪 Deutsch</b></summary>

### 🇩🇪 Deutsch

**TrafficAI** ist eine Echtzeit-Verkehrserkennung, die vollständig auf dem Android-Smartphone läuft.

- **Erkennt:** Fahrzeuge, Kennzeichen, Fußgänger, Motorräder, Ampeln, STOP-Schilder und Tiere.
- **Aufnahme:** 1080p-Video mit Ton, das HUD ist direkt im Video.
- **Leistung:** YOLOv8n INT8 (ONNX Runtime). 30 FPS Vorschau und ~60 ms pro Erkennung.
- **Tracking:** gleicht die Latenz aus, damit die Boxen am Objekt bleiben.
- **Intelligent:** erkennt, ob dein Auto fährt, damit das Label MOVING / STOPPED stimmt.
- **Warnungen:** Fußgänger in deiner Spur, Tier auf der Straße und schnell näherkommendes Fahrzeug.
- **Installation:** APK unter [Releases](../../releases/latest) herunterladen. Benötigt Android 8.0+ sowie Kamera- und Mikrofonberechtigung.
- **Datenschutz:** Die gesamte Analyse läuft auf dem Gerät, es werden keine Bilder hochgeladen.
- **Hinweis:** kein zertifiziertes Sicherheitssystem; das Handy während der Fahrt nicht bedienen.
- **Lizenz:** GNU AGPL-3.0.

</details>

<details>
<summary><b>🇯🇵 日本語</b></summary>

### 🇯🇵 日本語

**TrafficAI** は、Android スマートフォン上だけで動作するリアルタイム交通認識アプリです。

- **検出：** 車両、ナンバープレート、歩行者、バイク、信号機、STOP 標識、動物。
- **録画：** 音声付きの 1080p 動画。HUD は動画に直接描き込まれます。
- **性能：** YOLOv8n INT8 (ONNX Runtime)。プレビュー 30 FPS、1 回の検出は約 60 ms。
- **追跡：** 遅延を補正するため、枠が対象に吸い付くように追従します。
- **スマート：** 自車が走行中かどうかを判断し、MOVING / STOPPED を正しく表示します。
- **警告：** 自車線の歩行者、路上の動物、急接近する車両。
- **インストール：** [Releases](../../releases/latest) から APK をダウンロード。Android 8.0 以上と、カメラ・マイクの権限が必要です。
- **プライバシー：** 解析はすべて端末内で行われ、画像はアップロードされません。
- **注意：** 認証済みの安全システムではありません。運転中はスマートフォンを操作しないでください。
- **ライセンス：** GNU AGPL-3.0。

</details>

---

<div align="center">

**If TrafficAI is useful to you, please give it a ⭐**

<sub>Built with Kotlin · CameraX · ONNX Runtime · YOLOv8 · ML Kit</sub>

</div>
