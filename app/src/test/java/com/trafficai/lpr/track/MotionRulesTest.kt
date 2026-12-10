package com.trafficai.lpr.track

import org.junit.Assert.assertEquals
import org.junit.Test

/** Same cases as the movingByGps check in web/test.mjs. */
class MotionRulesTest {
    private fun m(was: Boolean, ego: Float, growth: Float, dist: Float, vx: Float = 0f, off: Float = 0f) =
        MotionRules.movingByGps(was, ego, growth, dist, vx, off, 1000f)

    @Test fun parkedAheadIsStopped() = assertEquals(false, m(false, 15f, 0.75f, 20f))
    @Test fun parkedWithDistanceErrorIsStopped() = assertEquals(false, m(false, 15f, 0.75f, 24f))
    @Test fun carDrivingWithUsIsMoving() = assertEquals(true, m(false, 15f, 0f, 20f))
    @Test fun slowerCarAheadIsMoving() = assertEquals(true, m(false, 15f, 0.4f, 20f))
    @Test fun oncomingCarIsMoving() = assertEquals(true, m(false, 15f, 25f / 30f, 30f))
    // Parked at the curb, 300 px right of center: it slides outward exactly as the expansion predicts.
    @Test fun parkedAtCurbIsStopped() = assertEquals(false, m(false, 15f, 0.75f, 20f, vx = 0.225f, off = 300f))
    // Crossing at 8 m/s, 20 m ahead: 400 px/s across the image.
    @Test fun crossingCarIsMoving() = assertEquals(true, m(false, 15f, 0.75f, 20f, vx = 0.4f))
    @Test fun ownSpeedOfCarWithUs() = assertEquals(15f, MotionRules.ownSpeed(15f, 0f, 20f, 0f, 0f, 1000f), 0.01f)
    @Test fun ownSpeedOfParkedCar() = assertEquals(0f, MotionRules.ownSpeed(15f, 0.75f, 20f, 0.225f, 300f, 1000f), 0.01f)
    @Test fun ownSpeedOfOncomingCar() = assertEquals(10f, MotionRules.ownSpeed(15f, 25f / 30f, 30f, 0f, 0f, 1000f), 0.01f)
    @Test fun speedNowMakesUpForFixAge() = assertEquals(12f, MotionRules.speedNow(10f, 2f, 1f), 0.01f)
    @Test fun speedNowCapsAge() = assertEquals(13f, MotionRules.speedNow(10f, 2f, 5f), 0.01f)
    @Test fun speedNowStandingStillIsZero() = assertEquals(0f, MotionRules.speedNow(0.3f, 0f, 0.5f), 0f)
    @Test fun speedNowNeverNegative() = assertEquals(0f, MotionRules.speedNow(2f, -8f, 1f), 0f)
    @Test fun accelSmoothed() = assertEquals(1f, MotionRules.accel(0f, 10f, 12f, 1f), 0.01f)
    @Test fun accelResetAfterGap() = assertEquals(0f, MotionRules.accel(1f, 10f, 20f, 5f), 0f)
    @Test fun tunnelHoldsSpeedWhileMoving() = assertEquals(20f, MotionRules.deadReckon(20f, true, 1f), 0f)
    @Test fun tunnelSpeedFallsWhenStopped() = assertEquals(20f * kotlin.math.exp(-1f), MotionRules.deadReckon(20f, false, 3f), 0.01f)
    @Test fun inLaneAhead() = assertEquals(true, MotionRules.inLane(30f, 20f, 1000f))
    @Test fun nextLaneIsNotOurs() = assertEquals(false, MotionRules.inLane(175f, 20f, 1000f))
    @Test fun headwayTooClose() = assertEquals(true, MotionRules.headwayClose(false, 20f, 30f))
    @Test fun headwayFine() = assertEquals(false, MotionRules.headwayClose(false, 20f, 45f))
    @Test fun headwayHysteresis() = assertEquals(true, MotionRules.headwayClose(true, 20f, 45f))
    @Test fun headwayNotInSlowTraffic() = assertEquals(false, MotionRules.headwayClose(false, 5f, 3f))
    @Test fun hysteresisKeepsMoving() = assertEquals(true, m(true, 15f, 0.55f, 20f))
    // No GPS: our speed from the fastest closing track (a parked car), at least 3 m/s.
    @Test fun imageEgoFollowsClosing() = assertEquals(3.4f, MotionRules.imageEgoSpeed(3f, 5f), 0.01f)
    @Test fun imageEgoFloor() = assertEquals(3f, MotionRules.imageEgoSpeed(3f, 0f), 0.01f)
    // City at ~4 m/s: a car 9 m ahead closing at 0.7 m/s is driving (was STOPPED with the fixed growth threshold).
    @Test fun slightlySlowerCarNoGpsIsMoving() = assertEquals(true, m(false, 4f, 0.7f / 9f, 9f))
    @Test fun parkedCarNoGpsIsStopped() = assertEquals(false, m(false, 4f, 4f / 9f, 9f))
}
