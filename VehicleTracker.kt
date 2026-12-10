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
    var moving = false
    var distanceM = 0f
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
    /** Raw detections (time ms, ln width, ln height) of the last [GROWTH_WINDOW_MS]: growth is their slope. */
    val sizeHist = ArrayDeque<Triple<Long, Float, Float>>()
    /** Confirmation counter (STOP sign color check). */
    var verifyHits = 0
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
    /** Our own speed from GPS (m/s), NaN when unknown; with it MOVING / STOPPED uses [MotionRules]. */
    @Volatile var egoSpeed = Float.NaN
    /** Focal length (frame px, zoom included) and frame center x, for [MotionRules]. */
    @Volatile var focalPx = 0f
    @Volatile var frameCx = 0f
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
            t.classId = d.classId
            t.classVotes[d.classId] = d.score
            updateGrowth(t, d, frameTime) // the first detection counts for the approach rate too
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
        updateGrowth(t, d, frameTime)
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
        val speed = Math.hypot(t.vx.toDouble(), t.vy.toDouble()) * 1000.0 // px/s
        // Hysteresis: the moving/stopped label must not flicker around the threshold.
        // A box that grows or shrinks (approaching/receding) also counts as moving.
        val ref = maxOf(t.state.width(), 40f)
        val ego = egoSpeed
        // GPS: the vehicle's own speed (also at a standstill: then it is just its image motion in metres).
        t.speedMs = if (ego.isNaN() || focalPx <= 0f || t.sizeHist.size < 3 || t.distanceM <= 0.5f) Float.NaN else {
            val v = MotionRules.ownSpeed(ego, t.growth, t.distanceM, t.vx, t.state.centerX() - frameCx, focalPx)
            if (t.speedMs.isNaN()) v else t.speedMs * 0.7f + v * 0.3f
        }
        t.moving = if (egoMoving && !ego.isNaN() && focalPx > 0f) {
            // GPS: the vehicle's own speed from our speed, its growth and distance (see MotionRules).
            // Until the growth and distance are known the label stays as it was.
            if (t.sizeHist.size < 3 || t.distanceM <= 0.5f) t.moving
            else MotionRules.movingByGps(t.moving, ego, t.growth, t.distanceM, t.vx, t.state.centerX() - frameCx, focalPx)
        } else if (egoMoving) {
            // While we move, image velocity is relative: a vehicle moving with us stays in place,
            // a parked vehicle approaches us fast (box grows) and slides to the edge.
            // ponytail: growth threshold only; an oncoming vehicle in the other lane may read as "stopped".
            // Thresholds for the regression growth (low noise): walking toward a car 8 m away is ~0.17/s.
            if (t.moving) t.growth < 0.08f else t.growth < 0.03f
        } else {
            val approach = kotlin.math.abs(t.growth)
            if (t.moving) speed > ref * 0.07f || approach > 0.08f
            else speed > ref * 0.15f || approach > 0.18f
        }
    }

    /**
     * Growth = least-squares slope of ln(size) over the last [GROWTH_WINDOW_MS] of raw detections.
     * A single box that jumps ±15% (occlusion, detector noise) cannot fake an approaching vehicle.
     * Width and height separately, the larger slope wins: a close vehicle cut at the frame edge stops widening.
     */
    private fun updateGrowth(t: Track, d: Detection, frameTime: Long) {
        val h = t.sizeHist
        if (h.isNotEmpty() && frameTime - h.last().first > 600L) h.clear()
        if (d.box.width() < 1f || d.box.height() < 1f) return
        h.addLast(Triple(frameTime, kotlin.math.ln(d.box.width()), kotlin.math.ln(d.box.height())))
        while (frameTime - h.first().first > GROWTH_WINDOW_MS) h.removeFirst()
        if (h.size < 3 || frameTime - h.first().first < 200L) { t.growth = 0f; return }
        var sx = 0.0; var sxx = 0.0; var sw = 0.0; var sxw = 0.0; var sh = 0.0; var sxh = 0.0
        for ((at, lw, lh) in h) {
            val x = (at - frameTime) / 1000.0
            sx += x; sxx += x * x; sw += lw; sxw += x * lw; sh += lh; sxh += x * lh
        }
        val n = h.size
        val den = n * sxx - sx * sx
        if (den <= 1e-9) return
        val gw = (n * sxw - sx * sw) / den
        val gh = (n * sxh - sx * sh) / den
        t.growth = maxOf(gw, gh).toFloat().coerceIn(-3f, 3f)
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
