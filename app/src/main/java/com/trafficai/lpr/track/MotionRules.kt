package com.trafficai.lpr.track

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** MOVING / STOPPED from our own speed (GPS). Pure Kotlin; the web port is movingByGps in web/tracker.js. */
object MotionRules {
    /** Below this own speed (m/s) we count as standing still (GPS noise at a red light is ~0.5 m/s). */
    const val EGO_STOP = 1.0f
    const val EGO_GO = 2.0f

    /**
     * GPS speed brought to "now": a fix is ~0.5-1 s old when it arrives, so speed + acceleration * age
     * (age capped at 1.5 s), never negative. Below 0.5 m/s it is 0: a phone standing still reads 0.1-0.5 m/s.
     */
    fun speedNow(speedMs: Float, accel: Float, ageS: Float): Float {
        val v = speedMs + accel * ageS.coerceIn(0f, 1.5f)
        return if (v < 0.5f) 0f else v
    }

    /**
     * Tunnel / lost GPS: the last speed is kept while the image says we still move, and falls to 0
     * (time constant 3 s) when it says we stopped.
     */
    fun deadReckon(heldMs: Float, imageMoving: Boolean, dtS: Float): Float =
        if (imageMoving) heldMs else heldMs * kotlin.math.exp(-dtS.coerceIn(0f, 5f) / 3f)

    /** A vehicle is in our lane when its sideways offset from our lane center is under 1.5 m. */
    fun inLane(offsetPx: Float, distM: Float, focalPx: Float): Boolean =
        focalPx > 0f && kotlin.math.abs(offsetPx * distM / focalPx) < 1.5f

    /**
     * Following too close: time gap to the vehicle ahead (distance / our speed) under 2 s (the "2-second
     * rule"), off again above 2.5 s. Only above 30 km/h: in slow traffic short gaps are normal.
     */
    fun headwayClose(wasClose: Boolean, egoMs: Float, distM: Float): Boolean {
        if (egoMs.isNaN() || egoMs < 8.3f || distM <= 0.5f) return false
        val gap = distM / egoMs
        return if (wasClose) gap < 2.5f else gap < 2f
    }

    /** Acceleration between two GPS speeds (m/s^2), smoothed and capped (hard braking is ~8). */
    fun accel(prevAccel: Float, prevSpeed: Float, speed: Float, dtS: Float): Float {
        if (dtS <= 0.05f || dtS > 3f || prevSpeed.isNaN()) return 0f
        val a = ((speed - prevSpeed) / dtS).coerceIn(-8f, 5f)
        return prevAccel * 0.5f + a * 0.5f
    }

    /** Own speed (m/s) above which a vehicle is MOVING; 1.5 m/s: a car crawling in a jam is MOVING. */
    fun movingThreshold(wasMoving: Boolean, egoMs: Float): Float = max(1.5f, 0.35f * egoMs) * (if (wasMoving) 0.7f else 1f)

    /**
     * MOVING / STOPPED from a vehicle's measured motion relative to the camera (m/s: closing in, sideways; std errors
     * from [n] detections) and [still], the motion a still object shows ([closing, sideways]: our own speed seen from
     * the camera, also when the phone is turned away from the way we go; null = unknown).
     * Returns (moving, sure); sure: the own speed is clear of the threshold by k std errors (k larger with few
     * detections) plus an error floor (walking sway, perspective and boxes bumping into each other are not in the fit).
     */
    /** Below this still-motion size (m/s: walking, crawling) only the size of a vehicle's motion is compared. */
    const val WALK_MS = 3f

    fun decide(wasMoving: Boolean, still: FloatArray?, closingMs: Float, closingSe: Float, latMs: Float, latSe: Float, n: Int, gps: Boolean = true): Pair<Boolean, Boolean> {
        if (still == null) return Pair(wasMoving, false)
        // Walking pace without GPS our speed comes from the image and lags (we stop, it still says 2 m/s): a car showing
        // less motion than a parked one would may be parked while we stand. Only a clearly faster one is decided.
        if (!gps && hypot(still[0], still[1]) < WALK_MS && hypot(closingMs, latMs) < hypot(still[0], still[1])) return Pair(wasMoving, false)
        val k = 2f + 4f / maxOf(1, n - 2)
        // At walking speed parked cars are all around us (beside, behind, the phone turned): each shows our speed in a
        // different direction, only its size is the same. Faster, they are in a narrow cone ahead and the direction
        // counts too (a car ahead going twice our speed recedes as fast as a parked one closes in).
        val ss = hypot(still[0], still[1])
        val thr = movingThreshold(wasMoving, ss)
        val own = if (ss < WALK_MS) abs(hypot(closingMs, latMs) - ss) else hypot(closingMs - still[0], latMs - still[1])
        val margin = k * hypot(closingSe, latSe) + 0.2f + 0.05f * hypot(closingMs, latMs)
        // A measurement whose error is large next to itself (a car coming into view, boxes merging) decides nothing.
        val se = hypot(closingSe, latSe)
        return Pair(own > thr, n >= 6 && abs(own - thr) >= margin && se <= 1f + 0.2f * hypot(closingMs, latMs))
    }

