package com.trafficai.lpr.track

import android.graphics.Bitmap
import android.graphics.RectF
import android.os.SystemClock
import com.trafficai.lpr.ml.Detection

class Track(val id: Int) {
    /** Box drawn on screen: approaches the prediction smoothly every frame, never jumps. */
    val box = RectF()
    /** Center velocity, px/ms. */
    var vx = 0f
    var vy = 0f
    var missed = 0
    var hits = 0
    var lastSeen = 0L
    var conf = 0f
    /** YOLO class (2 car, 3 motorcycle, 5 bus, 7 truck); voted. */
    var classId = 2
    val classVotes = HashMap<Int, Float>()
    var plate: String? = null
    val plateVotes = HashMap<String, Int>()
    var plateAttempts = 0
    var lastPlateAt = 0L
    /** Traffic lights only: RED/YELLOW/GREEN. */
    var colorName: String? = null
    val colorVotes = HashMap<String, Float>()
    var thumb: Bitmap? = null
    var thumbScore = 0f
    /** Shown MOVING / STOPPED (steadied, see [MotionRules.SWITCH_MS]); [rawMoving] is this frame's decision. */
    var moving = false
    var rawMoving = false
    /** False until [MotionRules.KNOW_MS] of history: the label shows no MOVING / STOPPED yet. */
    var motionKnown = false
    var motionSince = 0L
    /** The decision basis changed (see VehicleTracker.update): the next sure decision shows at once. */
    var redecide = false
    var born = 0L
    var distanceM = 0f
    /** Distance x size (set by the app; constant per car) and fitted 1/size now (tracker): see [motionDist]. */
    var distK = 0f
    var motionInv = 0f
    var motionSe = Float.POSITIVE_INFINITY
    /** Distance now for MOVING / STOPPED: the shown [distanceM] is smoothed and lags a car closing fast. */
    val motionDist: Float get() = if (distK > 0f && motionInv > 0f) distK * motionInv else distanceM
    /** The vehicle's own speed (m/s) from our GPS speed; NaN without GPS. */
    var speedMs = Float.NaN
    /** The vehicle's sharpest/largest crop; plate reading runs on it. */
    var bestCrop: Bitmap? = null
    var bestScore = 0f
    var bestAt = 0L
    /** Filter state (box at the last measurement time); [box] approaches it smoothly. */
    val state = RectF()
    /** Cumulative camera shift at the last measurement: [state] is in that frame's coordinates. */
    var camX = 0f
    var camY = 0f

    val area: Float get() = box.width() * box.height()
    /** Two hits, or one very confident detection: in crowds everything is drawn right away. */
    val confirmed: Boolean get() = hits >= 2 || conf >= 0.45f
    /** Pedestrian in our path and close (warning). */
    var danger = false
    /** Growth rate of the box height (1/s, EMA): >0 means approaching. */
    var growth = 0f
    /** Calmer growth for MOVING / STOPPED (from 1/size over MOTION_WINDOW_MS, no lag at a constant closing speed). */
    var motionGrowth = 0f
    /** Raw detections of the last MOTION_WINDOW_MS: growth / motionGrowth / latSlope are line fits through them. */
    val sizeHist = ArrayDeque<SizeSample>()
    /** Detections in the motion fit, sideways slope (px/size per s) and its std error: see VehicleTracker.measure. */
    var motionN = 0
    var latSlope = 0f
    var latSe = Float.POSITIVE_INFINITY
    /** Box shape change, ln(width/height) per s: see VehicleTracker.updateGrowth. */
    var aspectSlope = 0f
    /** Since when MOVING has been the sure decision (0: it is not). */
    var surelyMovingSince = 0L
    /** Confirmation counter (STOP sign color check). */
    var verifyHits = 0
}

/** One raw detection: time (ms), ln width, ln height, 1/height (NaN: box cut at an edge), sideways position / height (camera shift removed). */
class SizeSample(val at: Long, val lw: Float, val lh: Float, val inv: Float, val q: Float)

