package io.embodit.brushtip.domain

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QA #5 q5-1 (profile D9 改·补 / D20): the window opens on the line of sight, pitch included; the S01 sheet, its ghost
 * brush and the panel key must not be in its footprint, whether it opened level, 30° down or 30° up.
 */
class WindowFootprintTest {
    private val eye = Vec3(0.3f, 1.25f, -0.4f)
    private val keyW = PanelToggle.KEY_W_DP * 0.0005f * 1000f
    private val keyH = PanelToggle.KEY_H_DP * 0.0005f * 1000f
    private val dpM = 0.0008f // what the converter reports; the estimate floors it at the measured 1.75 mm / dp

    private fun est(yaw: Float, pitch: Float, tabs: Boolean = false) = WindowFootprint.estimate(eye, yaw, pitch, dpM, 560f, 480f, tabs)

    @Test
    fun theOldPlacementWasUnderTheWindowWhenOpenedLookingDown() {
        // the v0.2.1 layout: sheet straight ahead 20° down, key 0.55 m out 0.31 m down; window opened at pitch -30
        val e = est(0f, -30f)
        assertTrue(WindowFootprint.overlaps(e, WindowFootprint.subjectPoints(WindowFootprint.welcomeFrame(eye, 0f), Hand.RIGHT, keyW, keyH)))
        val key = WindowFootprint.freeKeyAt(eye, 0f)
        assertTrue(WindowFootprint.overlaps(e, WindowFootprint.freeKeyPoints(eye, key, keyW / 1000f, keyH / 1000f)))
    }

    @Test
    fun sheetBrushAndKeyClearTheWindowLevelDownAndUp() {
        for (pitch in listOf(0f, -30f, 30f, -15f, 15f, -45f)) for (yaw in listOf(0f, 37f, -120f, 179f)) for (hand in Hand.values()) {
            val e = est(yaw, pitch)
            val (f, off) = WindowFootprint.placeWelcome(e, eye, yaw, hand, keyW, keyH)
            val pts = WindowFootprint.subjectPoints(f, hand, keyW, keyH)
            assertFalse("pitch=$pitch yaw=$yaw hand=$hand off=$off", WindowFootprint.overlaps(e, pts))
            val b = WindowFootprint.boxOf(e, pts)!!
            // clear means: ≥ 10° off the window's side edge, or wholly above / below it (controls included) by ≥ V_MARGIN_DEG
            val side = WindowFootprint.sideGapDeg(e, pts) >= WindowFootprint.MARGIN_DEG - 0.01f
            val belowOrAbove = b.wMax <= -e.downDeg - WindowFootprint.V_MARGIN_DEG + 0.01f || b.wMin >= e.upDeg + WindowFootprint.V_MARGIN_DEG - 0.01f
            assertTrue("pitch=$pitch yaw=$yaw hand=$hand", side || belowOrAbove)
            // still a comfortable sheet: 0.6 m out, 20° down, within reach of a head turn
            val d = f.pose.center - eye
            assertEquals(0.564f, Vec3(d.x, 0f, d.z).length, 0.01f)
            assertTrue("off=$off", abs(off) <= 60f)
        }
    }

    @Test
    fun openedLookingUpTheSheetStaysStraightAhead() {
        val (_, off) = WindowFootprint.placeWelcome(est(0f, 30f), eye, 0f, Hand.RIGHT, keyW, keyH)
        assertEquals(0f, off, 0f)
    }

    @Test
    fun theSheetMovesAwayFromTheWritingHand() {
        // Compass yaw + = to the user's left; a right-hander's sheet goes left so the key (left far corner) is outermost
        val (_, r) = WindowFootprint.placeWelcome(est(0f, -30f), eye, 0f, Hand.RIGHT, keyW, keyH)
        val (_, l) = WindowFootprint.placeWelcome(est(0f, -30f), eye, 0f, Hand.LEFT, keyW, keyH)
        assertTrue("r=$r", r > 0f)
        assertTrue("l=$l", l < 0f)
        assertEquals(r, -l, 0.5f)
    }

    @Test
    fun theFreeKeyClearsTheWindowToo() {
        for (pitch in listOf(0f, -30f, 30f)) for (tabs in listOf(false, true)) for (hand in Hand.values()) {
            val e = est(10f, pitch, tabs)
            val at = WindowFootprint.placeFreeKey(e, eye, 10f, hand, keyW / 1000f, keyH / 1000f)
            assertFalse("pitch=$pitch", WindowFootprint.overlaps(e, WindowFootprint.freeKeyPoints(eye, at, keyW / 1000f, keyH / 1000f)))
        }
    }

    @Test
    fun noEstimateMeansStraightAhead() {
        val (f, off) = WindowFootprint.placeWelcome(null, eye, 0f, Hand.RIGHT, keyW, keyH)
        assertEquals(0f, off, 0f)
        assertEquals(WindowFootprint.welcomeFrame(eye, 0f), f)
    }

    @Test
    fun theEstimateIsOnTheLineOfSight() {
        val e = est(0f, -30f)
        // centre 1.75 m out along a 30°-down line of sight; the window's up is square to it (it leans back 30°)
        assertEquals(-1.75f * 0.866f, e.center.z - eye.z, 0.01f)
        assertEquals(-0.875f, e.center.y - eye.y, 0.01f)
        assertEquals(0f, e.up.dot(e.fwd), 1e-4f)
        assertEquals(0.49f, e.halfW, 0.001f) // 280 dp × 1.75 mm
    }
}