    /**
     * The motion a still object shows ([closing, sideways] m/s, null unknown) from clearly measured tracks'
     * [closing, sideways] samples: parked cars all share it. With GPS ([gpsMs]) its size is our speed (cars driving
     * with us do not count), its direction the parked cars' (straight ahead until two agree); without GPS the size is
     * [imageEgoSpeed].
     */
    fun stillMotion(prev: FloatArray?, samples: List<FloatArray>, gpsMs: Float): FloatArray? {
        fun speed(v: FloatArray) = hypot(v[0], v[1])
        val prevSpeed = if (prev != null) speed(prev) else Float.NaN
        val size = if (gpsMs.isNaN()) imageEgoSpeed(prevSpeed, samples.filter { it[0] > 0f }.map { speed(it) }.toFloatArray()) else gpsMs
        if (size.isNaN()) return prev
        if (size < 0.5f) return floatArrayOf(0f, 0f)
        val pool = samples.filter { it[0] > 0f && abs(speed(it) - size) <= maxOf(1f, 0.2f * size + 1f) }
        val dir = if (pool.size >= 2) {
            val c = pool.sumOf { (it[0] / speed(it)).toDouble() }.toFloat()
            val l = pool.sumOf { (it[1] / speed(it)).toDouble() }.toFloat()
            floatArrayOf(c / hypot(c, l), l / hypot(c, l))
        } else if (prev != null && prevSpeed > 0f) floatArrayOf(prev[0] / prevSpeed, prev[1] / prevSpeed) else floatArrayOf(1f, 0f)
        val next = floatArrayOf(dir[0] * size, dir[1] * size)
        if (prev == null || pool.size < 2) return next
        return floatArrayOf(prev[0] * 0.7f + next[0] * 0.3f, prev[1] * 0.7f + next[1] * 0.3f)
    }

    /**
     * No GPS while we move: parked cars all close in at our speed (growth x distance), so our speed is the closing
     * speed most tracks agree on (ties: the faster, a car ahead of us closes slower than a parked one).
     * [prev] NaN = not measured yet; returns [prev] when no track closes in at [EGO_MIN_MS]..40 m/s.
     * ponytail: one parked + one oncoming car is a tie the faster wins; road-surface flow would settle it.
     */
    fun imageEgoSpeed(prev: Float, closings: FloatArray): Float {
        // Once measured, a track closing at under half our speed is a car ahead (braking moves the estimate step by step).
        val lo = if (prev.isNaN()) EGO_MIN_MS else max(EGO_MIN_MS, prev * 0.5f)
        fun mode(min: Float): Pair<Float, Int> {
            val c = closings.filter { it in min..40f }
            var best = Float.NaN; var bestN = 0
            for (a in c) {
                val n = c.count { abs(it - a) <= 0.2f * a + 1f }
                if (n > bestN || (n == bestN && a > best)) { best = a; bestN = n }
            }
            return Pair(best, bestN)
        }
        var (best, bestN) = mode(lo)
        // Nothing near the old value any more (we slowed down a lot, or it was wrong): start again when three cars agree.
        if (best.isNaN() && !prev.isNaN()) { val (b, n) = mode(EGO_MIN_MS); return if (n >= 3) b else prev }
        // A first value or a jump to more than double needs two cars that agree: one alone may be a slower car ahead or noise.
        if (best.isNaN() || (bestN < 2 && (prev.isNaN() || best > prev * 2f))) return prev
        // More than double: the old value came from a car ahead (no parked car seen yet), take the new one at once.
        return if (prev.isNaN() || best > prev * 2f) best else prev * 0.7f + best * 0.3f
    }
    /** Slower closing is a car ahead of us, not a parked one. */
    const val EGO_MIN_MS = 1f

    /** MOVING / STOPPED is first shown after [KNOW_MS] of track history (too little data before). */
    const val KNOW_MS = 400L
    /** The shown label changes only after a sure raw decision has disagreed with it for [SWITCH_MS]: a blip never shows. */
    const val SWITCH_MS = 700L
    /** Box shape change (|ln(w/h)| per s) above which size changes are not taken as motion. */
    const val ASPECT_MAX = 0.25f
    /** Hand-held, MOVING shows only after a sure MOVING decision held this long (see VehicleTracker.motion). */
    const val MOVING_HOLD_MS = 1000L

    /** Since when the raw decision disagrees with the shown one; 0 while they agree. */
    fun pendingSince(shown: Boolean, raw: Boolean, since: Long, now: Long): Long =
        if (raw == shown) 0L else if (since == 0L) now else since

    fun shouldSwitch(since: Long, now: Long): Boolean = since != 0L && now - since >= SWITCH_MS
}