/** Least-squares line y = a + b x: [a, b, std error of b], null with < 3 points. */
private fun lineFit(xs: DoubleArray, ys: DoubleArray): DoubleArray? {
    val n = xs.size
    if (n < 3) return null
    var sx = 0.0; var sxx = 0.0; var sy = 0.0; var sxy = 0.0; var syy = 0.0
    for (i in 0 until n) { val x = xs[i]; val y = ys[i]; sx += x; sxx += x * x; sy += y; sxy += x * y; syy += y * y }
    val den = n * sxx - sx * sx
    if (den <= 1e-9) return null
    val b = (n * sxy - sx * sy) / den
    val a = (sy - b * sx) / n
    return doubleArrayOf(a, b, kotlin.math.sqrt(maxOf(0.0, (syy - a * sy - b * sxy) / (n - 2)) * n / den))
}

/**
 * Alpha-beta filtered tracking.
 *
 * - The filter state ([Track.state]) is updated only at detection time, on the
 *   frame time axis. The on-screen box ([Track.box]) approaches the state's prediction
 *   moved to "now" exponentially on every vsync: the box does not jump when a detection
 *   arrives, and does not bounce back after the velocity overshoots (no back-and-forth).
 * - Extrapolation is limited to a [MAX_EXTRAP] ratio of the box size and to [COAST_MS].
 * - Matching: IoU, falling back to the center distance normalized by size.
 * - A single-frame false detection is not drawn (at least 2 hits).
 */
