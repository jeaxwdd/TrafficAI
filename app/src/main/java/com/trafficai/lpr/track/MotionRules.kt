package com.trafficai.lpr.track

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

    /**
     * While we drive, a still object's image expands around the frame center at the rate
     * egoSpeed / distance: its box grows by that rate and its center slides outward by offset * growth.
     * What is left over is the object's own motion:
     * - along our heading: egoSpeed - growth * distance (0 for a parked car, our speed for a car driving with us)
     * - across it: leftover image speed * distance / focal
     * [vxPxPerMs] must be camera-shift compensated (the tracker's velocity is), so hand shake and turning cancel out.
     * ponytail: distance comes from the box width (±25%), so the threshold scales with our speed.
     */
    fun ownSpeed(egoMs: Float, growth: Float, distM: Float, vxPxPerMs: Float, offsetPx: Float, focalPx: Float): Float {
        val along = egoMs - growth * distM
        val across = (vxPxPerMs * 1000f - offsetPx * growth) * distM / focalPx
        return hypot(along, across)
    }

    fun movingByGps(
        wasMoving: Boolean, egoMs: Float, growth: Float, distM: Float,
        vxPxPerMs: Float, offsetPx: Float, focalPx: Float
    ): Boolean {
        val own = ownSpeed(egoMs, growth, distM, vxPxPerMs, offsetPx, focalPx)
        val on = max(2.5f, 0.35f * egoMs)
        return if (wasMoving) own > on * 0.7f else own > on
    }

    /**
     * No GPS while we move: a parked car closes in at our own speed (growth x distance), so the fastest
     * closing track is our speed. Smoothed; at least 3 m/s (we are moving), at most 20 m/s.
     * ponytail: max closing, an oncoming car inflates it briefly; a quantile if that shows up.
     */
    fun imageEgoSpeed(prev: Float, maxClosingMs: Float): Float = prev * 0.8f + maxClosingMs.coerceIn(3f, 20f) * 0.2f
}
