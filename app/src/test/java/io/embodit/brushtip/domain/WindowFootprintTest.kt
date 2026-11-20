package io.embodit.brushtip.domain

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QA #5 q5-1 (profile D9 改·补 / D20) + D9 再补 (总控 2026-11-19): the window opens on the line of sight, pitch
 * included; the S01 sheet, its ghost brush tip and the panel key must not be in its footprint. Opened from level to
 * 15° down they stay straight ahead (±20°); opened 30° down they go lower / nearer and turn at most 30°.
 */
class WindowFootprintTest {
    private val eye = Vec3(0.3f, 1.25f, -0.4f)
    private val keyW = PanelToggle.KEY_W_DP * 0.0005f * 1000f
    private val keyH = PanelToggle.KEY_H_DP * 0.0005f * 1000f
    private val dpM = 0.0008f // what the converter reports; the estimate floors it at the measured 1.75 mm / dp

    private fun est(yaw: Float, pitch: Float, tabs: Boolean = false) = WindowFootprint.estimate(eye, yaw, pitch, dpM, 560f, 480f, tabs)

    /** Horizontal angle (deg) of a point from the head's yaw, as the user sees it. */
    private fun yawFrom(yaw: Float, p: Vec3): Float = wrapDeg(Compass.yawOf(Vec3(p.x - eye.x, 0f, p.z - eye.z)) - yaw)

    @Test
    fun theOldPlacementWasUnderTheWindowWhenOpenedLookingDown() {
        // v0.2.1: sheet 0.6 m out 20° down with the brush tip, key on it; window opened at pitch -30 sits on it
        val e = est(0f, -30f)
        val old = Spot060
        assertTrue(WindowFootprint.overlaps(e, WindowFootprint.subjectPoints(WindowFootprint.welcomeFrame(eye, 0f, old), Hand.RIGHT, keyW, keyH)))
        // and the old 0.6 m / 20° spot is under a level window's lower edge too, so the default had to come down
        assertTrue(WindowFootprint.overlaps(est(0f, 0f), WindowFootprint.subjectPoints(WindowFootprint.welcomeFrame(eye, 0f, old), Hand.RIGHT, keyW, keyH)))
    }

    @Test
    fun levelToFifteenDownStaysStraightAheadAndClear() {
        for (pitch in listOf(30f, 15f, 0f, -5f, -10f, -15f)) for (yaw in listOf(0f, 37f, -120f, 179f)) for (hand in Hand.values()) {
            val e = est(yaw, pitch)
            val (f, spot) = WindowFootprint.placeWelcome(e, eye, yaw, hand, keyW, keyH)
            assertEquals("pitch=$pitch", WindowFootprint.DEFAULT_SPOT, spot)
            val pts = WindowFootprint.subjectPoints(f, hand, keyW, keyH)
            assertFalse("pitch=$pitch yaw=$yaw hand=$hand", WindowFootprint.overlaps(e, pts))
            // the sheet and the brush are straight ahead: every sheet corner within ±20° of the head's yaw
            for (c in f.corners) assertTrue("pitch=$pitch", abs(yawFrom(yaw, f.toWorld(c))) <= 20f)
        }
    }

    @Test
    fun thirtyDownGoesLowerNearerAndTurnsAtMostThirty() {
        for (pitch in listOf(-20f, -25f, -30f)) for (yaw in listOf(0f, 37f, -120f)) for (hand in Hand.values()) {
            val e = est(yaw, pitch)
            val (f, spot) = WindowFootprint.placeWelcome(e, eye, yaw, hand, keyW, keyH)
            assertFalse("pitch=$pitch yaw=$yaw hand=$hand spot=$spot", WindowFootprint.overlaps(e, WindowFootprint.subjectPoints(f, hand, keyW, keyH)))
            assertTrue("spot=$spot", abs(spot.turnDeg) <= WindowFootprint.MAX_TURN_DEG)
            assertTrue("spot=$spot", spot.downDeg >= WindowFootprint.DEFAULT_SPOT.downDeg && spot.downDeg <= WindowFootprint.MAX_DOWN_DEG)
            assertTrue("spot=$spot", spot.distM in 0.35f..0.45f)
            val c = f.pose.center
            assertTrue(abs(yawFrom(yaw, c)) <= WindowFootprint.MAX_TURN_DEG + 0.5f)
        }
        // lowering does it at 30° down: no turn needed
        val (_, s30) = WindowFootprint.placeWelcome(est(0f, -30f), eye, 0f, Hand.RIGHT, keyW, keyH)
        assertEquals(0f, s30.turnDeg, 0f)
    }

    @Test
    fun clearMeansOffTheSideOrWhollyBelowOrAbove() {
        for (pitch in listOf(0f, -15f, -30f)) {
            val e = est(0f, pitch)
            val (f, _) = WindowFootprint.placeWelcome(e, eye, 0f, Hand.RIGHT, keyW, keyH)
            val pts = WindowFootprint.subjectPoints(f, Hand.RIGHT, keyW, keyH)
            val b = WindowFootprint.boxOf(e, pts)!!
            val side = WindowFootprint.sideGapDeg(e, pts) >= WindowFootprint.MARGIN_DEG - 0.01f
            val belowOrAbove = b.wMax <= -e.downDeg - WindowFootprint.V_MARGIN_DEG + 0.01f || b.wMin >= e.upDeg + WindowFootprint.V_MARGIN_DEG - 0.01f
            assertTrue("pitch=$pitch", side || belowOrAbove)
        }
    }

    @Test
    fun theFreeKeyClearsTheWindowToo() {
        for (pitch in listOf(0f, -5f, -10f, -15f, -30f, 30f)) for (tabs in listOf(false, true)) for (hand in Hand.values()) {
            val e = est(10f, pitch, tabs)
            val at = WindowFootprint.placeFreeKey(e, eye, 10f, hand, keyW / 1000f, keyH / 1000f)
            assertFalse("pitch=$pitch", WindowFootprint.overlaps(e, WindowFootprint.freeKeyPoints(eye, at, keyW / 1000f, keyH / 1000f)))
            if (pitch >= WindowFootprint.STAY_PITCH_DEG) assertTrue(abs(yawFrom(10f, at)) <= 1f)
        }
    }

    @Test
    fun noEstimateMeansTheDefaultSpot() {
        val (f, spot) = WindowFootprint.placeWelcome(null, eye, 0f, Hand.RIGHT, keyW, keyH)
        assertEquals(WindowFootprint.DEFAULT_SPOT, spot)
        assertEquals(WindowFootprint.welcomeFrame(eye, 0f), f)
    }

    @Test
    fun theEstimateIsOnTheLineOfSight() {
        val e = est(0f, -30f)
        assertEquals(-1.75f * 0.866f, e.center.z - eye.z, 0.01f)
        assertEquals(-0.875f, e.center.y - eye.y, 0.01f)
        assertEquals(0f, e.up.dot(e.fwd), 1e-4f)
        assertEquals(0.49f, e.halfW, 0.001f) // 280 dp × 1.75 mm
    }

    private companion object {
        /** The v0.2.1 S01 spot: 0.6 m out (0.564 m horizontal), 20° down. */
        val Spot060 = WindowFootprint.Spot(0.564f, 20f, 0f)
    }
}