class VehicleTracker(
    private val maxMissed: Int = 6,
    /** true: only the same class matches/merges (pedestrians, bicycles, lights stay separate). */
    private val strictClass: Boolean = false,
    /** Trust in the measurement: high for objects that change direction fast, like pedestrians/motorcycles. */
    private val posGain: Float = 0.55f,
    private val sizeGain: Float = 0.30f,
    /** Time constant (ms) for the screen box approaching the prediction. */
    private val displayTau: Float = 70f,
    /** At most this many tracks on screen (near to far). */
    private val maxDrawn: Int = 8,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() }
) {
    /** Whether our own vehicle is moving (from background flow, set from outside). */
    @Volatile var egoMoving = false
    private var lastBasis = ""
    /** [closing, sideways] m/s a still object shows (see MotionRules.stillMotion), null unknown. */
    var still: FloatArray? = null
    /** The still motion while moving (kept while we stand). */
    private var moveStill: FloatArray? = null
    /** Camera turn (rad/s) the shake compensation missed: median sideways angular rate of the tracks. */
    private var camRate = 0f
    /** Our own speed from GPS (m/s), NaN when unknown; with it MOVING / STOPPED uses [MotionRules]. */
    @Volatile var egoSpeed = Float.NaN
    /** Focal length (frame px, zoom included) and frame center x, for [MotionRules]. */
    @Volatile var focalPx = 0f
    @Volatile var frameCx = 0f
    /** Frame height (px): a box touching the top / bottom edge is cut (0: not checked). */
    @Volatile var frameH = 0f
    private val tracks = ArrayList<Track>()
    private var nextId = 1
    private val lock = Any()
    private val tmp = RectF()
    /** Cumulative camera (hand shake) shift, frame px, see [shift]. */
    private var camX = 0f
    private var camY = 0f

    companion object {
        private const val COAST_MS = 400L
        private const val MAX_EXTRAP = 0.4f
        private const val VEL_GAIN = 0.4f
        /** Preview + detection latency: the screen box is predicted this far ahead. */
        private const val LEAD_MS = 70L
        /** Window for the box growth slope (approach rate). */
        private const val GROWTH_WINDOW_MS = 700L
        /** MOVING / STOPPED uses a calmer growth: from 1/size (distance) over a longer window (box jitter averages out). */
        private const val MOTION_WINDOW_MS = 1500L
    }

    fun snapshot(): List<Track> = synchronized(lock) {
        ArrayList(
            tracks.filter { it.confirmed && it.missed <= 2 }
                .sortedByDescending { it.area }
                .take(maxDrawn)
        )
    }

    /** Camera moved by (dx, dy) frame px (preview rate): boxes follow it at once, no lag/swing. */
    fun shift(dx: Float, dy: Float) = synchronized(lock) {
        camX += dx; camY += dy
        for (t in tracks) t.box.offset(dx, dy)
    }

    /** Current cumulative camera shift: take it when a detection frame is grabbed, pass it to [update]. */
    fun cam(): FloatArray = synchronized(lock) { floatArrayOf(camX, camY) }

    /** Prediction of the state at time [at] (limited), in the frame of camera shift ([cx], [cy]). */
    private fun predict(t: Track, at: Long, out: RectF, cx: Float = camX, cy: Float = camY): RectF {
        out.set(t.state)
        out.offset(cx - t.camX, cy - t.camY)
        val dt = (at - t.lastSeen).coerceIn(0L, COAST_MS + LEAD_MS).toFloat()
        val dx = (t.vx * dt).coerceIn(-t.state.width() * MAX_EXTRAP, t.state.width() * MAX_EXTRAP)
        val dy = (t.vy * dt).coerceIn(-t.state.height() * MAX_EXTRAP, t.state.height() * MAX_EXTRAP)
        out.offset(dx, dy)
        return out
    }

    /**
     * [frameTime]: time of the frame the detection ran on (elapsedRealtime); [cam]: [cam] at that
     * frame (the camera kept shaking during detection). null: no shake compensation.
     */
    fun update(detections: List<Detection>, frameTime: Long, cam: FloatArray? = null): List<Track> = synchronized(lock) {
        val fx = cam?.get(0) ?: camX
        val fy = cam?.get(1) ?: camY
        val dets = dedupe(detections)
        // What a still object looks like from the camera: GPS, still background = nothing moves, else from parked cars.
        // Phone turned faster than the shake compensation follows: every still object slides sideways at the same angle
        // per second. With 3+ measured tracks their median angular rate is taken as the camera's (a crossing car is the
        // odd one out); used at walking pace / standing (a hand-held phone), see measure().
        val rates = tracks.filter { it.hits >= 6 }.mapNotNull { t -> measure(t, true)?.takeIf { it[3] < maxOf(1f, 0.3f * kotlin.math.abs(it[2])) }?.let { it[2] / t.motionDist } }.sorted()
        camRate = if (rates.size >= 3) rates[rates.size / 2] else 0f
        val samples = tracks.filter { it.hits >= 6 && it.motionDist in 2f..40f }.mapNotNull { measure(it) }
            .filter { kotlin.math.hypot(it[1], it[3]) < 1f } // clearly measured only (absolute: a noisy fast value is not our speed)
            .map { floatArrayOf(it[0], it[2]) }
        // Moving: its own estimate (kept while we stand, for when we go on); the standstill [0, 0] must not leak into it:
        // with no estimate yet nothing is decided.
        if (!egoSpeed.isNaN() || egoMoving) { moveStill = MotionRules.stillMotion(moveStill, samples, egoSpeed); still = moveStill }
        else still = floatArrayOf(0f, 0f)
        // The decision basis changed (we started / stopped, GPS came / went, still motion measured or changed x1.5): the old labels were
        // made on the other basis, every track takes its next sure decision at once instead of waiting SWITCH_MS.
        val s = still
        val basis = "$egoMoving${egoSpeed.isNaN()}${if (s == null) "-" else Math.round(kotlin.math.ln(kotlin.math.hypot(s[0], s[1])) / kotlin.math.ln(1.5f)).toString()}"
        if (basis != lastBasis) { lastBasis = basis; for (t in tracks) t.redecide = true }
        for (t in tracks) t.missed++

        val pairs = ArrayList<Triple<Int, Int, Float>>()
        for (ti in tracks.indices) {
            val pred = predict(tracks[ti], frameTime, RectF(), fx, fy)
            for (di in dets.indices) {
                if (strictClass && dets[di].classId != tracks[ti].classId) continue
                val s = matchScore(pred, dets[di].box)
                if (s > 0f) pairs.add(Triple(ti, di, s))
            }
        }
        pairs.sortByDescending { it.third }
        val usedT = BooleanArray(tracks.size)
        val usedD = BooleanArray(dets.size)
        for ((ti, di, _) in pairs) {
            if (usedT[ti] || usedD[di]) continue
            usedT[ti] = true
            usedD[di] = true
            correct(tracks[ti], dets[di], frameTime, fx, fy)
        }
        for (i in dets.indices) {
            if (usedD[i]) continue
            val d = dets[i]
            val t = Track(nextId++)
            t.state.set(d.box)
            t.camX = fx; t.camY = fy
            t.box.set(d.box)
            t.box.offset(camX - fx, camY - fy)
            t.conf = d.score
            t.hits = 1
            t.lastSeen = frameTime
            t.born = frameTime
            t.classId = d.classId
            t.classVotes[d.classId] = d.score
            updateGrowth(t, d, frameTime, d.box.centerX() - fx - frameCx, cut(d.box)) // the first detection counts for the approach rate too
            tracks.add(t)
        }

        // Unmatched track: velocity decays, the box does not drift away on the prediction.
        for (i in tracks.indices) if (i < usedT.size && !usedT[i]) {
            tracks[i].vx *= 0.4f
            tracks[i].vy *= 0.4f
        }

        mergeDuplicates()
        val gone = tracks.filter { it.missed > maxMissed }
        for (t in gone) {
            t.thumb?.recycle()
            t.bestCrop?.recycle()
        }
        tracks.removeAll(gone.toSet())
        ArrayList(tracks.filter { it.missed == 0 })
    }

    private fun correct(t: Track, d: Detection, frameTime: Long, fx: Float, fy: Float) {
        val dtMs = (frameTime - t.lastSeen).coerceAtLeast(1L).toFloat()
        val pred = predict(t, frameTime, tmp, fx, fy)
        val rx = d.box.centerX() - pred.centerX()
        val ry = d.box.centerY() - pred.centerY()
        val size = maxOf(pred.width(), pred.height(), 1f)
        // The detection box jitters a few pixels every frame (noise). This band does not
        // turn into velocity, otherwise a still box would drift on the prediction.
        val noise = size * 0.03f
        val dzx = kotlin.math.sign(rx) * maxOf(0f, kotlin.math.abs(rx) - noise)
        val dzy = kotlin.math.sign(ry) * maxOf(0f, kotlin.math.abs(ry) - noise)
        if (dtMs < 600f) {
            if (t.hits == 1) {
                // Second detection: velocity straight from the displacement (slow convergence = a lagging box).
                t.vx = dzx / dtMs.coerceAtLeast(33f)
                t.vy = dzy / dtMs.coerceAtLeast(33f)
            } else {
                t.vx += VEL_GAIN * dzx / dtMs.coerceAtLeast(33f)
                t.vy += VEL_GAIN * dzy / dtMs.coerceAtLeast(33f)
            }
            val maxV = maxOf(d.box.width(), d.box.height()) / 250f
            t.vx = t.vx.coerceIn(-maxV, maxV)
            t.vy = t.vy.coerceIn(-maxV, maxV)
            // Velocities as small as hand shake are zeroed: a stopped vehicle does not drift.
            val still = d.box.width() * 0.12f / 1000f
            if (kotlin.math.abs(t.vx) < still) t.vx = 0f
            if (kotlin.math.abs(t.vy) < still) t.vy = 0f
        } else {
            t.vx = 0f; t.vy = 0f
        }
        updateGrowth(t, d, frameTime, d.box.centerX() - fx - frameCx, cut(d.box))
        // Adaptive gain: soft for differences at noise level (no jitter),
        // fast catch-up with posGain for large/consistent differences (no lag).
        val e = Math.hypot(rx.toDouble(), ry.toDouble()).toFloat() / size
        val k = ((e - 0.03f) / 0.12f).coerceIn(0f, 1f)
        val pg = 0.3f + (posGain - 0.3f) * k
        val sg = 0.2f + (sizeGain - 0.2f) * k
        val cx = pred.centerX() + rx * pg
        val cy = pred.centerY() + ry * pg
        val w = pred.width() + (d.box.width() - pred.width()) * sg
        val h = pred.height() + (d.box.height() - pred.height()) * sg
        t.state.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        t.camX = fx; t.camY = fy

        t.conf = t.conf * 0.6f + d.score * 0.4f
        t.classVotes[d.classId] = (t.classVotes[d.classId] ?: 0f) + d.score
        if (!strictClass) t.classId = t.classVotes.maxByOrNull { it.value }!!.key
        t.hits++
        t.missed = 0
        t.lastSeen = frameTime
        motion(t, frameTime)
    }

    /** MOVING / STOPPED for one track after its detection. */
    private fun motion(t: Track, frameTime: Long) {
        val m = measure(t)
        val s = still
        var raw = t.rawMoving
        var sure = false
        if (m != null) {
            // The vehicle's own speed: its motion minus the one a still object shows.
            val r = MotionRules.decide(t.rawMoving, s, m[0], m[1], m[2], m[3], t.motionN, !egoSpeed.isNaN())
            raw = r.first; sure = r.second
            t.speedMs = if (egoSpeed.isNaN() || s == null) Float.NaN else kotlin.math.hypot(m[0] - s[0], m[2] - s[1]) // shown with GPS
            // Driving: beyond 40 m the box is too small to measure growth, no tag rather than a guess.
            if (egoMoving && t.motionDist > 40f) sure = false
            // Box changing shape: its size change is not motion: no label until it is measured again.
            if (kotlin.math.abs(t.aspectSlope) > MotionRules.ASPECT_MAX) { t.motionKnown = false; t.motionSince = 0L; return }
        } else if (!egoMoving && focalPx <= 0f) {
            // No distance / focal yet: image motion relative to the box size, standing still only.
            val speed = kotlin.math.hypot(t.vx, t.vy) * 1000f
            val ref = maxOf(t.state.width(), 40f)
            raw = if (t.rawMoving) speed > ref * 0.07f else speed > ref * 0.15f
            sure = t.sizeHist.size >= 4
            t.speedMs = Float.NaN
        }
        t.rawMoving = raw
        // Hand-held (walking / standing): turning the phone and cars coming into view fake motion for up to ~1 s, a
        // moving car keeps moving. MOVING needs a sure decision that held MOVING_HOLD_MS; STOPPED shows at once.
        t.surelyMovingSince = if (sure && raw) (if (t.surelyMovingSince != 0L) t.surelyMovingSince else frameTime) else 0L
        val handHeld = s == null || kotlin.math.hypot(s[0], s[1]) < MotionRules.WALK_MS
        val movingOk = !raw || !handHeld || (t.surelyMovingSince != 0L && frameTime - t.surelyMovingSince >= MotionRules.MOVING_HOLD_MS)
        // Shown label: the first sure decision after KNOW_MS, then a change once the raw decision disagreed for SWITCH_MS
        // (a wrong first label must be able to go away even when the measurement never gets sure enough);
        // after a change of basis (see update) the next sure decision shows at once.
        if (!t.motionKnown) {
            if (!sure || !movingOk) return
            t.moving = raw
            t.motionKnown = frameTime - t.born >= MotionRules.KNOW_MS
        } else {
            t.motionSince = MotionRules.pendingSince(t.moving, raw, t.motionSince, frameTime)
            if (movingOk && ((t.redecide && sure) || MotionRules.shouldSwitch(t.motionSince, frameTime))) { t.moving = raw; t.motionSince = 0L; t.redecide = false }
        }
    }

    /** The box touches a frame edge ([frameH] 0: top / bottom not checked). */
    private fun cut(b: RectF): Boolean =
        // The detector's box stops a few px short of the frame edge: 1.5% of the frame counts as touching it.
        maxOf(2f, 0.03f * frameCx).let { mx -> maxOf(2f, 0.015f * frameH).let { my ->
            b.left <= mx || b.right >= 2f * frameCx - mx || (frameH > 0f && (b.top <= my || b.bottom >= frameH - my)) } }

    /** [closing, closing std error, sideways, sideways std error] in m/s, null without distance, focal or detections. */
    private fun measure(t: Track, raw: Boolean = false): FloatArray? {
        if (focalPx <= 0f || t.motionN < 3 || t.motionInv <= 0f || t.motionDist <= 0.5f) return null
        val k = t.motionDist / t.motionInv / focalPx // metres per (px/size)
        val s = still
        val handHeld = s == null || kotlin.math.hypot(s[0], s[1]) < MotionRules.WALK_MS
        val turn = if (raw || !handHeld) 0f else camRate * t.motionDist // the camera's turn seen at this distance
        return floatArrayOf(t.motionGrowth * t.motionDist, t.motionSe * t.motionDist, t.latSlope * k - turn, t.latSe * k)
    }

    /**
     * Per detection, [px] = box centre x minus the camera shift and the frame centre, [cut] = the box touches a frame
     * edge (its size and centre are wrong: left out of the motion fits):
     * - growth: slope of ln(size) over the last [GROWTH_WINDOW_MS] (collision warning; larger of width/height slope, a
     *   close vehicle cut at the frame edge stops widening; a single ±15% box jump cannot fake an approach);
     * - for MOVING / STOPPED, over MOTION_WINDOW_MS: 1/height (~ distance: a car is ~1.5 m tall from any side, its
     *   width is not) and px/height (~ sideways metres) move linearly
     *   at a constant speed, so their line fits have no lag; their std errors say how sure the speed is.
     */
    private fun updateGrowth(t: Track, d: Detection, frameTime: Long, px: Float, cut: Boolean) {
        val h = t.sizeHist
        if (h.isNotEmpty() && frameTime - h.last().at > 600L) h.clear()
        if (d.box.width() < 1f || d.box.height() < 1f) return
        val inv = 1f / d.box.height()
        h.addLast(SizeSample(frameTime, kotlin.math.ln(d.box.width()), kotlin.math.ln(d.box.height()), if (cut) Float.NaN else inv, px * inv))
        while (frameTime - h.first().at > MOTION_WINDOW_MS) h.removeFirst()
        val recent = h.filter { frameTime - it.at <= GROWTH_WINDOW_MS }
        val rx = DoubleArray(recent.size) { (recent[it].at - frameTime) / 1000.0 }
        val gw = if (frameTime - recent.first().at >= 200L) lineFit(rx, DoubleArray(recent.size) { recent[it].lw.toDouble() }) else null
        val gh = if (gw != null) lineFit(rx, DoubleArray(recent.size) { recent[it].lh.toDouble() }) else null
        t.growth = if (gw != null && gh != null) maxOf(gw[1], gh[1]).toFloat().coerceIn(-3f, 3f) else 0f
        val mh = h.filter { !it.inv.isNaN() }
        val span = mh.isNotEmpty() && frameTime - mh.first().at >= 200L
        val xs = DoubleArray(mh.size) { (mh[it].at - frameTime) / 1000.0 }
        val fi = if (span) lineFit(xs, DoubleArray(mh.size) { mh[it].inv.toDouble() }) else null // 1/height now (a), slope (b)
        val fq = if (span) lineFit(xs, DoubleArray(mh.size) { mh[it].q.toDouble() }) else null // sideways position / height
        val ok = fi != null && fi[0] > 0
        t.motionN = if (ok) mh.size else 0
        t.motionInv = if (ok) fi!![0].toFloat() else 0f
        t.motionGrowth = if (ok) (-fi!![1] / fi[0]).toFloat().coerceIn(-10f, 10f) else 0f
        t.motionSe = if (ok) (fi!![2] / fi[0]).toFloat() else Float.POSITIVE_INFINITY // std error of motionGrowth (1/s)
        t.latSlope = if (ok && fq != null) fq[1].toFloat() else 0f
        t.latSe = if (ok && fq != null) fq[2].toFloat() else Float.POSITIVE_INFINITY
        // Box shape change: a car coming out from behind another, entering the frame or turning changes shape; a car
        // that only comes closer keeps it, so its size change is real motion.
        val fa = if (span) lineFit(xs, DoubleArray(mh.size) { (mh[it].lw - mh[it].lh).toDouble() }) else null
        t.aspectSlope = if (ok && fa != null) fa[1].toFloat() else 0f
    }

    /** At display refresh rate: the screen box approaches the prediction exponentially. */
    fun advance(dtMs: Float) = synchronized(lock) {
        val now = clock()
        val a = 1f - kotlin.math.exp(-dtMs.coerceIn(0f, 100f) / displayTau)
        for (t in tracks) {
            val p = predict(t, now + LEAD_MS, tmp)
            t.box.set(
                t.box.left + (p.left - t.box.left) * a,
                t.box.top + (p.top - t.box.top) * a,
                t.box.right + (p.right - t.box.right) * a,
                t.box.bottom + (p.bottom - t.box.bottom) * a
            )
        }
    }

    fun clear() = synchronized(lock) {
        for (t in tracks) {
            t.thumb?.recycle()
            t.bestCrop?.recycle()
        }
        tracks.clear()
    }

    /** Reduces overlapping detections in the same frame to one (the higher score stays). */
    private fun dedupe(detections: List<Detection>): List<Detection> {
        if (detections.size < 2) return detections
        val kept = ArrayList<Detection>(detections.size)
        for (d in detections.sortedByDescending { it.score }) {
            if (kept.none { (!strictClass || it.classId == d.classId) && sameVehicle(it.box, d.box) }) kept.add(d)
        }
        return kept
    }

    /** Merges two tracks that landed on the same vehicle; the settled one (higher hits) stays. */
    private fun mergeDuplicates() {
        if (tracks.size < 2) return
        val drop = HashSet<Track>()
        for (i in tracks.indices) {
            val a = tracks[i]
            if (a in drop) continue
            for (j in i + 1 until tracks.size) {
                val b = tracks[j]
                if (b in drop || !sameVehicle(a.state, b.state)) continue
                if (strictClass && a.classId != b.classId) continue
                val keep = if (a.hits >= b.hits) a else b
                val lose = if (keep === a) b else a
                if (keep.plate == null) keep.plate = lose.plate
                if (keep.colorName == null) keep.colorName = lose.colorName
                if (keep.thumb == null) { keep.thumb = lose.thumb; lose.thumb = null }
                if (lose.bestScore > keep.bestScore) {
                    keep.bestCrop?.recycle()
                    keep.bestCrop = lose.bestCrop
                    keep.bestScore = lose.bestScore
                    keep.bestAt = lose.bestAt
                    lose.bestCrop = null
                }
                for ((k, v) in lose.plateVotes) keep.plateVotes[k] = (keep.plateVotes[k] ?: 0) + v
                for ((k, v) in lose.colorVotes) keep.colorVotes[k] = (keep.colorVotes[k] ?: 0f) + v
                keep.hits = maxOf(keep.hits, lose.hits)
                keep.missed = minOf(keep.missed, lose.missed)
                lose.thumb?.recycle()
                lose.bestCrop?.recycle()
                drop.add(lose)
                if (lose === a) break
            }
        }
        if (drop.isNotEmpty()) tracks.removeAll(drop)
    }

    /** Whether two boxes show the same vehicle (duplicate box / nested part box). */
    private fun sameVehicle(a: RectF, b: RectF): Boolean {
        if (iou(a, b) >= 0.5f) return true
        if (containment(a, b) >= 0.85f) {
            // A small far vehicle can fall inside a close vehicle's box; only boxes
            // of similar size are merged.
            val ratio = minOf(a.width(), b.width()) / maxOf(a.width(), b.width(), 1f)
            return ratio > 0.6f
        }
        return false
    }

    private fun matchScore(a: RectF, b: RectF): Float {
        val i = iou(a, b)
        if (i >= 0.15f) return 2f + i
        val dx = (a.centerX() - b.centerX()) / maxOf(a.width(), b.width(), 1f)
        val dy = (a.centerY() - b.centerY()) / maxOf(a.height(), b.height(), 1f)
        val dist = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val ratio = minOf(a.width(), b.width()) / maxOf(a.width(), b.width(), 1f)
        return if (dist < 0.6f && ratio > 0.6f) 1f - dist else 0f
    }

    private fun iou(a: RectF, b: RectF): Float {
        val ix = maxOf(0f, minOf(a.right, b.right) - maxOf(a.left, b.left))
        val iy = maxOf(0f, minOf(a.bottom, b.bottom) - maxOf(a.top, b.top))
        val inter = ix * iy
        val union = a.width() * a.height() + b.width() * b.height() - inter
        return if (union <= 0f) 0f else inter / union
    }

    private fun containment(a: RectF, b: RectF): Float {
        val ix = maxOf(0f, minOf(a.right, b.right) - maxOf(a.left, b.left))
        val iy = maxOf(0f, minOf(a.bottom, b.bottom) - maxOf(a.top, b.top))
        val small = minOf(a.width() * a.height(), b.width() * b.height())
        return if (small <= 0f) 0f else ix * iy / small
    }
}
