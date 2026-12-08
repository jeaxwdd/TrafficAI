package com.trafficai.lpr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.os.Handler
import android.os.HandlerThread
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Choreographer
import android.view.Gravity
import android.view.ScaleGestureDetector
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.CameraEffect
import androidx.camera.core.UseCaseGroup
import androidx.camera.effects.Frame
import androidx.camera.effects.OverlayEffect
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.trafficai.lpr.ml.Detection
import com.trafficai.lpr.ml.PlateOcr
import com.trafficai.lpr.ml.YoloDetector
import com.trafficai.lpr.track.Track
import com.trafficai.lpr.track.VehicleTracker
import com.trafficai.lpr.ui.ControlsView
import com.trafficai.lpr.ui.HudRenderer
import com.trafficai.lpr.ui.HudStats
import com.trafficai.lpr.ui.OverlayView
import com.trafficai.lpr.util.Framing
import com.trafficai.lpr.util.GallerySaver
import com.trafficai.lpr.util.LocaleHelper
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    private lateinit var previewView: PreviewView
    private lateinit var overlayView: OverlayView
    private lateinit var controls: ControlsView
    private lateinit var statusText: TextView

    /** Analiz + arac tespiti (ayni thread: CameraX yalnizca islenecek kareyi RGBA'ya cevirir). */
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val enrichExecutor = Executors.newSingleThreadExecutor()
    /** Video HUD'u (OverlayEffect) bu thread'de GPU canvas'ina cizilir. */
    private val effectThread = HandlerThread("hud-video").apply { start() }
    private var overlayEffect: OverlayEffect? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    /** Son analiz karesinin sensor->tampon donusumu; kutulari videoya esler. */
    private val boxMatrix = Matrix()
    private val uprightMatrix = Matrix()
    private val canvasMatrix = Matrix()
    private val tmpRect = RectF()
    @Volatile private var enrichBusy = false
    @Volatile private var lastEnrichAt = 0L

    // Hizli araca yetissin: olcume daha cok guven, kutu tahmine daha cabuk yaklasir.
    private val tracker = VehicleTracker(posGain = 0.9f, sizeGain = 0.45f, displayTau = 40f, clock = ::nowMs)
    /** Yaya, bisiklet, motosiklet, trafik isigi: sinif bazli ayri takip. */
    // Yaya/motosiklet hizli yon degistirir: olcume daha cok guvenilir, kutu gecikmez.
    private val objTracker = VehicleTracker(strictClass = true, posGain = 0.95f, sizeGain = 0.8f, displayTau = 30f, maxDrawn = 24, clock = ::nowMs)
    private val videoRenderer: HudRenderer by lazy { HudRenderer(this) }

    @Volatile private var vehicleDetector: YoloDetector? = null
    @Volatile private var plateDetector: YoloDetector? = null
    @Volatile private var ocr: PlateOcr? = null

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var previewUseCase: Preview? = null
    @Volatile private var zoomRatio = 1f
    private var minZoom = 1f
    private var maxZoom = 1f
    @Volatile private var focalRatio = 0f

    private var detBuf: Bitmap? = null
    private var enrichBuf: Bitmap? = null
    private val enrichCanvas = android.graphics.Canvas()

    private val scaleDetector by lazy {
        ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                applyZoom(zoomRatio * detector.scaleFactor)
                return true
            }
        })
    }

    @Volatile private var destroyed = false
    @Volatile private var langSwitchAt = 0L
    @Volatile private var recording = false
    @Volatile private var stats = HudStats()
    @Volatile private var frameW = 0
    @Volatile private var frameH = 0

    private var recordFile: File? = null
    private var lastFile: File? = null
    private var saveAfterStop = false // kayit surerken KAYDET: once durdur, bitince bu kaydi kaydet
    @Volatile private var recordStart = 0L
    @Volatile private var fpsEma = 0f
    private var lastCaptureNs = 0L
    private var detFpsEma = 0f
    private var lastDetAt = 0L
    private var frameCount = 0
    private var pendingSelfTest = false

    /** Kutular vsync'te ilerler: tespit 10-15 fps olsa da hareket akici. */
    private var lastVsyncNs = 0L
    private val vsync = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (destroyed) return
            val dt = if (lastVsyncNs == 0L) 16f else (frameTimeNanos - lastVsyncNs) / 1_000_000f
            lastVsyncNs = frameTimeNanos
            tracker.advance(dt)
            objTracker.advance(dt)
            overlayView.submit(tracker.snapshot(), objTracker.snapshot(), stats, recording, elapsedMs(), frameW, frameH)
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (grants[Manifest.permission.CAMERA] == true) loadModels() else {
                toast(getString(R.string.toast_camera_required))
                finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        buildUi()
        requestPermissions()
        pendingSelfTest = intent?.getBooleanExtra("selftest", false) == true
        restoreUnsavedRecording()
        // Test: --ez rectest true -> 8 sn sonra 5 sn kayit (log: "record done").
        if (intent?.getBooleanExtra("rectest", false) == true) {
            mainHandlerPost(8000) { startRecording() }
            mainHandlerPost(13000) { stopRecording() }
        }
        Choreographer.getInstance().postFrameCallback(vsync)
    }

    /**
     * configChanges ile aktivite yeniden olusmadigi icin use case donusleri
     * elle guncellenir (aksi halde dikeyde analiz karesi yatay kaliyordu).
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val rot = window.decorView.display?.rotation ?: android.view.Surface.ROTATION_0
        runCatching { previewUseCase?.targetRotation = rot }
        runCatching { videoCapture?.targetRotation = rot }
    }

    /** Cihaz ustu kontrol: `adb shell am start -n ... --ez selftest true [--es selftestimg yol]`. */
    private fun runSelfTest() {
        Thread {
            try {
                intent?.getStringExtra("selftestvid")?.let { trackTest(it); return@Thread }
                val imgPath = intent?.getStringExtra("selftestimg")
                val src = (if (imgPath != null) android.graphics.BitmapFactory.decodeFile(imgPath) else null)
                    ?: assets.open("selftest.jpg").use { android.graphics.BitmapFactory.decodeStream(it) }
                val det = vehicleDetector ?: return@Thread
                det.detect(src)
                val t0 = SystemClock.elapsedRealtime()
                val dets = det.detect(src)
                Log.d(TAG, "SELFTEST det=${dets.size} ${SystemClock.elapsedRealtime() - t0}ms ep=${det.epName}")
                val tr = VehicleTracker()
                var tracks = emptyList<Track>()
                repeat(3) { i -> tracks = tr.update(dets, SystemClock.elapsedRealtime() - i) }
                val e0 = SystemClock.elapsedRealtime()
                repeat(3) { enrich(src, tracks, SystemClock.elapsedRealtime() + it * 1000L) }
                Log.d(TAG, "SELFTEST enrich=${SystemClock.elapsedRealtime() - e0}ms")
                for (t in tracks) {
                    Log.d(TAG, "SELFTEST track id=${t.id} cls=${t.classId} plate=${t.plate} color=${t.colorName} box=${t.box}")
                }
                val o = ocr
                if (o != null) {
                    val cases = listOf("TR 34 ABC 123", "06 A 1234", "35AB4O7", "34-XY-123", "99 AB 123", "TR34KL5678")
                    Log.d(TAG, "SELFTEST parse " + cases.joinToString { "$it->${o.parse(it)}" })
                }
            } catch (t: Throwable) {
                Log.e(TAG, "SELFTEST fail", t)
            }
        }.start()
    }

    /**
     * Video uzerinde uctan uca test: uygulamanin gercek tespit/takip/uyari
     * akisi (runDetection) her 3. karede, ekran kutusu ilerletmesi her karede.
     * Bazi kareler HUD ile /sdcard/Download/trk_*.jpg olarak yazilir.
     */
    @Volatile private var testing = false
    /** Testte video zamani (kare*33ms), yoksa gercek saat: takip hizlari gercekci olsun. */
    @Volatile private var testClock = -1L
    private fun nowMs(): Long = if (testClock >= 0) testClock else SystemClock.elapsedRealtime()

    private fun trackTest(path: String) {
        testing = true
        // Resim verilirse ayni kare 90 kez islenir (video okuyamayan emulator icin).
        val still = if (path.endsWith(".jpg") || path.endsWith(".png")) android.graphics.BitmapFactory.decodeFile(path) else null
        val mmr = android.media.MediaMetadataRetriever().apply { if (still == null) setDataSource(path) }
        val n = if (still != null) 90 else mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull()
            ?: ((mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 30 / 1000).toInt()
        val r = HudRenderer(this)
        val ids = HashSet<Int>()
        val objIds = HashMap<Int, MutableSet<Int>>()
        var warnFrames = 0
        var fcwFrames = 0
        var animalFrames = 0
        var stopFrames = 0
        var egoFrames = 0
        var movLabels = 0; var allLabels = 0
        val egoVals = ArrayList<Int>()
        // Akicilik olcumu: jit = kutu merkezinin 2. farki / genislik (titreme),
        // lag = tespit geldiginde ekran kutusu ile yeni olcum arasi / genislik (geride kalma).
        val hist = HashMap<Int, FloatArray>()
        var jitSum = 0.0; var jitN = 0; var lagSum = 0.0; var lagN = 0
        val lights = HashMap<String, Int>()
        // dump: HUD'lu kareler (her 2.) /sdcard/Download/gif/ altina (README GIF'leri).
        val dump = intent?.getBooleanExtra("dump", false) == true
        if (dump) java.io.File("/sdcard/Download/gif").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        // Gercek gecikme: tespit karesi alinir, sonucu ~2 kare (66 ms) sonra gelir.
        var pending: Bitmap? = null
        var pendingAt = 0L
        testClock = 0L
        var last = 0L
        for (i in 0 until n) {
            testClock = i * 33L
            val f = still?.copy(Bitmap.Config.ARGB_8888, false) ?: mmr.getFrameAtIndex(i) ?: continue
            val bmp = f.copy(Bitmap.Config.ARGB_8888, true); f.recycle()
            val now = testClock
            tracker.advance((now - last).toFloat()); objTracker.advance((now - last).toFloat()); last = now
            if (i % 3 == 2) pending?.let {
                val before = tracker.snapshot().associate { t -> t.id to floatArrayOf(t.box.centerX(), t.box.centerY(), t.box.width()) }
                runDetection(it, pendingAt); it.recycle(); pending = null
                for (t in tracker.snapshot()) {
                    val b = before[t.id] ?: continue
                    if (t.missed != 0 || t.hits < 4) continue
                    // Olcum karesi ~66 ms once alindi: dogru karsilastirma ekran kutusunun o anki tahmini.
                    lagSum += Math.hypot((b[0] - t.state.centerX()).toDouble(), (b[1] - t.state.centerY()).toDouble()) / b[2]; lagN++
                }
            }
            if (i % 3 == 0) { pending?.recycle(); pending = bmp.copy(Bitmap.Config.ARGB_8888, false); pendingAt = now }
            val shown = tracker.snapshot()
            val objs = objTracker.snapshot()
            shown.forEach { ids.add(it.id) }
            objs.forEach { objIds.getOrPut(it.classId) { HashSet() }.add(it.id) }
            objs.filter { it.classId == 9 && it.colorName != null }.forEach { lights[it.colorName!!] = (lights[it.colorName!!] ?: 0) + 1 }
            if (stats.pedWarning) warnFrames++
            if (stats.fcwWarning) fcwFrames++
            if (stats.animalWarning) animalFrames++
            if (egoMoving) egoFrames++
            if (i % 3 == 0) egoVals.add(egoEma.toInt())
            allLabels += shown.size; movLabels += shown.count { it.moving }
            for (t in shown) {
                val h = hist.getOrPut(t.id) { floatArrayOf(Float.NaN, 0f, Float.NaN, 0f) }
                val cx = t.box.centerX(); val cy = t.box.centerY()
                if (!h[0].isNaN() && !h[2].isNaN() && t.hits >= 4) {
                    jitSum += Math.hypot((cx - 2 * h[0] + h[2]).toDouble(), (cy - 2 * h[1] + h[3]).toDouble()) / t.box.width(); jitN++
                }
                h[2] = h[0]; h[3] = h[1]; h[0] = cx; h[1] = cy
            }
            if (objs.any { it.classId == 11 && it.colorName == "STOP" }) stopFrames++
            if (dump && i % 2 == 0) {
                r.draw(android.graphics.Canvas(bmp), bmp.width.toFloat(), bmp.height.toFloat(), shown, stats, false, 0L, objects = objs)
                java.io.FileOutputStream("/sdcard/Download/gif/f_%04d.jpg".format(i / 2)).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            } else if (i % 60 == 30) {
                r.draw(android.graphics.Canvas(bmp), bmp.width.toFloat(), bmp.height.toFloat(), shown, stats, false, 0L, objects = objs)
                java.io.FileOutputStream("/sdcard/Download/trk_$i.jpg").use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            }
            bmp.recycle()
        }
        pending?.recycle()
        testClock = -1L
        Log.d(TAG, "TRACKTEST frames=$n vehIds=${ids.size} objIds=${objIds.mapValues { it.value.size }} " +
            "pedWarnFrames=$warnFrames fcwFrames=$fcwFrames animalFrames=$animalFrames stopFrames=$stopFrames lights=$lights " +
            "egoFrames=$egoFrames moving=$movLabels/$allLabels jit=${"%.2f".format(1000 * jitSum / maxOf(1, jitN))} lag=${"%.1f".format(100 * lagSum / maxOf(1, lagN))} ego=$egoVals")
    }

    private fun buildUi() {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            // COMPATIBLE (TextureView): configChanges ile ekran donunce
            // SurfaceView onizlemesi yatayda yamuk/gerilmis kaliyordu.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        root.addView(previewView, matchParent())

        overlayView = OverlayView(this)
        root.addView(overlayView, matchParent())

        controls = ControlsView(this)
        controls.onStart = { startRecording() }
        controls.onStop = { stopRecording() }
        controls.onSave = { saveToGallery() }
        controls.onQuality = { v -> showQualityMenu(v) }
        controls.onZoomOut = { applyZoom(zoomRatio - 0.5f) }
        controls.onZoomIn = { applyZoom(zoomRatio + 0.5f) }
        controls.onLang = lang@{
            // Hizli ardisik dokunuslarda ust uste recreate() uygulamayi cokertiyordu.
            val now = SystemClock.elapsedRealtime()
            // Kayitta dil degisirse aktivite yeniden kurulur ve kayit yarida kesilirdi.
            if (isFinishing || isDestroyed || recording || now - langSwitchAt < 800L) return@lang
            langSwitchAt = now
            LocaleHelper.toggle(this)
            runCatching { recreate() }
        }
        controls.onHiddenChanged = { hidden ->
            overlayView.controlsHidden = hidden
            overlayView.invalidate()
        }
        root.addView(controls, matchParent())

        root.setOnTouchListener { _, e ->
            scaleDetector.onTouchEvent(e)
            true
        }

        statusText = TextView(this).apply {
            text = getString(R.string.status_loading)
            setTextColor(0xCCFFFFFF.toInt())
            textSize = 11f
            gravity = Gravity.CENTER
            letterSpacing = 0.12f
        }
        val stLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        )
        stLp.gravity = Gravity.CENTER
        root.addView(statusText, stLp)
        setContentView(root)
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT,
        FrameLayout.LayoutParams.MATCH_PARENT
    )

    private fun requestPermissions() {
        val needed = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) loadModels() else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun loadModels() {
        Thread {
            try {
                // Kamera modeller yuklenirken acilir; ilk kareler bos gecmesin diye
                // once dedektor, sonra kamera.
                // INT8 modeller (tools/quantize_int8.py): FP32'ye gore ~4x hizli.
                // 2 thread: buyuk.KUCUK cekirdekli SoC'lerde 4 thread kucuk
                // cekirdege dusup yavasliyordu (test cihazinda 48 ms vs 66 ms).
                vehicleDetector = YoloDetector(
                    // Dinamik girisli model, karenin oraninda giris (dikeyde 256x448):
                    // 320x320 kareye gore ayni is yukunde ~1.4x cozunurluk = daha uzak tespit.
                    applicationContext, "yolov8n_int8.onnx", intent.getIntExtra("detsize", DET_LONG),
                    // Dusuk esik motosiklet/bisiklet icin; diger siniflar runDetection'da elenir.
                    confThreshold = 0.20f, iouThreshold = 0.45f,
                    classFilter = setOf(0, 1, 2, 3, 5, 7, 9, 11, 15, 16, 17, 18, 19), maxDetections = 40,
                    threads = 2, ep = "cpu", rect = true
                )
                runOnUiThread { statusText.visibility = TextView.GONE; startCamera() }
                startDetectLoop()
                plateDetector = YoloDetector(
                    applicationContext, "plate_int8.onnx", 640,
                    // 1 thread: arka plandaki plaka okumasi tespitle buyuk cekirdek kavgasi yapmasin.
                    confThreshold = 0.10f, iouThreshold = 0.40f, maxDetections = 3, threads = 1, ep = "cpu"
                )
                ocr = PlateOcr()
                if (pendingSelfTest) runOnUiThread { runSelfTest() }
            } catch (t: Throwable) {
                Log.e(TAG, "model load", t)
                runOnUiThread {
                    statusText.visibility = TextView.VISIBLE
                    statusText.text = getString(R.string.status_model_failed)
                    toast(getString(R.string.toast_model_failed) + ": ${t.message}")
                }
            }
        }.start()
    }

    private fun backCameraCharacteristics(): CameraCharacteristics? = runCatching {
        val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = manager.cameraIdList.firstOrNull { cid ->
            manager.getCameraCharacteristics(cid).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_BACK
        } ?: manager.cameraIdList.firstOrNull()
        id?.let { manager.getCameraCharacteristics(it) }
    }.getOrNull()

    /** Odak uzakligi / sensor genisligi; mesafe tahmini icin. */
    private fun focalRatioOf(ch: CameraCharacteristics?): Float {
        ch ?: return 0f
        val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return 0f
        val size = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return 0f
        return if (size.width <= 0f) 0f else focal / size.width
    }

    /**
     * Denenecek fps araliklari, en iyiden: cihaz 60 destekliyorsa 60, sonra 30
     * (ust siniri 30 olanlardan alt siniri en yuksek: [30,30] > [24,30]),
     * son care CameraX varsayilani (null). Varsayilan otomatik pozlama los
     * ortamda 15-20 fps'e dusuyordu.
     */
    private fun fpsCandidates(ch: CameraCharacteristics?): List<Range<Int>?> {
        val ranges = ch?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: return listOf(null)
        Log.d(TAG, "fps ranges ${ranges.joinToString()}")
        val out = ArrayList<Range<Int>?>()
        ranges.filter { it.upper == 60 }.maxByOrNull { it.lower }?.let { out.add(it) }
        (ranges.filter { it.upper == 30 }.maxByOrNull { it.lower }
            ?: ranges.filter { it.upper < 60 }.maxByOrNull { it.upper * 100 + it.lower })?.let { out.add(it) }
        out.add(null)
        return out
    }

    @Volatile private var boundFps: Range<Int>? = null
    @Volatile private var zoomQuietUntil = 0L

    // Kullanici secimi (kalici): video kalitesi ve fps; 0 = otomatik (en iyi).
    private val prefs by lazy { getSharedPreferences("camera", MODE_PRIVATE) }
    private var fpsChoices: List<Range<Int>> = emptyList()
    private fun selectedQuality(): Quality = when (prefs.getString("quality", "FHD")) {
        "UHD" -> Quality.UHD
        "HD" -> Quality.HD
        "SD" -> Quality.SD
        else -> Quality.FHD
    }
    private fun qualityName(q: Quality) = when (q) {
        Quality.UHD -> "UHD"; Quality.HD -> "HD"; Quality.SD -> "SD"; else -> "FHD"
    }
    private fun qualityLabel(q: Quality) = when (q) {
        Quality.UHD -> "4K"; Quality.HD -> "720p"; Quality.SD -> "480p"; else -> "1080p"
    }

    /** Desteklenen kalite x fps listesi; secilince kamera yeniden baglanir. */
    private fun showQualityMenu(anchor: android.view.View) {
        if (recording) return
        val cam = camera ?: return
        val quals = runCatching {
            Recorder.getVideoCapabilities(cam.cameraInfo).getSupportedQualities(androidx.camera.core.DynamicRange.SDR)
        }.getOrDefault(listOf(Quality.FHD, Quality.HD))
        val fpsList = fpsChoices.map { it.upper }.distinct().sortedDescending().ifEmpty { listOf(30) }
        val items = ArrayList<Pair<Quality, Int>>()
        for (q in quals) for (f in fpsList) items.add(q to f)
        val curQ = selectedQuality()
        val curF = boundFps?.upper ?: 30
        val menu = android.widget.PopupMenu(this, anchor)
        items.forEachIndexed { i, (q, f) ->
            menu.menu.add(0, i, i, "${qualityLabel(q)} \u00B7 ${f} FPS").apply {
                isCheckable = true
                isChecked = q == curQ && f == curF
            }
        }
        menu.setOnMenuItemClickListener { item ->
            val (q, f) = items[item.itemId]
            prefs.edit().putString("quality", qualityName(q)).putInt("fps", f).apply()
            startCamera()
            true
        }
        menu.show()
    }

    /** Kullanicinin sectigi fps one alinir; desteklenmezse siradaki denenir. */
    private fun orderByPreference(c: List<Range<Int>?>): List<Range<Int>?> {
        val want = prefs.getInt("fps", 0)
        if (want == 0) return c
        return c.filter { it != null && it.upper == want } + c.filter { it == null || it.upper != want }
    }

    private fun updateQualityLabel() {
        controls.setQuality("${qualityLabel(selectedQuality())}\n${boundFps?.upper ?: 30}")
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                val ch = backCameraCharacteristics()
                focalRatio = focalRatioOf(ch)
                val all = fpsCandidates(ch)
                fpsChoices = all.filterNotNull()
                val candidates = orderByPreference(all)
                var lastErr: Throwable? = null
                for (fps in candidates) {
                    try {
                        bindCamera(provider, fps)
                        // Bazi cihazlar 60'i kabul edip 30 veriyor: olcup gerekirse dus.
                        if (fps != null && fps.upper >= 60) verifyFps(provider, candidates)
                        updateQualityLabel()
                        return@addListener
                    } catch (t: Throwable) {
                        Log.w(TAG, "bind fps=$fps failed: ${t.message}")
                        lastErr = t
                    }
                }
                throw lastErr ?: IllegalStateException("camera")
            } catch (t: Throwable) {
                Log.e(TAG, "camera", t)
                toast(getString(R.string.toast_camera_failed) + ": ${t.message}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun verifyFps(provider: ProcessCameraProvider, candidates: List<Range<Int>?>) {
        mainHandlerPost(3000L) {
            if (destroyed || recording) return@mainHandlerPost
            Log.d(TAG, "fps check bound=$boundFps measured=${fpsEma.toInt()}")
            if (fpsEma in 1f..45f) {
                val next = candidates.firstOrNull { it == null || it.upper < 60 }
                runCatching { bindCamera(provider, next) }.onFailure { Log.e(TAG, "rebind", it) }
                updateQualityLabel()
            }
        }
    }

    private fun mainHandlerPost(delay: Long, r: () -> Unit) =
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(r, delay)

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun bindCamera(provider: ProcessCameraProvider, fpsRange: Range<Int>?) {
            run {

                val previewBuilder = Preview.Builder().setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                        .build()
                )
                val recorder = Recorder.Builder()
                    .setQualitySelector(
                        // Secilen kalite; desteklenmezse bir alti (sonra bir ustu).
                        QualitySelector.from(selectedQuality(), FallbackStrategy.lowerQualityOrHigherThan(selectedQuality()))
                    ).build()
                val videoBuilder = VideoCapture.Builder(recorder)
                if (fpsRange != null) {
                    // CameraX bu fps'i destekleyen cozunurlukleri secer; olmazsa bind hata verir.
                    previewBuilder.setTargetFrameRate(fpsRange)
                    videoBuilder.setTargetFrameRate(fpsRange)
                    Camera2Interop.Extender(previewBuilder)
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                    Camera2Interop.Extender(videoBuilder)
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                }
                // Gercek kamera kare hizi (HUD'daki FPS): her tamamlanan yakalama sayilir.
                Camera2Interop.Extender(previewBuilder).setSessionCaptureCallback(
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(
                            session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult
                        ) {
                            val ts = result.get(android.hardware.camera2.CaptureResult.SENSOR_TIMESTAMP) ?: return
                            if (lastCaptureNs != 0L && ts > lastCaptureNs) {
                                val inst = 1e9f / (ts - lastCaptureNs)
                                fpsEma = if (fpsEma == 0f) inst else fpsEma * 0.93f + inst * 0.07f
                            }
                            lastCaptureNs = ts
                        }
                    }
                )
                val video = videoBuilder.build()
                videoCapture = video
                // HUD yalnizca videoya islenir (GPU). Ayri analiz akisi yok:
                // LIMITED kameralarda 3. akis videoyu 720p'ye
                // indiriyordu. Tespit karesi onizleme dokusundan alinir
                // (grabPreview), boylece video cihazin tam kalitesinde (1080p).
                val effect = overlayEffect ?: OverlayEffect(
                    CameraEffect.VIDEO_CAPTURE, 0, Handler(effectThread.looper)
                ) { Log.w(TAG, "overlay", it) }.also { fx ->
                    fx.setOnDrawListener { f -> runCatching { drawVideoOverlay(f) }.getOrDefault(true) }
                    overlayEffect = fx
                }
                val preview = previewBuilder.build().also { it.surfaceProvider = previewView.surfaceProvider }
                val rot0 = window.decorView.display?.rotation ?: android.view.Surface.ROTATION_0
                preview.targetRotation = rot0
                video.targetRotation = rot0
                previewUseCase = preview

                provider.unbindAll()
                lastCaptureNs = 0L
                fpsEma = 0f
                val cam = provider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_BACK_CAMERA,
                    UseCaseGroup.Builder().addUseCase(preview)
                        .addUseCase(video).addEffect(effect).build()
                )
                camera = cam
                val zs = cam.cameraInfo.zoomState.value
                minZoom = zs?.minZoomRatio ?: 1f
                maxZoom = zs?.maxZoomRatio ?: 1f
                zoomRatio = minZoom
                runCatching { cam.cameraControl.setZoomRatio(minZoom) }
                controls.setZoom("%.1fx".format(minZoom))
                boundFps = fpsRange
                Log.d(TAG, "camera fps=$fpsRange prev=${preview.resolutionInfo?.resolution} zoom=$minZoom..$maxZoom")
            }
    }

    private fun ensure(buf: Bitmap?, w: Int, h: Int): Bitmap =
        if (buf != null && !buf.isRecycled && buf.width == w && buf.height == h) buf
        else {
            buf?.recycle()
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        }

    /** RGBA tamponunu ayirma yapmadan yeniden kullanilan bitmap'e kopyalar. */
    private fun fill(dst: Bitmap, proxy: ImageProxy) {
        val plane = proxy.planes[0]
        if (plane.rowStride == proxy.width * 4 && plane.pixelStride == 4) {
            val b = plane.buffer
            b.rewind()
            dst.copyPixelsFromBuffer(b)
        } else {
            val tmp = proxy.toBitmap()
            android.graphics.Canvas(dst).drawBitmap(tmp, 0f, 0f, null)
            tmp.recycle()
        }
    }

    /**
     * Analiz karesi: tespit burada (ayni thread) yapilir. KEEP_ONLY_LATEST ile
     * CameraX yalnizca islenen kareyi RGBA'ya cevirir; her kareyi cevirmek
     * 1440p'de bir cekirdegi tamamen yiyordu.
     */
    private fun startDetectLoop() = cameraExecutor.execute {
        while (!destroyed) {
            val now = SystemClock.elapsedRealtime()
            val bmp = if (testing || camera == null) null else grabPreview()
            if (bmp == null) { Thread.sleep(100); continue }
            frameW = bmp.width
            frameH = bmp.height
            try {
                runDetection(bmp, now)
            } catch (t: Throwable) {
                Log.w(TAG, "detect", t)
            }
            // Pil: yol bossa ~10 Hz, tasarruf modunda ~8 Hz, aksi halde ~15 Hz tespit.
            // Kayitta tam hiz (videodaki kutular akici kalsin).
            val idle = stats.vehicles == 0 && objTracker.snapshot().isEmpty()
            val minGap = when {
                idle -> 100L
                powerManager.isPowerSaveMode -> 120L
                else -> 66L
            }
            val wait = minGap - (SystemClock.elapsedRealtime() - now)
            if (wait > 0 && !recording) Thread.sleep(wait)
        }
    }

    private var grabRaw: Bitmap? = null
    private val grabMatrix = Matrix()

    /**
     * Onizleme dokusundan (TextureView) 720p analiz karesi. Doku cihazin dogal
     * yonunde (telefonda dikey) gelir; ekran donukse karede dondurulur.
     * Uygulama arka plandaysa null (pil).
     */
    private fun grabPreview(): Bitmap? {
        val latch = java.util.concurrent.CountDownLatch(1)
        var raw: Bitmap? = null
        var rot = 0
        runOnUiThread {
            try {
                val tv = previewView.getChildAt(0) as? android.view.TextureView
                if (tv != null && tv.isAvailable && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                    val r = window.decorView.display?.rotation ?: 0
                    rot = r * 90
                    val portrait = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
                    val naturalPortrait = portrait == (r % 2 == 0)
                    val b = if (naturalPortrait) ensure(grabRaw, 720, 1280) else ensure(grabRaw, 1280, 720)
                    grabRaw = b
                    tv.getBitmap(b)
                    raw = b
                }
            } catch (t: Throwable) {
                Log.w(TAG, "grab", t)
            }
            latch.countDown()
        }
        latch.await(500, TimeUnit.MILLISECONDS)
        val src = raw ?: return null
        if (rot == 0) return src
        val w = if (rot % 180 == 0) src.width else src.height
        val h = if (rot % 180 == 0) src.height else src.width
        val dst = ensure(detBuf, w, h).also { detBuf = it }
        grabMatrix.setRotate(-rot.toFloat(), src.width / 2f, src.height / 2f)
        grabMatrix.postTranslate((w - src.width) / 2f, (h - src.height) / 2f)
        android.graphics.Canvas(dst).drawBitmap(src, grabMatrix, null)
        return dst
    }

    private val powerManager by lazy { getSystemService(POWER_SERVICE) as android.os.PowerManager }

    /**
     * Video karesine HUD'u cizer (GPU, OverlayEffect). Kutular dik tespit karesinden
     * dik video koordinatina olceklenir.
     */
    private fun drawVideoOverlay(frame: Frame): Boolean {
        val canvas = frame.overlayCanvas
        canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        if (!recording) return true
        val fw = frameW
        val fh = frameH
        if (fw == 0 || fh == 0) return true
        val crop = frame.cropRect
        val rot = frame.rotationDegrees
        val cw = crop.width().toFloat()
        val ch = crop.height().toFloat()
        val w = if (rot % 180 == 0) cw else ch
        val h = if (rot % 180 == 0) ch else cw
        uprightMatrix.reset()
        uprightMatrix.postTranslate(-crop.left.toFloat(), -crop.top.toFloat())
        uprightMatrix.postRotate(rot.toFloat())
        when (rot) {
            90 -> uprightMatrix.postTranslate(ch, 0f)
            180 -> uprightMatrix.postTranslate(cw, ch)
            270 -> uprightMatrix.postTranslate(0f, cw)
        }
        // Tespit karesi ve video ayni 16:9 gorus alani, ikisi de dik: olcek yeterli.
        boxMatrix.setScale(w / fw, h / fh)
        if (!uprightMatrix.invert(canvasMatrix)) return true
        canvas.save()
        canvas.concat(canvasMatrix)
        videoRenderer.draw(
            canvas, w, h, tracker.snapshot(), stats, true, elapsedMs(),
            map = { r -> RectF().also { boxMatrix.mapRect(it, r) } },
            objects = objTracker.snapshot()
        )
        canvas.restore()
        return true
    }

    // Kendi aracimizin hareketi: nesne disi arka planin kareler arasi degisimi.
    private var egoRow = IntArray(0)
    private var egoPrev: FloatArray? = null
    private var egoEma = 0f
    @Volatile private var egoMoving = false

    private fun updateEgoMotion(bmp: Bitmap, dets: List<Detection>, objs: List<Detection>) {
        // Hucre ortalamasi (her 4. satir/sutun): bilinear kucultme gurultuyu buyutuyordu.
        val bw = bmp.width; val bh = bmp.height
        if (egoRow.size != bw) egoRow = IntArray(bw)
        val cur = FloatArray(EGO_G * EGO_G)
        val cnt = IntArray(EGO_G * EGO_G)
        for (y in 0 until bh step 4) {
            bmp.getPixels(egoRow, 0, bw, 0, y, bw, 1)
            val base = (y * EGO_G / bh) * EGO_G
            for (x in 0 until bw step 4) {
                val c = egoRow[x]
                val k = base + x * EGO_G / bw
                cur[k] += (c shr 16 and 255) * 0.3f + (c shr 8 and 255) * 0.59f + (c and 255) * 0.11f
                cnt[k]++
            }
        }
        for (i in cur.indices) if (cnt[i] > 0) cur[i] /= cnt[i]
        val prev = egoPrev
        egoPrev = cur
        if (prev == null) return
        val sx = bmp.width / EGO_G.toFloat(); val sy = bmp.height / EGO_G.toFloat()
        // Nesneler (genisletilmis kutu) ve takipteki araclar sayilmaz: yalnizca arka plan.
        val mask = (dets.map { it.box } + objs.map { it.box } + tracker.snapshot().map { it.state })
            .map { RectF(it).apply { inset(-it.width() * 0.25f, -it.height() * 0.25f) } }
        var sum = 0f; var n = 0
        for (i in cur.indices) {
            val px = (i % EGO_G + 0.5f) * sx; val py = (i / EGO_G + 0.5f) * sy
            if (mask.any { it.contains(px, py) }) continue
            sum += kotlin.math.abs(cur[i] - prev[i]); n++
        }
        if (n < 60) return
        egoEma = egoEma * 0.85f + (sum / n) * 0.15f
        egoMoving = if (egoMoving) egoEma > EGO_OFF else egoEma > EGO_ON
        tracker.egoMoving = egoMoving
    }

    private fun runDetection(bmp: Bitmap, frameTime: Long) {
        if (destroyed) return
        val det = vehicleDetector ?: return
        val t0 = SystemClock.elapsedRealtime()
        val all = det.detect(bmp)
        val detMs = SystemClock.elapsedRealtime() - t0
        val minVeh = minOf(bmp.width, bmp.height) * 0.03f
        val wheels = all.filter { it.classId == 1 || it.classId == 3 }
        val dets = all.filter { v ->
            v.classId in VEHICLE && v.score >= 0.25f && v.box.width() >= minVeh && v.box.height() >= minVeh &&
                // Arkadan otomobil enine genistir; dar-uzun "araba" motosiklet/yayadir.
                !(v.classId == 2 && v.box.height() > v.box.width() * 1.25f) &&
                // Ayni yerde motosiklet/bisiklet de bulunduysa araba kutusu atilir.
                wheels.none { w -> RectF(w.box).let { it.intersect(v.box) && it.width() * it.height() > w.box.width() * w.box.height() * 0.6f } }
        }
        val persons = all.filter { it.classId == 0 && it.score >= 0.30f }
        val riders = HashSet<Detection>()
        val objs = ArrayList<Detection>()
        for (w in wheels) {
            // Surucu/yolcu yaya sayilmaz; kutusu aracin kutusuna katilir (motosiklet + surucu tek kutu).
            // Surucu: yatayda aracin ustunde ve ayaklari aracin govdesinde (tekerlek hizasinin
            // ustunde). Park etmis motosikletin yaninda/arkasinda duran yaya surucu sayilmaz.
            val wb = w.box
            val b = RectF(wb)
            for (p in persons) {
                if (p in riders) continue
                val ov = minOf(p.box.right, wb.right) - maxOf(p.box.left, wb.left)
                val onTop = ov > p.box.width() * 0.5f &&
                    p.box.bottom in (wb.top + wb.height() * 0.15f)..(wb.bottom - wb.height() * 0.08f) &&
                    p.box.top < wb.top
                if (onTop) { riders.add(p); b.union(p.box) }
            }
            objs.add(w.copy(box = b))
        }
        // Motosiklet bu karede kacirildiysa: takipteki motosiklet+surucu kutusunun
        // neredeyse tamamen icinde kalan kisi yine surucudur ve motosiklet izini yasatir.
        val knownWheels = objTracker.snapshot().filter { it.classId == 1 || it.classId == 3 }.map { RectF(it.state) }
        for (p in persons) {
            if (p in riders) continue
            val inWheel = knownWheels.any { k ->
                val ix = maxOf(0f, minOf(k.right, p.box.right) - maxOf(k.left, p.box.left))
                val iy = maxOf(0f, minOf(k.bottom, p.box.bottom) - maxOf(k.top, p.box.top))
                ix * iy > p.box.width() * p.box.height() * 0.8f
            }
            objs.add(if (inWheel) p.copy(classId = 3) else p)
        }
        // Trafik isigi: yuksek guven, uzun ince kutu, bir aracin uzerinde
        // degil (stop lambasi / sinyal yanlis algilanmasin).
        all.filterTo(objs) { l ->
            l.classId == 9 && l.score >= 0.40f &&
                maxOf(l.box.width(), l.box.height()) >= minOf(l.box.width(), l.box.height()) * 1.4f &&
                dets.none { it.box.contains(l.box.centerX(), l.box.centerY()) }
        }
        // Hayvan (kedi/kopek/at/koyun/inek): tek sinif "hayvan" (16) olarak
        // izlenir; tur oylamasi kutuyu bolmesin.
        all.filter { it.classId in 15..19 && it.score >= 0.40f }.mapTo(objs) { it.copy(classId = 16) }
        // DUR levhasi: yuksek guven ve kareye yakin kutu; renk dogrulamasi asagida.
        all.filterTo(objs) { s ->
            s.classId == 11 && s.score >= 0.50f &&
                s.box.width() in s.box.height() * 0.75f..s.box.height() * 1.33f
        }
        updateEgoMotion(bmp, dets, objs)
        val tracks = tracker.update(dets, frameTime)
        val others = objTracker.update(objs, frameTime)
        var pedWarn = false
        var animalWarn = false
        for (o in others) {
            when (o.classId) {
                9 -> lightState(bmp, o)
                11 -> verifyStopSign(bmp, o)
                16 -> {
                    // Yolumuzda yakin hayvan: yaya ile ayni serit/yakinlik kurali.
                    val cx = o.state.centerX() / bmp.width
                    o.danger = o.hits >= 3 && cx in 0.25f..0.75f && o.state.bottom > bmp.height * 0.55f &&
                        o.state.width() > shortSideOf(bmp) * 0.08f
                    if (o.danger) animalWarn = true
                }
                0 -> {
                    // Yolumuzda: yatayda orta %40 serit, ayaklari karenin alt
                    // yarisinda (yakin) ve yaya yeterince buyuk.
                    val cx = o.state.centerX() / bmp.width
                    // En az 4 isabet: tek tuk kacan motosiklet surucusu uyari vermez.
                    o.danger = o.hits >= 4 && cx in 0.30f..0.70f &&
                        o.state.bottom > bmp.height * 0.55f &&
                        o.state.height() > bmp.height * 0.12f
                    if (o.danger) pedWarn = true
                }
            }
        }
        if (lastDetAt != 0L) {
            val inst = 1000f / (t0 - lastDetAt).coerceAtLeast(1)
            detFpsEma = if (detFpsEma == 0f) inst else detFpsEma * 0.9f + inst * 0.1f
        }
        lastDetAt = t0

        if (tracks.any { it.confirmed } && !enrichBusy && t0 - lastEnrichAt >= 250) {
            lastEnrichAt = t0
            enrichBusy = true
            val buf = ensure(enrichBuf, bmp.width, bmp.height).also { enrichBuf = it }
            enrichCanvas.setBitmap(buf)
            enrichCanvas.drawBitmap(bmp, 0f, 0f, null)
            enrichCanvas.setBitmap(null)
            val list = tracks.filter { it.confirmed }
            enrichExecutor.execute {
                try {
                    enrich(buf, list, SystemClock.elapsedRealtime())
                } catch (t: Throwable) {
                    Log.w(TAG, "enrich", t)
                } finally {
                    enrichBusy = false
                }
            }
        }

        // Carpisma uyarisi: onumuzdeki (orta serit) yakin arac kutusu hizla
        // buyuyorsa carpisma suresi = 1/buyume < ~2 sn. Histerezisli.
        var fcw = false
        val shortSide = minOf(bmp.width, bmp.height)
        for (t in tracks) {
            val cx = t.state.centerX() / bmp.width
            // Yalnizca tam onumuzdeki serit: yandan araya giren arac uyari vermesin.
            val near = t.hits >= 5 && cx in 0.40f..0.60f && t.state.width() > shortSide * 0.20f
            t.danger = near && t.growth > (if (t.danger) 0.3f else 0.6f) && SystemClock.elapsedRealtime() > zoomQuietUntil
            if (t.danger) fcw = true
        }

        val focal = if (focalRatio > 0f) focalRatio * maxOf(bmp.width, bmp.height) else bmp.width / 1.274f
        for (t in tracks) {
            val d = distanceMeters(t.state.width(), t.state.height(), focal, zoomRatio)
            t.distanceM = if (t.distanceM <= 0.5f) d else t.distanceM * 0.8f + d * 0.2f
        }
        if (frameCount++ % 30 == 0) {
            Log.d(
                TAG, "perf cam=${fpsEma.toInt()}fps det=${detFpsEma.toInt()}fps ${detMs}ms " +
                    "n=${dets.size} trk=${tracks.size} ${bmp.width}x${bmp.height} ego=${"%.1f".format(egoEma)}/$egoMoving"
            )
        }
        val shown = tracker.snapshot()
        stats = HudStats(
            vehicles = shown.size,
            moving = shown.count { it.moving },
            plates = shown.count { it.plate != null },
            fps = fpsEma.toInt(),
            capacity = Framing.capacity(bmp.width, bmp.height),
            hostConf = shown.maxOfOrNull { it.conf } ?: 0f,
            zoom = zoomRatio,
            pedWarning = pedWarn,
            fcwWarning = fcw,
            animalWarning = animalWarn
        )
    }

    private fun shortSideOf(b: Bitmap) = minOf(b.width, b.height)

    /**
     * DUR levhasi dogrulamasi: kutunun ic kisminin en az %35'i doygun kirmizi
     * ve %3'u beyaz (yazi) olmali; 3 kare ust uste tutarsa gosterilir
     * (colorName = "STOP"). Kirmizi tabela/arac lambasi beyaz yazi icermez.
     */
    private fun verifyStopSign(frame: Bitmap, t: Track) {
        val r = clamp(RectF(t.state).apply { inset(width() * 0.12f, height() * 0.12f) }, frame.width, frame.height) ?: return
        val w = r.width(); val h = r.height()
        if (w < 8 || h < 8) return
        val px = IntArray(w * h)
        frame.getPixels(px, 0, w, r.left, r.top, w, h)
        var red = 0; var white = 0; var n = 0
        val step = ((w * h) / 800).coerceAtLeast(1)
        var i = 0
        while (i < px.size) {
            val p = px[i]; i += step; n++
            val rr = (p shr 16) and 0xFF; val gg = (p shr 8) and 0xFF; val bb = p and 0xFF
            if (rr > 90 && rr > gg * 1.8f && rr > bb * 1.6f) red++
            else if (minOf(rr, gg, bb) > 165 && maxOf(rr, gg, bb) - minOf(rr, gg, bb) < 40) white++
        }
        val ok = red >= n * 0.35f && white >= n * 0.03f
        // Tek karelik bulaniklik isareti sondurmesin: hata sayaci yavas duser.
        t.verifyHits = if (ok) minOf(t.verifyHits + 1, 6) else maxOf(t.verifyHits - 2, 0)
        if (t.verifyHits >= 3) t.colorName = "STOP" else if (t.verifyHits == 0) t.colorName = null
    }

    /**
     * Trafik isigi durumu: kutudaki parlak ve doygun pikseller tona gore
     * sayilir (kirmizi/sari/yesil); en az 3 kare ust uste ayni sonuc oylanir.
     */
    private fun lightState(frame: Bitmap, t: Track) {
        val r = clamp(t.state, frame.width, frame.height) ?: return
        val w = r.width(); val h = r.height()
        if (w < 4 || h < 8) return
        val px = IntArray(w * h)
        frame.getPixels(px, 0, w, r.left, r.top, w, h)
        var red = 0; var yel = 0; var grn = 0
        val step = ((w * h) / 1500).coerceAtLeast(1)
        var i = 0
        while (i < px.size) {
            val p = px[i]; i += step
            val rr = (p shr 16) and 0xFF; val gg = (p shr 8) and 0xFF; val bb = p and 0xFF
            val mx = maxOf(rr, gg, bb); val mn = minOf(rr, gg, bb)
            if (mx < 150 || mx - mn < 60) continue
            when {
                rr >= gg && rr >= bb -> if (gg > rr * 0.62f) yel++ else red++
                gg >= rr && gg >= bb -> if (rr > gg * 0.75f) yel++ else grn++
                else -> if (gg > rr * 1.2f) grn++ // mavi-yesil LED
            }
        }
        val best = maxOf(red, yel, grn)
        if (best < 3) return
        val key = when (best) { red -> "RED"; grn -> "GREEN"; else -> "YELLOW" }
        t.colorVotes.keys.retainAll(setOf(key)) // degisince eski oylar silinir
        t.colorVotes[key] = (t.colorVotes[key] ?: 0f) + 1f
        if ((t.colorVotes[key] ?: 0f) >= 2f) t.colorName = key
    }

    private fun enrich(frame: Bitmap, tracks: List<Track>, now: Long) {
        if (destroyed) return
        // Plaka okumasi pahali (dedektor + OCR); tur basina en fazla 2 arac,
        // toplam sure butcesi asilinca kalanlar sonraki tura kalir.
        var plateBudget = 2
        val deadline = SystemClock.elapsedRealtime() + ENRICH_BUDGET_MS
        for (t in tracks.sortedByDescending { it.area }) {
            val rect = clamp(t.state, frame.width, frame.height) ?: continue
            if (rect.width() < 24 || rect.height() < 24) continue

            updateBestCrop(frame, rect, t)

            if (plateBudget <= 0 || SystemClock.elapsedRealtime() > deadline) continue
            // Kesinlesme: en iyi okuma 3 oy ve rakibinden en az 2 fazla.
            val sorted = t.plateVotes.values.sortedDescending()
            val settled = (sorted.getOrNull(0) ?: 0) >= 3 && (sorted.getOrNull(0) ?: 0) - (sorted.getOrNull(1) ?: 0) >= 2
            if (settled || now - t.lastPlateAt < 500) continue
            if (rect.width() < frame.width.coerceAtMost(frame.height) * 0.12f) continue
            t.lastPlateAt = now
            t.plateAttempts++
            plateBudget--
            readPlate(frame, rect, t, deadline)
        }
    }

    /** Aracin en buyuk/net kirpintisini kucuk resim (son okumalar) icin saklar. */
    private fun updateBestCrop(frame: Bitmap, rect: Rect, t: Track) {
        val score = rect.width().toFloat() * rect.height() * sharpness(frame, rect)
        if (score <= t.bestScore * 1.15f) return
        val crop = runCatching {
            Bitmap.createBitmap(frame, rect.left, rect.top, rect.width(), rect.height())
        }.getOrNull() ?: return
        t.bestCrop?.recycle()
        t.bestCrop = crop
        t.bestScore = score
        t.bestAt = SystemClock.elapsedRealtime()
        if (crop.width >= 120 && t.bestScore > t.thumbScore * 1.4f) {
            runCatching { Bitmap.createScaledBitmap(crop, 160, 100, true) }.getOrNull()?.let {
                t.thumb?.recycle()
                t.thumb = it
                t.thumbScore = t.bestScore
            }
        }
    }

    private fun sharpness(frame: Bitmap, rect: Rect): Float {
        var sum = 0f
        for (r in 0 until 16) {
            val y = (rect.top + rect.height() * r / 16).coerceIn(0, frame.height - 1)
            var prev = -1
            for (c in 0 until 16) {
                val x = (rect.left + rect.width() * c / 16).coerceIn(0, frame.width - 1)
                val px = frame.getPixel(x, y)
                val lum = (Color.red(px) * 77 + Color.green(px) * 150 + Color.blue(px) * 29) shr 8
                if (prev >= 0) sum += kotlin.math.abs(lum - prev)
                prev = lum
            }
        }
        return sum / 256f
    }

    /**
     * Gosterilecek plaka: tek karakter farkli okumalar birbirini yarim oyla
     * destekler (OCR 0/O, 8/B karistirmasi). En az 2 tutarli okuma olmadan
     * plaka yazilmaz; tek hatali okuma ekrana hic cikmaz.
     */
    private fun bestPlate(votes: Map<String, Int>): String? {
        fun near(a: String, b: String) = a.length == b.length && a.indices.count { a[it] != b[it] } == 1
        val scored = votes.keys.map { k ->
            k to votes[k]!! + 0.5f * votes.entries.filter { near(it.key, k) }.sumOf { it.value }
        }
        val best = scored.maxWithOrNull(compareBy<Pair<String, Float>> { it.second }.thenBy { votes[it.first]!! }) ?: return null
        return if (best.second >= 2f) best.first else null
    }

    /**
     * Aracin alt %70'inde plaka aranir (plaka on/arka tamponda), en iyi iki aday
     * paylanip OCR'a verilir. Okunan her gecerli plaka oylanir; ekranda en cok
     * oyu alan gosterilir, boylece tek hatali okuma kalici olmaz.
     */
    private fun readPlate(frame: Bitmap, car: Rect, t: Track, deadline: Long) {
        val det = plateDetector ?: return
        val reader = ocr ?: return
        val top = car.top + (car.height() * 0.30f).toInt()
        val region = Rect(car.left, top, car.right, car.bottom)
        if (region.height() < 16) return
        val crop = runCatching {
            Bitmap.createBitmap(frame, region.left, region.top, region.width(), region.height())
        }.getOrNull() ?: return
        val found = try { det.detect(crop) } finally { crop.recycle() }
        for (p in found.sortedByDescending { it.score }.take(2)) {
            if (SystemClock.elapsedRealtime() > deadline) return
            val b = RectF(p.box).apply { offset(region.left.toFloat(), region.top.toFloat()) }
            if (b.width() < 20f) continue
            // Yan yana araclarda komsunun plakasi okunmasin: plaka bu aracin ortasinda olmali.
            if (kotlin.math.abs(b.centerX() - car.exactCenterX()) > car.width() * 0.30f) continue
            val padX = b.width() * 0.08f
            val padY = b.height() * 0.20f
            b.inset(-padX, -padY)
            val pr = clamp(b, frame.width, frame.height) ?: continue
            val pc = runCatching {
                Bitmap.createBitmap(frame, pr.left, pr.top, pr.width(), pr.height())
            }.getOrNull() ?: continue
            val read = try { reader.read(pc, deadline) } finally { pc.recycle() }
            Log.d(TAG, "PLATE score=${"%.2f".format(p.score)} ${pr.width()}x${pr.height()} read=$read")
            if (read != null) {
                t.plateVotes[read] = (t.plateVotes[read] ?: 0) + 1
                t.plate = bestPlate(t.plateVotes)
                return
            }
        }
    }

    /**
     * Mesafe: focalPx * gercekGenislik / kutuGenisligi. Yandan gorunen aracin
     * kutusu uzunlugudur (~4,4 m), on/arkadan genisligi (~1,8 m).
     */
    private fun distanceMeters(boxW: Float, boxH: Float, focalPx: Float, zoom: Float): Float {
        if (boxW <= 4f || focalPx <= 0f) return 0f
        val ar = boxW / boxH.coerceAtLeast(1f)
        val realWidth = if (ar > 2.2f) 4.4f else 1.8f
        return (focalPx * zoom.coerceAtLeast(1f) * realWidth / boxW).coerceIn(0f, 250f)
    }

    private fun clamp(b: RectF, w: Int, h: Int): Rect? {
        val l = b.left.toInt().coerceIn(0, w - 1)
        val t = b.top.toInt().coerceIn(0, h - 1)
        val r = b.right.toInt().coerceIn(l + 1, w)
        val bo = b.bottom.toInt().coerceIn(t + 1, h)
        if (r - l < 16 || bo - t < 8) return null
        return Rect(l, t, r, bo)
    }

    private fun applyZoom(target: Float) {
        val cam = camera ?: return
        val r = target.coerceIn(minZoom, maxZoom)
        if (kotlin.math.abs(r - zoomRatio) < 0.001f) return
        zoomRatio = r
        zoomQuietUntil = SystemClock.elapsedRealtime() + 1500 // zoom kutulari buyutur: uyari yok
        runCatching { cam.cameraControl.setZoomRatio(r) }
        controls.setZoom("%.1fx".format(r))
    }

    /**
     * Kayit CameraX VideoCapture ile: donanim kodlayici, HUD GPU'da cizilir.
     * Kalite cihazin destekledigine gore 1080p -> 720p -> 480p secilir.
     */
    private fun startRecording() {
        if (recording) return
        val vc = videoCapture ?: run { toast(getString(R.string.toast_rec_failed)); return }
        val file = File(cacheDir, "traffic_${System.currentTimeMillis()}.mp4")
        try {
            recordFile = file
            recordStart = SystemClock.elapsedRealtime()
            recording = true
            val pending = vc.output.prepareRecording(this, FileOutputOptions.Builder(file).build())
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                pending.withAudioEnabled()
            }
            activeRecording = pending
                .start(ContextCompat.getMainExecutor(this)) { e ->
                    if (e is VideoRecordEvent.Finalize) onRecordFinalized(e, file)
                }
            controls.setRecording(true)
            controls.setSaveReady(true)
            toast(getString(R.string.toast_rec_started))
        } catch (t: Throwable) {
            Log.e(TAG, "start", t)
            recording = false
            activeRecording = null
            toast(getString(R.string.toast_rec_failed) + ": ${t.message}")
        }
    }

    private fun stopRecording() {
        if (!recording) return
        recording = false
        controls.setRecording(false)
        activeRecording?.stop()
        activeRecording = null
    }

    private fun onRecordFinalized(e: VideoRecordEvent.Finalize, f: File) {
        val info = runCatching {
            android.media.MediaMetadataRetriever().use { m ->
                m.setDataSource(f.path)
                "${m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)}x" +
                    "${m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)} " +
                    "audio=${m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)} " +
                    "br=${m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE)}"
            }
        }.getOrDefault("?")
        Log.d(TAG, "record done err=${e.error} ${e.recordingStats.recordedDurationNanos / 1_000_000}ms ${f.length()}B $info")
        if (recording) { recording = false; controls.setRecording(false) }
        if (f.exists() && f.length() > 1024) {
            // Kaydedilmemis onceki kayit onbellekte birikmesin.
            lastFile?.takeIf { it != f }?.delete()
            lastFile = f
            if (saveAfterStop) { saveAfterStop = false; saveToGallery(); return }
            controls.setSaveReady(true)
            toast(getString(R.string.toast_rec_done))
        } else {
            saveAfterStop = false
            controls.setSaveReady(lastFile != null)
            toast(getString(R.string.toast_rec_empty))
        }
    }

    /**
     * Onceki oturumdan kaydedilmemis kayit: en yenisi KAYDET'e baglanir,
     * eskiler silinir (uygulama kapaninca kayit kaybolmasin, onbellek dolmasin).
     */
    private fun restoreUnsavedRecording() {
        val old = cacheDir.listFiles { f -> f.name.startsWith("traffic_") && f.name.endsWith(".mp4") }
            ?.sortedByDescending { it.lastModified() } ?: return
        old.drop(1).forEach { it.delete() }
        val newest = old.firstOrNull() ?: return
        if (newest.length() > 1024) {
            lastFile = newest
            controls.setSaveReady(true)
        } else newest.delete()
    }

    private fun saveToGallery() {
        if (recording) { // eski dosyayi degil, suan cekilen kaydi kaydet
            saveAfterStop = true
            controls.setSaveReady(false)
            stopRecording()
            return
        }
        val f = lastFile ?: return
        controls.setSaveReady(false) // cift dokunus iki kopya kaydetmesin
        Thread {
            val uri = GallerySaver.save(this, f)
            if (uri != null) {
                runCatching { f.delete() }
                if (lastFile === f) lastFile = null
            }
            runOnUiThread {
                if (uri != null) {
                    controls.flashSaved()
                    toast(getString(R.string.toast_saved) + " // Movies/TrafficAI")
                } else {
                    controls.setSaveReady(lastFile != null)
                    toast(getString(R.string.toast_save_failed))
                }
            }
        }.start()
    }

    private fun elapsedMs(): Long =
        if (recording && recordStart > 0L) SystemClock.elapsedRealtime() - recordStart else 0L

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onStop() {
        // Arka planda kamera kapaninca kayit yarim kaliyordu: duzgun bitir (dosya KAYDET'e baglanir).
        stopRecording()
        super.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        destroyed = true
        recording = false
        Choreographer.getInstance().removeFrameCallback(vsync)
        runCatching { activeRecording?.stop() }
        activeRecording = null
        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null
        camera = null
        // ONNX oturumlari thread'ler bitmeden kapatilirsa native cokme oluyordu.
        cameraExecutor.shutdown()
        enrichExecutor.shutdown()
        runCatching { cameraExecutor.awaitTermination(1000, TimeUnit.MILLISECONDS) }
        runCatching { enrichExecutor.awaitTermination(1500, TimeUnit.MILLISECONDS) }
        tracker.clear()
        objTracker.clear()
        detBuf?.recycle(); detBuf = null
        runCatching { overlayEffect?.close() }
        overlayEffect = null
        effectThread.quitSafely()
        enrichBuf?.recycle(); enrichBuf = null
        runCatching { vehicleDetector?.close() }
        runCatching { plateDetector?.close() }
        runCatching { ocr?.close() }
        vehicleDetector = null
        plateDetector = null
        ocr = null
    }

    companion object {
        private const val TAG = "TrafficAI"
        private const val ENRICH_BUDGET_MS = 1200L
        private val VEHICLE = setOf(2, 5, 7)
        /** Arka plan ortalama parlaklik farki (0-255): bu esigin ustu "biz hareketliyiz". */
        private const val EGO_G = 32
        /** Tespit girisinin uzun kenari (dinamik model, 32'nin kati). */
        private const val DET_LONG = 448
        private const val EGO_ON = 3.0f
        private const val EGO_OFF = 2.2f
    }
}
