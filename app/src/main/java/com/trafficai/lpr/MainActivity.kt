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
import com.trafficai.lpr.ml.PlateRules
import com.trafficai.lpr.ml.YoloDetector
import com.trafficai.lpr.track.CameraShake
import com.trafficai.lpr.track.Track
import com.trafficai.lpr.track.MotionRules
import com.trafficai.lpr.track.VehicleTracker
import com.trafficai.lpr.ui.ControlsView
import com.trafficai.lpr.ui.HudRenderer
import com.trafficai.lpr.ui.HudStats
import com.trafficai.lpr.ui.OverlayView
import com.trafficai.lpr.util.Country
import com.trafficai.lpr.util.Framing
import com.trafficai.lpr.util.GallerySaver
import com.trafficai.lpr.util.LocaleHelper
import com.trafficai.lpr.util.PlateLogger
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

    /** Analysis + vehicle detection (same thread: CameraX converts only the frame to be processed to RGBA). */
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val enrichExecutor = Executors.newSingleThreadExecutor()
    /** The video HUD (OverlayEffect) is drawn onto the GPU canvas on this thread. */
    private val effectThread = HandlerThread("hud-video").apply { start() }
    private var overlayEffect: OverlayEffect? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    /** Sensor->buffer transform of the last analysis frame; maps boxes into the video. */
    private val boxMatrix = Matrix()
    private val uprightMatrix = Matrix()
    private val canvasMatrix = Matrix()
    private val tmpRect = RectF()
    @Volatile private var enrichBusy = false
    @Volatile private var lastEnrichAt = 0L

    // Keep up with fast vehicles: trust the measurement more, the box approaches the prediction faster.
    private val tracker = VehicleTracker(posGain = 0.9f, sizeGain = 0.45f, displayTau = 40f, clock = ::nowMs)
    /** Pedestrian, bicycle, motorcycle, traffic light: separate tracking per class. */
    // Pedestrians/motorcycles change direction quickly: trust the measurement more so the box does not lag.
    private val objTracker = VehicleTracker(strictClass = true, posGain = 0.95f, sizeGain = 0.8f, displayTau = 30f, maxDrawn = 24, clock = ::nowMs)
    private val videoRenderer: HudRenderer by lazy { HudRenderer(this) }

    @Volatile private var vehicleDetector: YoloDetector? = null
    @Volatile private var plateDetector: YoloDetector? = null
    @Volatile private var ocr: PlateOcr? = null
    private val plateLogger by lazy { PlateLogger(applicationContext) }
    /** Test: --ez platelog true writes plates from the selftest video too. */
    private val logPlatesInTest by lazy { intent?.getBooleanExtra("platelog", false) == true }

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
    private var saveAfterStop = false // SAVE while recording: stop first, then save this recording when it is finalized
    @Volatile private var recordStart = 0L
    @Volatile private var fpsEma = 0f
    private var lastCaptureNs = 0L
    private var detFpsEma = 0f
    private var lastDetAt = 0L
    private var frameCount = 0
    private var pendingSelfTest = false

    /** Boxes advance on vsync: motion stays smooth even though detection runs at 10-15 fps. */
    private var lastVsyncNs = 0L
    private val vsync = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (destroyed) return
            val dt = if (lastVsyncNs == 0L) 16f else (frameTimeNanos - lastVsyncNs) / 1_000_000f
            lastVsyncNs = frameTimeNanos
            sampleShake(frameTimeNanos)
            tracker.advance(dt)
            objTracker.advance(dt)
            overlayView.submit(tracker.snapshot(), objTracker.snapshot(), stats, recording, elapsedMs(), frameW, frameH)
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    // Hand shake: a small preview frame every camera frame; boxes move with the image between detections.
    private val shake = CameraShake()
    private var shakeBuf: Bitmap? = null
    private var lastShakeNs = 0L
    private val shakeMatrix = Matrix()
    /** tracker.cam() when the detection frame was grabbed. */
    @Volatile private var grabCam: FloatArray? = null

    /**
     * Smoothed horizontal image flow (frame widths/s, ~0.5 s EMA). While driving it is the turn rate
     * (turning right: the scene slides left, < 0); hand shake averages out.
     */
    @Volatile private var yawFlow = 0f

    private fun updateYaw(dxFrame: Float, dtMs: Float) {
        if (frameW == 0 || dtMs <= 0f) return
        val f = dxFrame / frameW / (dtMs / 1000f)
        yawFlow += (f - yawFlow) * (dtMs / (dtMs + 500f))
    }

    /**
     * Horizontal center (0..1) of the lane ahead. On a circular path the point reached in T s is
     * seen at half the heading change: offset = flow * T / 2, T = 1.5 s (collision warning horizon).
     * ponytail: no lane model; straight 0.5 when we are not moving.
     */
    private fun laneCenter(): Float = if (!egoMoving) 0.5f else (0.5f - 0.75f * yawFlow).coerceIn(0.3f, 0.7f)

    private fun sampleShake(frameTimeNanos: Long) {
        if (testing || camera == null || frameW == 0 || frameTimeNanos - lastShakeNs < 28_000_000L) return
        val dtMs = if (lastShakeNs == 0L) 0f else ((frameTimeNanos - lastShakeNs) / 1_000_000f).coerceAtMost(200f)
        lastShakeNs = frameTimeNanos
        val tv = previewView.getChildAt(0) as? android.view.TextureView ?: return
        if (!tv.isAvailable || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) { shake.reset(); return }
        val r = window.decorView.display?.rotation ?: 0
        val portrait = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        val b = if (portrait == (r % 2 == 0)) ensure(shakeBuf, 72, 128) else ensure(shakeBuf, 128, 72)
        if (b !== shakeBuf) { shakeBuf = b; shake.reset() }
        try { tv.getBitmap(b) } catch (t: Throwable) { return }
        val d = shake.update(b)
        // Texture (natural orientation) -> detection frame: same rotation as grabPreview, then scale.
        shakeMatrix.setRotate(-r * 90f)
        shakeMatrix.mapVectors(d)
        val k = maxOf(frameW, frameH) / 128f
        updateYaw(d[0] * k, dtMs)
        if (d[0] == 0f && d[1] == 0f) return
        tracker.shift(d[0] * k, d[1] * k)
        objTracker.shift(d[0] * k, d[1] * k)
    }

    // ---------- GPS: own speed (HUD + MOVING / STOPPED) ----------
    private val locationManager by lazy { getSystemService(LOCATION_SERVICE) as android.location.LocationManager }
    @Volatile private var gpsOn = false
    @Volatile private var gpsSpeed = Float.NaN
    @Volatile private var gpsAt = 0L
    @Volatile private var gpsAccel = 0f
    private var lastFix: android.location.Location? = null
    /** GPS says we are driving (hysteresis, see MotionRules.EGO_GO / EGO_STOP). */
    private var gpsMoving = false
    /** Test: --ef gpsspeed <m/s> pretends the GPS reports this speed (selftest videos). */
    private val testGps by lazy { intent?.getFloatExtra("gpsspeed", -1f) ?: -1f }
    /** Test: --ei gpscut <s> -> the test GPS is lost after that many seconds (tunnel). */
    private val testGpsCut by lazy { (intent?.getIntExtra("gpscut", 0) ?: 0) * 1000L }
    private val startedAt = SystemClock.elapsedRealtime()
    /** Tunnel / lost GPS: speed estimated from the last fix (see MotionRules.deadReckon). */
    private var tunnelSpeed = Float.NaN
    private var gpsLostAt = 0L
    private var lastEgoAt = 0L
    @Volatile private var gpsEstimated = false
    /** Background (image) ego-motion estimate, kept apart from the GPS override. */
    private var imgEgo = false
    // Following distance (2-second rule), see MotionRules.headwayClose.
    private var headwayClose = false
    private var headwayCloseSince = 0L

    // ---------- Country (each launch, from the location; only the code is kept) ----------
    @Volatile private var country: String? = null
    private var countries: Map<String, List<IntArray>>? = null
    private var locationGate: android.app.AlertDialog? = null

    // All four methods overridden: before Android 11 they have no default and the system calls them.
    private val gpsListener = object : android.location.LocationListener {
        override fun onLocationChanged(loc: android.location.Location) = onLocation(loc)
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    private val gpsPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true) setGps(true)
            else toast(getString(R.string.toast_gps_denied))
        }

    private fun hasFineLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun toggleGps() {
        when {
            gpsOn -> setGps(false)
            hasFineLocation() -> setGps(true)
            // Android 12+: fine and coarse are asked together; speed needs fine (GPS).
            else -> gpsPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    private fun setGps(on: Boolean) {
        gpsOn = on
        prefs.edit().putBoolean("gps", on).apply()
        controls.setGps(on)
        if (on) {
            startGps()
            toast(getString(if (locationManager.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER))
                R.string.toast_gps_on else R.string.toast_gps_disabled))
        } else {
            stopGps()
            toast(getString(R.string.toast_gps_off))
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun startGps() {
        if (!gpsOn || !hasFineLocation()) return
        // GPS only (no network location): works offline, the app has no internet permission.
        // Raw GPS, not the fused provider: no extra smoothing lag. Interval 0 = as fast as the chip gives (1-10 Hz).
        runCatching {
            locationManager.requestLocationUpdates(
                android.location.LocationManager.GPS_PROVIDER, 0L, 0f, gpsListener, android.os.Looper.getMainLooper()
            )
        }.onFailure { Log.w(TAG, "gps", it) }
        // Indoors the GPS may never get a fix: the phone's own network location (on the phone, the app still
        // has no internet) at least tells "standing still" instead of searching forever. Used only without GPS fixes.
        runCatching {
            if (locationManager.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER))
                locationManager.requestLocationUpdates(
                    android.location.LocationManager.NETWORK_PROVIDER, 1000L, 0f, gpsListener, android.os.Looper.getMainLooper()
                )
        }
    }

    private fun stopGps() {
        runCatching { locationManager.removeUpdates(gpsListener) }
        gpsSpeed = Float.NaN
        lastFix = null
    }

    private var lastGpsFixAt = 0L

    private fun onLocation(loc: android.location.Location) {
        val isGps = loc.provider == android.location.LocationManager.GPS_PROVIDER
        if (isGps) lastGpsFixAt = SystemClock.elapsedRealtime()
        else if (SystemClock.elapsedRealtime() - lastGpsFixAt < 5000L) return // GPS is working: network fixes are worse
        val prev = lastFix
        lastFix = loc
        val v = when {
            // Doppler speed (accurate to ~0.1-0.5 m/s outdoors); skipped when the chip itself says it is poor,
            // 0 unless it is above twice its own uncertainty (~95%): indoors the chip reported 2.8 ± 1.9 m/s at rest.
            loc.hasSpeed() && !(loc.hasSpeedAccuracy() && loc.speedAccuracyMetersPerSecond > 3f) ->
                if (loc.hasSpeedAccuracy() && loc.speed < 2f * loc.speedAccuracyMetersPerSecond) 0f else loc.speed
            // No Doppler speed: from two fixes. A jump within their combined uncertainty is not motion
            // (indoors the position wanders 20 m: that read as 3-5 km/h at home).
            prev != null && loc.time > prev.time && loc.accuracy < 25f -> {
                val d = prev.distanceTo(loc)
                if (d <= loc.accuracy + prev.accuracy) 0f else d / ((loc.time - prev.time) / 1000f)
            }
            // A fix without a usable speed (indoors, network location): standing still if the image says so,
            // otherwise unknown (it used to stay on GPS SEARCHING for good).
            !imgEgo -> 0f
            else -> return
        }
        // Time of the fix itself (not of its arrival), so its age can be made up for in gpsSpeedMs.
        val at = loc.elapsedRealtimeNanos / 1_000_000L
        // Lag make-up only from good fixes: a noisy speed would be amplified.
        val good = loc.hasSpeedAccuracy() && loc.speedAccuracyMetersPerSecond < 1f
        gpsAccel = if (good) MotionRules.accel(gpsAccel, gpsSpeed, v, (at - gpsAt) / 1000f) else 0f
        gpsSpeed = v
        gpsAt = at
        // Speed and accuracy only, never the position.
        Log.d(TAG, "GPSFIX v=%.2f doppler=%s sAcc=%.2f acc=%.0f a=%.2f".format(v, loc.hasSpeed(), if (loc.hasSpeedAccuracy()) loc.speedAccuracyMetersPerSecond else -1f, loc.accuracy, gpsAccel))
    }

    /**
     * Own speed (m/s); NaN when the GPS is off or has had no fix for 2 min. When the fix is lost
     * (tunnel) the speed is estimated from the last one and the image motion ([gpsEstimated]).
     */
    private fun gpsSpeedMs(imageMoving: Boolean): Float {
        val now = SystemClock.elapsedRealtime()
        val dt = if (lastEgoAt == 0L) 0f else (now - lastEgoAt) / 1000f
        lastEgoAt = now
        val fresh = when {
            testGps >= 0f -> if (testGpsCut > 0 && now - startedAt > testGpsCut) Float.NaN else testGps
            // Standing still the phone may send fixes rarely (or none): 0 holds up to 10 min (driving, fixes come every second).
            gpsOn && now - gpsAt < (if (gpsSpeed < 1f) 600_000L else 3000L) ->
                MotionRules.speedNow(gpsSpeed, gpsAccel, (now - gpsAt) / 1000f)
            else -> Float.NaN
        }
        if (!fresh.isNaN()) {
            tunnelSpeed = fresh; gpsLostAt = 0L; gpsEstimated = false
            return fresh
        }
        if ((gpsOn || testGps >= 0f) && !tunnelSpeed.isNaN()) {
            if (gpsLostAt == 0L) gpsLostAt = now
            if (now - gpsLostAt < 120_000L) {
                tunnelSpeed = MotionRules.deadReckon(tunnelSpeed, imageMoving, dt)
                gpsEstimated = true
                return tunnelSpeed
            }
        }
        tunnelSpeed = Float.NaN; gpsEstimated = false
        return Float.NaN
    }

    private fun hasLocation() = hasFineLocation() ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Location is required: without it the app does not open (country settings, speed). */
    private fun showLocationGate() {
        waitingForLocation = true
        if (locationGate?.isShowing == true) return
        // Asked and refused for good: only the app settings can grant it now.
        val settings = !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) && askedLocation
        locationGate = android.app.AlertDialog.Builder(this)
            .setTitle(R.string.loc_gate_title)
            .setMessage(R.string.loc_gate_text)
            .setCancelable(false)
            .setPositiveButton(if (settings) R.string.loc_gate_settings else R.string.loc_gate_allow) { _, _ ->
                locationGate = null
                if (settings) startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", packageName, null)))
                else requestPermissions()
            }
            .setNegativeButton(R.string.loc_gate_exit) { _, _ -> finish() }
            .show()
    }
    private var askedLocation = false
    /** The location gate is up (or the user went to the settings from it). */
    private var waitingForLocation = false
    /** One-shot listener for the country (removed on its first fix or in onStop). */
    private var countryListener: android.location.LocationListener? = null
    private var permissionsDone = false

    override fun onResume() {
        super.onResume()
        // Back from the settings: with the permission go on, without it the gate comes back
        // (it used to stay on an empty screen).
        if (!permissionsDone && waitingForLocation) {
            if (hasLocation()) {
                locationGate?.dismiss(); locationGate = null
                waitingForLocation = false
                requestPermissions()
            } else showLocationGate()
        }
    }

    /** Camera and location granted: models, country, GPS. */
    private fun startAfterPermissions() {
        if (permissionsDone) return
        permissionsDone = true
        loadModels()
        detectCountry()
        if (!gpsOn && hasFineLocation() && prefs.getBoolean("gps", true)) { gpsOn = true; controls.setGps(true) }
        startGps()
    }

    /**
     * Each launch the old country is deleted and found again (the user may have crossed a border):
     * SIM / network country until a location arrives, then the country from the location (offline lookup).
     */
    private fun detectCountry() {
        prefs.edit().remove("country").apply()
        applyCountry(simCountry(), fromLocation = false)
        Thread {
            countries = countries ?: runCatching { Country.parse(assets.open("countries.json").bufferedReader().use { it.readText() }) }
                .onFailure { Log.w(TAG, "countries", it) }.getOrNull()
            val last = lastKnownLocation()
            if (last != null && System.currentTimeMillis() - last.time < 30 * 60_000L) resolveCountry(last)
            else runOnUiThread { requestOneLocation() }
        }.start()
    }

    private fun simCountry(): String? {
        val tm = getSystemService(TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
        val c = tm?.networkCountryIso?.takeIf { it.length == 2 } ?: tm?.simCountryIso?.takeIf { it.length == 2 }
        return c?.uppercase(java.util.Locale.ROOT)
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun lastKnownLocation(): android.location.Location? = runCatching {
        locationManager.getProviders(true).mapNotNull { locationManager.getLastKnownLocation(it) }.maxByOrNull { it.time }
    }.getOrNull()

    /** One location from the network (fast) or the GPS, whichever comes first. */
    @android.annotation.SuppressLint("MissingPermission")
    private fun requestOneLocation() {
        val once = object : android.location.LocationListener {
            override fun onLocationChanged(loc: android.location.Location) {
                runCatching { locationManager.removeUpdates(this) }
                countryListener = null
                Thread { resolveCountry(loc) }.start()
            }
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        countryListener = once
        for (p in listOf(android.location.LocationManager.NETWORK_PROVIDER, android.location.LocationManager.GPS_PROVIDER)) {
            runCatching {
                if (locationManager.isProviderEnabled(p)) locationManager.requestLocationUpdates(p, 0L, 0f, once, android.os.Looper.getMainLooper())
            }
        }
    }

    private fun resolveCountry(loc: android.location.Location) {
        val map = countries ?: return
        val code = Country.find(map, loc.latitude, loc.longitude) ?: return
        prefs.edit().putString("country", code).apply()
        Log.d(TAG, "COUNTRY $code") // the code only, never the position
        runOnUiThread { applyCountry(code, fromLocation = true) }
    }

    /** Per-country settings: plate rules, speed unit, default language. */
    private fun applyCountry(found: String?, fromLocation: Boolean) {
        if (isFinishing || isDestroyed) return
        if (found != null) autoCountry = found
        // Picked by hand (country button) wins until the app is closed; test: --es testcountry DE.
        val code = intent?.getStringExtra("testcountry") ?: manualCountry ?: found
        country = code
        PlateRules.country = code
        controls.setCountry(code, manualCountry != null)
        // The language follows the country only from a real location (not the SIM), only while the user
        // has not picked one, at most once per process (no recreate loop) and never while recording.
        if (fromLocation && !LocaleHelper.picked(this) && !langFromCountryDone && !recording) {
            langFromCountryDone = true
            val want = Country.lang(found)
            LocaleHelper.setAuto(this, want)
            if (want != resources.configuration.locales[0].language) runCatching { recreate() }
        }
    }

    /**
     * Saved plates, newest first: photo, plate, time (and the recording time if one was running), with where they
     * are kept on top. Read on a background thread; photos as small thumbnails (little memory).
     */
    private fun showPlates() {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        Thread {
            val rows = runCatching { PlateLogger.recent(this) }.getOrDefault(emptyList())
            val thumbs = rows.take(60).map { PlateLogger.thumbnail(this, it.photo, dp(64), dp(40)) }
            runOnUiThread {
                if (isFinishing || isDestroyed) { thumbs.forEach { it?.recycle() }; return@runOnUiThread }
                val list = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
                val where = TextView(this).apply {
                    text = getString(R.string.plates_where, rows.size)
                    setTextColor(0x99FFFFFF.toInt()); textSize = 12f
                    setPadding(0, 0, 0, dp(8))
                }
                list.addView(where)
                if (rows.isEmpty()) list.addView(TextView(this).apply {
                    text = getString(R.string.plates_empty); setTextColor(0x80FFFFFF.toInt()); textSize = 13f
                    setPadding(0, dp(16), 0, dp(16))
                })
                rows.forEachIndexed { i, r ->
                    val row = android.widget.LinearLayout(this).apply {
                        orientation = android.widget.LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        setPadding(0, dp(6), 0, dp(6))
                    }
                    row.addView(android.widget.ImageView(this).apply {
                        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                        setBackgroundColor(0xFF2A2A2C.toInt())
                        thumbs.getOrNull(i)?.let { setImageBitmap(it) }
                    }, android.widget.LinearLayout.LayoutParams(dp(64), dp(40)).also { it.marginEnd = dp(12) })
                    val tx = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
                    tx.addView(TextView(this).apply {
                        text = r.plate; setTextColor(0xFFFFFFFF.toInt()); textSize = 17f
                        typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
                    })
                    // "2026-12-10 18:53:31" -> "10.12 18:53:31"
                    val t = r.time.split(' ', '-').let { if (it.size == 4) "${it[2]}.${it[1]} ${it[3]}" else r.time }
                    tx.addView(TextView(this).apply {
                        text = if (r.offset.isEmpty()) t else "$t · ${getString(R.string.plates_rec, r.offset)}"
                        setTextColor(0x99FFFFFF.toInt()); textSize = 12f
                    })
                    row.addView(tx)
                    list.addView(row)
                }
                val scroll = android.widget.ScrollView(this).apply {
                    setPadding(dp(20), dp(8), dp(20), 0)
                    addView(list)
                }
                android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(R.string.plates_title)
                    .setView(scroll)
                    .setPositiveButton(R.string.about_close, null)
                    // The thumbnails are only needed while the list is open.
                    .setOnDismissListener { thumbs.forEach { it?.recycle() } }
                    .show()
            }
        }.start()
    }

    /** Language button: the app languages by their own names; picking one rebuilds the screen. */
    private fun showLanguagePicker() {
        val codes = LocaleHelper.LANGS.keys.toList()
        val cur = codes.indexOf(LocaleHelper.current(this))
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.lang_title)
            .setSingleChoiceItems(LocaleHelper.LANGS.values.toTypedArray(), cur) { d, i ->
                d.dismiss()
                if (i == cur || recording || isFinishing || isDestroyed) return@setSingleChoiceItems
                langSwitchAt = SystemClock.elapsedRealtime()
                LocaleHelper.set(this, codes[i])
                runCatching { recreate() }
            }
            .show()
    }

    /** Country button: the location's country (automatic) or any country by hand, for this run of the app. */
    private fun showCountryPicker() {
        val loc = resources.configuration.locales[0]
        fun name(c: String) = java.util.Locale.Builder().setRegion(c).build().getDisplayCountry(loc).ifEmpty { c }
        fun label(c: String) = "${name(c)} · $c"
        // Only countries whose plates the app knows (Turkey + the European formats).
        val codes = (PlateRules.FORMATS.keys + "TR").sortedWith(compareBy(java.text.Collator.getInstance(loc)) { name(it) })
        val items = listOf(getString(R.string.country_auto, autoCountry?.let { label(it) } ?: "--")) + codes.map { label(it) }
        val checked = manualCountry?.let { codes.indexOf(it) + 1 } ?: 0
        val note = android.widget.TextView(this).apply {
            text = getString(R.string.country_note)
            setPadding(dp(22), dp(18), dp(22), dp(8))
            textSize = 13f
        }
        android.app.AlertDialog.Builder(this)
            .setCustomTitle(android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                addView(android.widget.TextView(this@MainActivity).apply {
                    text = getString(R.string.country_title); textSize = 18f
                    setPadding(dp(22), dp(18), dp(22), 0)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                })
                addView(note)
            })
            .setSingleChoiceItems(items.toTypedArray(), checked) { d, i ->
                manualCountry = if (i == 0) null else codes[i - 1]
                applyCountry(autoCountry, fromLocation = false)
                toast(getString(R.string.toast_country, country?.let { name(it) } ?: "--"))
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
            when {
                ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED -> {
                    toast(getString(R.string.toast_camera_required))
                    finish()
                }
                !hasLocation() -> showLocationGate()
                else -> startAfterPermissions()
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
        // GPS speed is on by default (location is required anyway); the GPS button turns it off.
        gpsOn = prefs.getBoolean("gps", true) && hasFineLocation()
        controls.setGps(gpsOn)
        restoreUnsavedRecording()
        plateLogger.startPruning() // plate records are deleted within 24 h
        // Test: --ez rectest true -> after 8 s, record for 5 s (log: "record done").
        if (intent?.getBooleanExtra("rectest", false) == true) {
            mainHandlerPost(8000) { startRecording() }
            mainHandlerPost(13000) { stopRecording() }
        }
        Choreographer.getInstance().postFrameCallback(vsync)
    }

    /**
     * With configChanges the activity is not recreated, so use case rotations
     * are updated by hand (otherwise the analysis frame stayed landscape in portrait).
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val rot = window.decorView.display?.rotation ?: android.view.Surface.ROTATION_0
        runCatching { previewUseCase?.targetRotation = rot }
        runCatching { videoCapture?.targetRotation = rot }
    }

    /** On-device check: `adb shell am start -n ... --ez selftest true [--es selftestimg path]`. */
    private fun runSelfTest() {
        Thread {
            try {
                val vid = intent?.getStringExtra("selftestvid")
                if (vid != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) { trackTest(vid); return@Thread }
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
                    Log.d(TAG, "SELFTEST parse " + cases.joinToString { "$it->${PlateRules.parse(it)}" })
                }
            } catch (t: Throwable) {
                Log.e(TAG, "SELFTEST fail", t)
            }
        }.start()
    }

    /**
     * End-to-end test on a video: the app's real detection/tracking/warning
     * flow (runDetection) on every 3rd frame, screen box advance on every frame.
     * Some frames are written with the HUD as /sdcard/Download/trk_*.jpg.
     */
    @Volatile private var testing = false
    /** Video time in tests (frame*33ms), real clock otherwise: keeps tracking speeds realistic. */
    @Volatile private var testClock = -1L
    private fun nowMs(): Long = if (testClock >= 0) testClock else SystemClock.elapsedRealtime()

    @androidx.annotation.RequiresApi(28) // getFrameAtIndex
    private fun trackTest(path: String) {
        testing = true
        // If an image is given, the same frame is processed 90 times (for emulators that cannot read video).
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
        // Smoothness metrics: jit = 2nd difference of the box center / width (jitter),
        // lag = gap between the screen box and the new measurement when a detection arrives / width (lagging behind).
        val hist = HashMap<Int, FloatArray>()
        var jitSum = 0.0; var jitN = 0; var lagSum = 0.0; var lagN = 0
        // rjit: jitter relative to the scene (box center minus camera shift): what the eye sees as a wobbling box.
        var rjitSum = 0.0
        val testShake = CameraShake()
        var pendingCam: FloatArray? = null
        val testCam = FloatArray(2)
        val lights = HashMap<String, Int>()
        // dump: HUD frames (every 2nd) under /sdcard/Download/gif/ (README GIFs).
        val dump = intent?.getBooleanExtra("dump", false) == true
        if (dump) java.io.File("/sdcard/Download/gif").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        // Realistic latency: the detection frame is taken, its result arrives ~2 frames (66 ms) later.
        var pending: Bitmap? = null
        var pendingAt = 0L
        testClock = 0L
        var last = 0L
        // noshake: the old behaviour (no camera-shift compensation), for A/B comparison.
        val noShake = intent?.getBooleanExtra("noshake", false) == true
        for (i in 0 until n) {
            testClock = i * 33L
            val f = still?.copy(Bitmap.Config.ARGB_8888, false) ?: mmr.getFrameAtIndex(i) ?: continue
            val bmp = f.copy(Bitmap.Config.ARGB_8888, true); f.recycle()
            val now = testClock
            frameW = bmp.width; frameH = bmp.height // updateYaw / laneCenter need the frame size
            val long = maxOf(bmp.width, bmp.height)
            val small = Bitmap.createScaledBitmap(bmp, bmp.width * 128 / long, bmp.height * 128 / long, true)
            val d = testShake.update(small); small.recycle()
            testCam[0] += d[0] * long / 128f; testCam[1] += d[1] * long / 128f
            updateYaw(d[0] * long / 128f, if (i == 0) 0f else 33f)
            if (!noShake) { tracker.shift(d[0] * long / 128f, d[1] * long / 128f); objTracker.shift(d[0] * long / 128f, d[1] * long / 128f) }
            tracker.advance((now - last).toFloat()); objTracker.advance((now - last).toFloat()); last = now
            if (i % 3 == 2) pending?.let {
                val before = tracker.snapshot().associate { t -> t.id to floatArrayOf(t.box.centerX(), t.box.centerY(), t.box.width()) }
                runDetection(it, pendingAt, if (noShake) null else pendingCam); it.recycle(); pending = null
                for (t in tracker.snapshot()) {
                    val b = before[t.id] ?: continue
                    if (t.missed != 0 || t.hits < 4) continue
                    // The measured frame was taken ~66 ms earlier: compare against the screen box prediction for that moment.
                    // State is in the grabbed frame's camera coordinates: move it to the current one (like the box).
                    val c = tracker.cam()
                    val sx = t.state.centerX() + c[0] - t.camX; val sy = t.state.centerY() + c[1] - t.camY
                    lagSum += Math.hypot((b[0] - sx).toDouble(), (b[1] - sy).toDouble()) / b[2]; lagN++
                }
            }
            if (i % 3 == 0) { pending?.recycle(); pending = bmp.copy(Bitmap.Config.ARGB_8888, false); pendingAt = now; pendingCam = tracker.cam() }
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
                val h = hist.getOrPut(t.id) { floatArrayOf(Float.NaN, 0f, Float.NaN, 0f, 0f, 0f, 0f, 0f) }
                val cx = t.box.centerX(); val cy = t.box.centerY()
                val c = testCam
                val rx = cx - c[0]; val ry = cy - c[1]
                if (!h[0].isNaN() && !h[2].isNaN() && t.hits >= 4) {
                    jitSum += Math.hypot((cx - 2 * h[0] + h[2]).toDouble(), (cy - 2 * h[1] + h[3]).toDouble()) / t.box.width(); jitN++
                    rjitSum += Math.hypot((rx - 2 * h[4] + h[6]).toDouble(), (ry - 2 * h[5] + h[7]).toDouble()) / t.box.width()
                }
                h[2] = h[0]; h[3] = h[1]; h[0] = cx; h[1] = cy
                h[6] = h[4]; h[7] = h[5]; h[4] = rx; h[5] = ry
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
        // Test: --ez prunetest true -> prune as if 24 h had passed (log PLATEPRUNE).
        if (intent?.getBooleanExtra("prunetest", false) == true) {
            Thread.sleep(1500) // let the plate log writes finish
            PlateLogger.prune(this, System.currentTimeMillis() + 24 * 3_600_000L)
        }
        Log.d(TAG, "TRACKTEST frames=$n vehIds=${ids.size} objIds=${objIds.mapValues { it.value.size }} " +
            "pedWarnFrames=$warnFrames fcwFrames=$fcwFrames animalFrames=$animalFrames stopFrames=$stopFrames lights=$lights " +
            "egoFrames=$egoFrames moving=$movLabels/$allLabels jit=${"%.2f".format(1000 * jitSum / maxOf(1, jitN))} rjit=${"%.2f".format(1000 * rjitSum / maxOf(1, jitN))} lag=${"%.1f".format(100 * lagSum / maxOf(1, lagN))} ego=$egoVals")
    }

    private fun buildUi() {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            // COMPATIBLE (TextureView): with configChanges, after a rotation the
            // SurfaceView preview stayed skewed/stretched in landscape.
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
        controls.onGps = { toggleGps() }
        controls.onCountry = { showCountryPicker() }
        controls.onPlates = { showPlates() }
        controls.onZoomOut = { applyZoom(zoomRatio - 0.5f) }
        controls.onZoomIn = { applyZoom(zoomRatio + 0.5f) }
        controls.onLang = lang@{
            // Repeated recreate() calls on fast consecutive taps crashed the app.
            val now = SystemClock.elapsedRealtime()
            // Changing the language while recording would rebuild the activity and cut the recording.
            if (isFinishing || isDestroyed || recording || now - langSwitchAt < 800L) return@lang
            showLanguagePicker()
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
        }.toMutableList()
        // Location is required (Android 12+ lets the user pick "approximate": enough for the country).
        if (!hasLocation()) {
            missing += Manifest.permission.ACCESS_FINE_LOCATION
            missing += Manifest.permission.ACCESS_COARSE_LOCATION
            askedLocation = true
        }
        if (missing.isEmpty()) startAfterPermissions() else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun loadModels() {
        Thread {
            try {
                // The camera opens while the models load; so the first frames are not wasted,
                // the detector comes first, then the camera.
                // INT8 models (tools/quantize_int8.py): ~4x faster than FP32.
                // 2 threads: on big.LITTLE SoCs 4 threads landed on the little
                // cores and got slower (48 ms vs 66 ms on the test device).
                vehicleDetector = YoloDetector(
                    // Dynamic-input model, input in the frame's aspect ratio (256x448 in portrait):
                    // ~1.4x the resolution of a 320x320 square for the same workload = detection farther away.
                    applicationContext, "yolov8n_int8.onnx", intent.getIntExtra("detsize", DET_LONG),
                    // Low threshold for motorcycles/bicycles; other classes are filtered in runDetection.
                    confThreshold = 0.20f, iouThreshold = 0.45f,
                    classFilter = setOf(0, 1, 2, 3, 5, 7, 9, 11, 15, 16, 17, 18, 19), maxDetections = 40,
                    threads = 2, ep = "cpu", rect = true
                )
                runOnUiThread { statusText.visibility = TextView.GONE; startCamera() }
                startDetectLoop()
                plateDetector = YoloDetector(
                    applicationContext, "plate_int8.onnx", 640,
                    // 1 thread: background plate reading should not fight detection for the big cores.
                    confThreshold = 0.10f, iouThreshold = 0.40f, maxDetections = 3, threads = 1, ep = "cpu"
                )
                ocr = PlateOcr(this)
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

    /** Focal length / sensor width; for distance estimation. */
    private fun focalRatioOf(ch: CameraCharacteristics?): Float {
        ch ?: return 0f
        val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return 0f
        val size = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return 0f
        return if (size.width <= 0f) 0f else focal / size.width
    }

    /**
     * FPS ranges to try, best first: 60 if the device supports it, then 30
     * (among ranges capped at 30, the highest lower bound: [30,30] > [24,30]),
     * finally the CameraX default (null). Default auto exposure dropped to
     * 15-20 fps in dim light.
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

    // User choice (persistent): video quality and fps; 0 = automatic (best).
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

    /** Supported quality x fps list; the camera is rebound when one is picked. */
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
        menu.menu.add(1, ABOUT_ID, ABOUT_ID, getString(R.string.menu_about))
        menu.setOnMenuItemClickListener { item ->
            if (item.itemId == ABOUT_ID) { showAbout(); return@setOnMenuItemClickListener true }
            val (q, f) = items[item.itemId]
            prefs.edit().putString("quality", qualityName(q)).putInt("fps", f).apply()
            startCamera()
            true
        }
        menu.show()
    }

    /** AGPL "Appropriate Legal Notices": copyright, no warranty, license texts and a link to the source. */
    private fun showAbout() {
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: ""
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.menu_about)
            .setMessage(getString(R.string.about_text, version))
            .setPositiveButton(R.string.about_source) { _, _ ->
                runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(SOURCE_URL))) }
            }
            .setNeutralButton(R.string.about_licenses) { _, _ -> showLicenses() }
            .setNegativeButton(R.string.about_close, null)
            .show()
    }

    /** NOTICE + third-party license texts + AGPL-3.0, bundled in assets. */
    private fun showLicenses() {
        val text = listOf("NOTICE", "THIRD_PARTY_LICENSES.txt", "LICENSE").joinToString(SEP) { name ->
            runCatching { assets.open(name).bufferedReader().use { it.readText() } }.getOrDefault("")
        }
        val pad = (16 * resources.displayMetrics.density).toInt()
        val view = TextView(this).apply {
            setText(text)
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(pad, pad, pad, pad)
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.about_licenses)
            .setView(android.widget.ScrollView(this).apply { addView(view) })
            .setPositiveButton(R.string.about_close, null)
            .show()
    }

    /** The fps the user picked goes first; if unsupported, the next one is tried. */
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
                // Test: --ei testfps 30|60 stores the fps as if picked in the menu.
                intent?.getIntExtra("testfps", 0)?.takeIf { it > 0 }?.let { prefs.edit().putInt("fps", it).apply() }
                val all = fpsCandidates(ch)
                fpsChoices = all.filterNotNull()
                val candidates = orderByPreference(all)
                var lastErr: Throwable? = null
                for (fps in candidates) {
                    try {
                        bindCamera(provider, fps)
                        // Some devices accept 60 but deliver 30: measure and fall back if needed.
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
                        // The chosen quality; if unsupported, one lower (then one higher).
                        QualitySelector.from(selectedQuality(), FallbackStrategy.lowerQualityOrHigherThan(selectedQuality()))
                    ).build()
                val videoBuilder = VideoCapture.Builder(recorder)
                if (fpsRange != null) {
                    // CameraX picks resolutions that support this fps; otherwise bind fails.
                    previewBuilder.setTargetFrameRate(fpsRange)
                    videoBuilder.setTargetFrameRate(fpsRange)
                    Camera2Interop.Extender(previewBuilder)
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                    Camera2Interop.Extender(videoBuilder)
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                }
                // Real camera frame rate (FPS on the HUD): every completed capture is counted.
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
                // The HUD is burned only into the video (GPU). No separate analysis stream:
                // on LIMITED cameras a 3rd stream dropped the video to 720p.
                // The detection frame is taken from the preview texture
                // (grabPreview), so the video keeps the device's full quality (1080p).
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

    /** Copies the RGBA buffer into a reused bitmap without allocating. */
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
     * Analysis frame: detection runs here (same thread). With KEEP_ONLY_LATEST
     * CameraX converts only the processed frame to RGBA; converting every frame
     * ate a whole core at 1440p.
     */
    private fun startDetectLoop() = cameraExecutor.execute {
        while (!destroyed) {
            val now = SystemClock.elapsedRealtime()
            val bmp = if (testing || camera == null) null else grabPreview()
            if (bmp == null) { Thread.sleep(100); continue }
            frameW = bmp.width
            frameH = bmp.height
            try {
                runDetection(bmp, now, grabCam)
            } catch (t: Throwable) {
                Log.w(TAG, "detect", t)
            }
            // Battery: ~10 Hz detection on an empty road, ~8 Hz in power-save mode, ~15 Hz otherwise.
            // Full rate while recording (so the boxes in the video stay smooth).
            val idle = stats.vehicles == 0 && objTracker.snapshot().isEmpty()
            // Heat: the phone reports it is getting hot -> detect less often (also while recording).
            val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) powerManager.currentThermalStatus else 0
            val hot = thermal >= android.os.PowerManager.THERMAL_STATUS_MODERATE
            val minGap = when {
                thermal >= android.os.PowerManager.THERMAL_STATUS_SEVERE -> 250L
                hot -> 160L
                idle -> 100L
                powerManager.isPowerSaveMode -> 120L
                else -> 66L
            }
            val wait = minGap - (SystemClock.elapsedRealtime() - now)
            if (wait > 0 && (!recording || hot)) Thread.sleep(wait)
        }
    }

    private var grabRaw: Bitmap? = null
    private val grabMatrix = Matrix()

    /**
     * 720p analysis frame from the preview texture (TextureView). The texture comes in
     * the device's natural orientation (portrait on a phone); rotated in the frame if the screen is rotated.
     * null when the app is in the background (battery).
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
                    grabCam = tracker.cam()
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
     * Draws the HUD onto the video frame (GPU, OverlayEffect). Boxes are scaled from
     * the upright detection frame to upright video coordinates.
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
        // Detection frame and video share the same 16:9 field of view, both upright: scaling is enough.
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

    // Our own vehicle's motion: frame-to-frame change of the background outside objects.
    private var egoRow = IntArray(0)
    private var egoPrev: FloatArray? = null
    private var egoEma = 0f
    private var egoSeeded = false
    @Volatile private var egoMoving = false

    private fun updateEgoMotion(bmp: Bitmap, dets: List<Detection>, objs: List<Detection>) {
        // Cell average (every 4th row/column): bilinear downscaling amplified the noise.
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
        // Objects (expanded boxes) and tracked vehicles are not counted: background only.
        val mask = (dets.map { it.box } + objs.map { it.box } + tracker.snapshot().map { it.state })
            .map { RectF(it).apply { inset(-it.width() * 0.25f, -it.height() * 0.25f) } }
        var sum = 0f; var n = 0
        for (i in cur.indices) {
            val px = (i % EGO_G + 0.5f) * sx; val py = (i / EGO_G + 0.5f) * sy
            if (mask.any { it.contains(px, py) }) continue
            sum += kotlin.math.abs(cur[i] - prev[i]); n++
        }
        if (n < 60) return
        egoEma = if (egoSeeded) egoEma * 0.85f + (sum / n) * 0.15f else sum / n // first value seeds it: no 3 s warm-up
        egoSeeded = true
        imgEgo = if (imgEgo) egoEma > EGO_OFF else egoEma > EGO_ON
        egoMoving = imgEgo
        tracker.egoMoving = egoMoving
    }

    private fun runDetection(bmp: Bitmap, frameTime: Long, cam: FloatArray? = null) {
        if (destroyed) return
        val det = vehicleDetector ?: return
        val t0 = SystemClock.elapsedRealtime()
        val all = det.detect(bmp)
        val detMs = SystemClock.elapsedRealtime() - t0
        val minVeh = minOf(bmp.width, bmp.height) * 0.03f
        val wheels = all.filter { it.classId == 1 || it.classId == 3 }
        val dets = all.filter { v ->
            v.classId in VEHICLE && v.score >= 0.25f && v.box.width() >= minVeh && v.box.height() >= minVeh &&
                // From behind a car is wide; a narrow-tall "car" is a motorcycle/pedestrian.
                !(v.classId == 2 && v.box.height() > v.box.width() * 1.25f) &&
                // If a motorcycle/bicycle was also found at the same spot, the car box is dropped.
                wheels.none { w -> RectF(w.box).let { it.intersect(v.box) && it.width() * it.height() > w.box.width() * w.box.height() * 0.6f } }
        }
        val persons = all.filter { it.classId == 0 && it.score >= 0.30f }
        val riders = HashSet<Detection>()
        val objs = ArrayList<Detection>()
        for (w in wheels) {
            // A rider/passenger is not a pedestrian; their box joins the vehicle's box (motorcycle + rider = one box).
            // Rider: horizontally over the vehicle with feet on the vehicle body (above the wheel
            // line). A pedestrian standing beside/behind a parked motorcycle is not a rider.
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
        // If the motorcycle was missed in this frame: a person almost entirely inside the
        // tracked motorcycle+rider box is still the rider and keeps the motorcycle track alive.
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
        // Traffic light: high confidence, tall thin box, not on top of
        // a vehicle (so brake lights / indicators are not misdetected).
        all.filterTo(objs) { l ->
            l.classId == 9 && l.score >= 0.40f &&
                maxOf(l.box.width(), l.box.height()) >= minOf(l.box.width(), l.box.height()) * 1.4f &&
                dets.none { it.box.contains(l.box.centerX(), l.box.centerY()) }
        }
        // Animals (cat/dog/horse/sheep/cow): tracked as a single "animal" class (16);
        // voting on the species must not split the box.
        all.filter { it.classId in 15..19 && it.score >= 0.40f }.mapTo(objs) { it.copy(classId = 16) }
        // STOP sign: high confidence and a near-square box; color check below.
        all.filterTo(objs) { s ->
            s.classId == 11 && s.score >= 0.50f &&
                s.box.width() in s.box.height() * 0.75f..s.box.height() * 1.33f
        }
        updateEgoMotion(bmp, dets, objs)
        // With GPS our own motion is known: it replaces the background estimate (which mixed up
        // passing traffic with our own motion, so labels flipped: MOVING at a stop, STOPPED while driving).
        val ego = gpsSpeedMs(imgEgo)
        if (!ego.isNaN()) {
            gpsMoving = if (gpsMoving) ego > MotionRules.EGO_STOP else ego > MotionRules.EGO_GO
            egoMoving = gpsMoving
            tracker.egoMoving = gpsMoving
        }
        val focal = (if (focalRatio > 0f) focalRatio * maxOf(bmp.width, bmp.height) else bmp.width / 1.274f)
        tracker.egoSpeed = ego
        tracker.focalPx = focal * zoomRatio.coerceAtLeast(1f)
        tracker.frameCx = bmp.width / 2f
        tracker.frameH = bmp.height.toFloat()
        val tracks = tracker.update(dets, frameTime, cam)
        val others = objTracker.update(objs, frameTime, cam)
        var pedWarn = false
        var animalWarn = false
        for (o in others) {
            when (o.classId) {
                9 -> lightState(bmp, o)
                11 -> verifyStopSign(bmp, o)
                16 -> {
                    // Close animal in our path: same lane/proximity rule as pedestrians.
                    val cx = o.state.centerX() / bmp.width
                    o.danger = o.hits >= 3 && cx in 0.25f..0.75f && o.state.bottom > bmp.height * 0.55f &&
                        o.state.width() > shortSideOf(bmp) * 0.08f
                    if (o.danger) animalWarn = true
                }
                0 -> {
                    // In our path: the middle 40% lane horizontally, feet in the lower half
                    // of the frame (close) and the pedestrian is large enough.
                    val cx = o.state.centerX() / bmp.width
                    // At least 4 hits: a motorcycle rider that is briefly missed does not trigger a warning.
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

        // Collision warning: if a close vehicle box ahead (middle lane) grows quickly,
        // time to collision = 1/growth < ~2 s. With hysteresis.
        var fcw = false
        val shortSide = minOf(bmp.width, bmp.height)
        for (t in tracks) {
            val cx = t.state.centerX() / bmp.width
            // Only the lane straight ahead: a vehicle cutting in from the side should not warn.
            // Our lane bends with the turn: center from the smoothed yaw flow (see updateYaw).
            val lane = laneCenter()
            val near = t.hits >= 5 && cx in lane - 0.10f..lane + 0.10f && t.state.width() > shortSide * 0.20f
            t.danger = near && t.growth > (if (t.danger) 0.3f else 0.6f) && SystemClock.elapsedRealtime() > zoomQuietUntil
            if (t.danger) fcw = true
        }

        for (t in tracks) {
            val cutV = t.state.top <= 0.015f * bmp.height || t.state.bottom >= 0.985f * bmp.height // same margin as the tracker's cut()
            val d = distanceMeters(t.state.width(), t.state.height(), focal, zoomRatio, t.classId, cutV)
            t.distanceM = if (t.distanceM <= 0.5f) d else t.distanceM * 0.8f + d * 0.2f
            if (!cutV) t.distK = d * t.state.height() // distance x height: lag-free distance for MOVING / STOPPED
        }
        // Following distance: the nearest vehicle in our lane (sideways offset in metres, so a car in the
        // next lane far ahead does not count), time gap under 2 s for 2 s in a row.
        val fz = focal * zoomRatio.coerceAtLeast(1f)
        val lanePx = laneCenter() * bmp.width
        val lead = tracks.filter { it.hits >= 3 && it.distanceM > 0.5f && MotionRules.inLane(it.state.centerX() - lanePx, it.distanceM, fz) }
            .minByOrNull { it.distanceM }
        headwayClose = MotionRules.headwayClose(headwayClose, ego, lead?.distanceM ?: 0f)
        val nowMs = SystemClock.elapsedRealtime()
        if (!headwayClose) headwayCloseSince = 0L else if (headwayCloseSince == 0L) headwayCloseSince = nowMs
        val headwayWarn = headwayClose && nowMs - headwayCloseSince >= 2000L
        val headwayS = if (lead != null && ego > 0.5f) lead.distanceM / ego else Float.NaN
        if (frameCount++ % 30 == 0) {
            Log.d(
                TAG, "perf cam=${fpsEma.toInt()}fps det=${detFpsEma.toInt()}fps ${detMs}ms " +
                    "n=${dets.size} trk=${tracks.size} ${bmp.width}x${bmp.height} ego=${"%.1f".format(egoEma)}/$egoMoving gps=${"%.1f".format(ego * 3.6f)}kmh${if (gpsEstimated) "~est" else ""} hw=${"%.1f".format(headwayS)}${if (headwayWarn) "!" else ""} cc=$country"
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
            animalWarning = animalWarn,
            gpsKmh = when { !gpsOn && testGps < 0f -> -1f; ego.isNaN() -> Float.NaN; else -> ego * 3.6f },
            gpsEstimated = gpsEstimated,
            mph = Country.mph(country),
            headwayWarning = headwayWarn,
            headwayS = headwayS
        )
    }

    private fun shortSideOf(b: Bitmap) = minOf(b.width, b.height)

    /**
     * STOP sign check: at least 35% of the box interior must be saturated red
     * and 3% white (text); shown after it holds for 3 frames in a row
     * (colorName = "STOP"). Red signs/vehicle lights contain no white text.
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
        // A single blurry frame must not clear the sign: the miss counter drops slowly.
        t.verifyHits = if (ok) minOf(t.verifyHits + 1, 6) else maxOf(t.verifyHits - 2, 0)
        if (t.verifyHits >= 3) t.colorName = "STOP" else if (t.verifyHits == 0) t.colorName = null
    }

    /**
     * Traffic light state: bright, saturated pixels in the box are counted by hue
     * (red/yellow/green); the same result must win 3 frames in a row.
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
                else -> if (gg > rr * 1.2f) grn++ // blue-green LED
            }
        }
        val best = maxOf(red, yel, grn)
        if (best < 3) return
        val key = when (best) { red -> "RED"; grn -> "GREEN"; else -> "YELLOW" }
        t.colorVotes.keys.retainAll(setOf(key)) // old votes are cleared on change
        t.colorVotes[key] = (t.colorVotes[key] ?: 0f) + 1f
        if ((t.colorVotes[key] ?: 0f) >= 2f) t.colorName = key
    }

    private fun enrich(frame: Bitmap, tracks: List<Track>, now: Long) {
        if (destroyed) return
        // Plate reading is expensive (detector + OCR); at most 2 vehicles per round,
        // once the time budget is used up the rest wait for the next round.
        var plateBudget = 2
        val deadline = SystemClock.elapsedRealtime() + ENRICH_BUDGET_MS
        for (t in tracks.sortedByDescending { it.area }) {
            val rect = clamp(t.state, frame.width, frame.height) ?: continue
            if (rect.width() < 24 || rect.height() < 24) continue

            updateBestCrop(frame, rect, t)

            if (plateBudget <= 0 || SystemClock.elapsedRealtime() > deadline) continue
            // Final: the best read has 3 votes and at least 2 more than the runner-up.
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

    /** Keeps the vehicle's largest/sharpest crop for the thumbnail (recent reads). */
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
     * The plate is searched in the lower 70% of the vehicle (plates sit on the bumpers), the best two
     * candidates are padded and passed to OCR. Every valid read is voted on; the screen shows the
     * one with the most votes, so a single wrong read never sticks.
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
            // With vehicles side by side, do not read the neighbour's plate: the plate must be in the middle of this vehicle.
            if (kotlin.math.abs(b.centerX() - car.exactCenterX()) > car.width() * 0.30f) continue
            val padX = b.width() * 0.08f
            val padY = b.height() * 0.20f
            b.inset(-padX, -padY)
            val pr = clamp(b, frame.width, frame.height) ?: continue
            val pc = runCatching {
                Bitmap.createBitmap(frame, pr.left, pr.top, pr.width(), pr.height())
            }.getOrNull() ?: continue
            val read = try { reader.read(pc) } finally { pc.recycle() }
            Log.d(TAG, "PLATE score=${"%.2f".format(p.score)} ${pr.width()}x${pr.height()} read=$read")
            if (read != null) {
                t.plateVotes[read] = (t.plateVotes[read] ?: 0) + 1
                val before = t.plate
                t.plate = PlateRules.bestPlate(t.plateVotes)
                // Confirmed (or corrected) plate: written to Documents/TrafficAI + its photo (not in tests).
                t.plate?.takeIf { it != before && (!testing || logPlatesInTest) }?.let {
                    plateLogger.log(it, SystemClock.elapsedRealtime(), t.bestCrop, if (recording) elapsedMs() else null)
                }
                return
            }
        }
    }

    /**
     * Distance: focalPx * realWidth / boxWidth. For a vehicle seen from the side
     * the box is its length (~4.4 m), from front/back its width (~1.8 m).
     */
    /**
     * Distance from the box height: a car is ~1.5 m tall from any side, while its width is 1.8 m from behind and
     * 4.5 m from the side. A box cut at the top / bottom edge ([cutV]) falls back to the width.
     */
    private fun distanceMeters(boxW: Float, boxH: Float, focalPx: Float, zoom: Float, classId: Int = 2, cutV: Boolean = false): Float {
        if (boxW <= 4f || boxH <= 4f || focalPx <= 0f) return 0f
        val big = classId == 5 || classId == 7 // bus / truck
        val f = focalPx * zoom.coerceAtLeast(1f)
        if (!cutV) return (f * (if (big) 3.0f else 1.5f) / boxH).coerceIn(0f, 250f)
        val realWidth = if (boxW / boxH > 2.2f) 4.4f else if (big) 2.5f else 1.8f
        return (f * realWidth / boxW).coerceIn(0f, 250f)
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
        zoomQuietUntil = SystemClock.elapsedRealtime() + 1500 // zoom enlarges boxes: no warnings
        runCatching { cam.cameraControl.setZoomRatio(r) }
        controls.setZoom("%.1fx".format(r))
    }

    /**
     * Recording with CameraX VideoCapture: hardware encoder, HUD drawn on the GPU.
     * Quality is picked from what the device supports: 1080p -> 720p -> 480p.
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
            // release() instead of use{}: MediaMetadataRetriever is AutoCloseable only from Android 10.
            val m = android.media.MediaMetadataRetriever()
            try {
                m.setDataSource(f.path)
                "${m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)}x" +
                    "${m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)} " +
                    "audio=${m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)} " +
                    "br=${m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE)} " +
                    // Real recorded rate: frame count / duration (should match the fps picked in the menu).
                    "fps=${if (Build.VERSION.SDK_INT >= 28) runCatching {
                        m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)!!.toFloat() * 1000f /
                            m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toFloat()
                    }.getOrNull()?.let { "%.1f".format(it) } else "?"} bound=$boundFps"
            } finally { m.release() }
        }.getOrDefault("?")
        Log.d(TAG, "record done err=${e.error} ${e.recordingStats.recordedDurationNanos / 1_000_000}ms ${f.length()}B $info")
        if (recording) { recording = false; controls.setRecording(false) }
        // Test: the rectest file is copied where adb can pull it (Android/data/<pkg>/files/rectest.mp4).
        if (intent?.getBooleanExtra("rectest", false) == true) runCatching { f.copyTo(File(getExternalFilesDir(null), "rectest.mp4"), true) }
        if (f.exists() && f.length() > 1024) {
            // Do not let unsaved previous recordings pile up in the cache.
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
     * Unsaved recording from a previous session: the newest is bound to SAVE,
     * older ones are deleted (a recording is not lost when the app closes, the cache does not fill up).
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
        if (recording) { // save the recording being made now, not the old file
            saveAfterStop = true
            controls.setSaveReady(false)
            stopRecording()
            return
        }
        val f = lastFile ?: return
        controls.setSaveReady(false) // a double tap must not save two copies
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

    override fun onStart() {
        super.onStart()
        startGps()
        // The country listener was dropped in onStop before a fix: ask again.
        if (permissionsDone && countryListener == null && !prefs.contains("country") && hasLocation()) requestOneLocation()
    }

    override fun onStop() {
        stopGps() // battery: no GPS in the background
        countryListener?.let { runCatching { locationManager.removeUpdates(it) } }
        countryListener = null
        // The recording was left unfinished when the camera closed in the background: finish it cleanly (the file is bound to SAVE).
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
        // Closing ONNX sessions before the threads finish caused a native crash.
        cameraExecutor.shutdown()
        enrichExecutor.shutdown()
        runCatching { cameraExecutor.awaitTermination(1000, TimeUnit.MILLISECONDS) }
        runCatching { enrichExecutor.awaitTermination(1500, TimeUnit.MILLISECONDS) }
        // After plate reading has stopped: a plate read in the last moment is still written.
        runCatching { plateLogger.close() }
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
        /** Background mean brightness difference (0-255): above this threshold "we are moving". */
        private const val EGO_G = 32
        private const val ABOUT_ID = 1000
        private val SEP = "\n\n" + "=".repeat(40) + "\n\n"
        private const val SOURCE_URL = "https://github.com/jeaxwdd/TrafficAI"
        /** Long side of the detection input (dynamic model, multiple of 32). */
        private const val DET_LONG = 448
        private const val EGO_ON = 3.0f
        /** Country picked by hand with the country button (until the app process ends). */
        @Volatile var manualCountry: String? = null
        /** Last country from the location / SIM. */
        @Volatile var autoCountry: String? = null
        /** The language followed the country once in this process (no recreate loop). */
        private var langFromCountryDone = false
        private const val EGO_OFF = 2.2f
    }
}
