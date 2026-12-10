package com.trafficai.lpr.track

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same cases as the MOVING / STOPPED rule check in web/test.mjs. */
class MotionRulesTest {
    /** Our speed [ego] with the camera looking ahead, a car's closing and sideways speed (m/s). */
    private fun m(was: Boolean, ego: Float, closing: Float, lat: Float = 0f) =
        MotionRules.decide(was, floatArrayOf(ego, 0f), closing, 0.2f, lat, 0.2f, 10).first
    private fun sure(was: Boolean, ego: Float, closing: Float, lat: Float, se: Float, n: Int) =
        MotionRules.decide(was, if (ego.isNaN()) null else floatArrayOf(ego, 0f), closing, se, lat, se, n).second
    private fun near(want: FloatArray, got: FloatArray?) =
        assertTrue("${got?.toList()}", got != null && kotlin.math.hypot(got[0] - want[0], got[1] - want[1]) < 0.3f)

    @Test fun parkedAheadIsStopped() = assertEquals(false, m(false, 15f, 15f))
    @Test fun parkedWithDistanceErrorIsStopped() = assertEquals(false, m(false, 15f, 18f))
    @Test fun carDrivingWithUsIsMoving() = assertEquals(true, m(false, 15f, 0f))
    @Test fun slowerCarAheadIsMoving() = assertEquals(true, m(false, 15f, 8f))
    @Test fun oncomingCarIsMoving() = assertEquals(true, m(false, 15f, 25f))
    @Test fun crossingCarIsMoving() = assertEquals(true, m(false, 15f, 15f, 8f))
    @Test fun hysteresisKeepsMoving() = assertEquals(true, m(true, 15f, 11f))
    @Test fun walkingPastParkedCar() = assertEquals(false, m(false, 1.4f, 1.4f))
    @Test fun standingStillParkedCar() = assertEquals(false, m(false, 0f, 0f))
    @Test fun standingStillCarDrivingAway() = assertEquals(true, m(false, 0f, -6f))
    @Test fun standingStillBoxDrift() = assertEquals(false, m(false, 0f, 0f, 1f))
    @Test fun stillMotionUnknownNeverSure() = assertEquals(false, sure(false, Float.NaN, 0f, 8f, 0.3f, 10))
    // Phone turned 40 degrees while walking: a parked car slides sideways like everything still does.
    @Test fun phoneTurnedParkedCar() = assertEquals(false, MotionRules.decide(false, floatArrayOf(1.07f, -0.9f), 1.1f, 0.2f, -0.85f, 0.2f, 10).first)
    @Test fun walkingParkedBehind() = assertEquals(false, MotionRules.decide(false, floatArrayOf(1.4f, 0f), -1.4f, 0.2f, 0f, 0.2f, 10).first) // walking: parked car beside / behind recedes
    @Test fun walkingParkedSide() = assertEquals(false, MotionRules.decide(false, floatArrayOf(1.4f, 0f), 0.3f, 0.2f, 1.35f, 0.2f, 10).first) // walking: parked car at the side passes sideways
    @Test fun walkingCrossingCar() = assertEquals(true, MotionRules.decide(false, floatArrayOf(1.4f, 0f), 1f, 0.2f, 8f, 0.2f, 10).first) // walking: car crossing at 8 m/s
    @Test fun walkingCarDrivingAway() = assertEquals(true, MotionRules.decide(false, floatArrayOf(1.4f, 0f), -7f, 0.2f, 0f, 0.2f, 10).first) // walking: car driving away
    @Test fun walkingNoGpsSlowerUndecided() = assertEquals(false, MotionRules.decide(false, floatArrayOf(2.2f, 0f), 0.1f, 0.2f, 0.1f, 0.2f, 20, false).second)
    @Test fun imageEgoWrongHighDropped() = assertEquals(1.6f, MotionRules.imageEgoSpeed(20f, floatArrayOf(1.5f, 1.4f, 1.6f)), 0.01f)
    @Test fun imageEgoTwoSlowNoReset() = assertEquals(20f, MotionRules.imageEgoSpeed(20f, floatArrayOf(5f, 5.2f)), 0.01f)
    @Test fun imageEgoOneNoisyFast() = assertEquals(1.4f, MotionRules.imageEgoSpeed(1.4f, floatArrayOf(9f)), 0.01f)
    @Test fun thresholdScalesWithSpeed() = assertEquals(7f, MotionRules.movingThreshold(false, 20f), 0.01f)
    @Test fun tooCloseToCall() = assertEquals(false, sure(false, 20f, 14f, 0f, 0.4f, 10))
    @Test fun clearlyStopped() = assertEquals(true, sure(false, 20f, 18f, 0f, 0.4f, 10))
    @Test fun fiveDetectionsNeverSure() = assertEquals(false, sure(false, 20f, 18f, 0f, 0.4f, 5))
    // What a still object looks like from the camera.
    @Test fun stillGpsParkedCarsGiveDirection() =
        near(floatArrayOf(15f, 0.25f), MotionRules.stillMotion(null, listOf(floatArrayOf(15f, 0f), floatArrayOf(14.8f, 0.5f), floatArrayOf(0f, 0f)), 15f))
    @Test fun stillGpsWalkingPhoneTurned() =
        near(floatArrayOf(1.08f, -0.89f), MotionRules.stillMotion(null, listOf(floatArrayOf(1.07f, -0.9f), floatArrayOf(1.1f, -0.88f)), 1.4f))
    @Test fun stillGpsStraightAhead() = near(floatArrayOf(15f, 0f), MotionRules.stillMotion(null, emptyList(), 15f))
    @Test fun stillGpsStandingStill() = near(floatArrayOf(0f, 0f), MotionRules.stillMotion(null, listOf(floatArrayOf(3f, 0f), floatArrayOf(3f, 0f)), 0.2f))
    @Test fun stillNoGpsParkedAgree() =
        near(floatArrayOf(12.1f, 0.15f), MotionRules.stillMotion(null, listOf(floatArrayOf(12f, 0f), floatArrayOf(12.2f, 0.3f), floatArrayOf(0.5f, 0f)), Float.NaN))
    @Test fun stillNoGpsOneCarAlone() = assertNull(MotionRules.stillMotion(null, listOf(floatArrayOf(25f, 0f)), Float.NaN))
    // No GPS: our speed is the closing speed most tracks agree on (parked cars), ties to the faster.
    @Test fun imageEgoOneCarAlone() = assertEquals(true, MotionRules.imageEgoSpeed(Float.NaN, floatArrayOf(25f)).isNaN())
    @Test fun imageEgoParkedOutvoteOncoming() = assertEquals(12f, MotionRules.imageEgoSpeed(Float.NaN, floatArrayOf(12f, 12f, 24f)), 0.01f)
    @Test fun imageEgoTieToFaster() = assertEquals(25.5f, MotionRules.imageEgoSpeed(Float.NaN, floatArrayOf(25f, 25.5f, 5f, 5.5f)), 0.01f)
    @Test fun imageEgoOnlyCarsAhead() = assertEquals(true, MotionRules.imageEgoSpeed(Float.NaN, floatArrayOf(0.5f, 0.8f)).isNaN())
    @Test fun imageEgoSmoothed() = assertEquals(13f, MotionRules.imageEgoSpeed(10f, floatArrayOf(20f)), 0.01f)
    @Test fun imageEgoIgnoresCarAhead() = assertEquals(30f, MotionRules.imageEgoSpeed(30f, floatArrayOf(2f)), 0.01f)
    @Test fun imageEgoJumpsToFirstParked() = assertEquals(30f, MotionRules.imageEgoSpeed(2f, floatArrayOf(30f, 29.5f)), 0.01f)
    @Test fun crawlingParkedStopped() = assertEquals(false, m(false, MotionRules.imageEgoSpeed(Float.NaN, floatArrayOf(2f, 2.1f, 0.3f)), 2f))
    // Shown label: a disagreement must hold SWITCH_MS before it shows.
    @Test fun pendingStarts() = assertEquals(5000L, MotionRules.pendingSince(true, false, 0L, 5000L))
    @Test fun pendingKeepsStart() = assertEquals(5000L, MotionRules.pendingSince(true, false, 5000L, 5400L))
    @Test fun pendingClearsWhenAgreeing() = assertEquals(0L, MotionRules.pendingSince(true, true, 5000L, 5400L))
    @Test fun blipDoesNotSwitch() = assertEquals(false, MotionRules.shouldSwitch(5000L, 5300L))
    @Test fun heldDisagreementSwitches() = assertEquals(true, MotionRules.shouldSwitch(5000L, 6000L))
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
}
