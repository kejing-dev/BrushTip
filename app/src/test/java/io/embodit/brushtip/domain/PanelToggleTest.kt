package io.embodit.brushtip.domain

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.2.1 gate C (profile D10 re-offence): the panel key opens / hides the window from every lifecycle state, whatever
 * the head does, and the key sits by the paper where nothing else is.
 */
class PanelToggleTest {
    @Test
    fun keyActsFromEveryWindowState() {
        assertEquals(PanelToggle.Act.OPEN, PanelToggle.actionFor("never"))
        assertEquals(PanelToggle.Act.OPEN, PanelToggle.actionFor("ON_DESTROY"))
        assertEquals(PanelToggle.Act.RESTORE, PanelToggle.actionFor("ON_STOP"))
        for (s in listOf("ON_CREATE", "ON_START", "ON_RESUME", "ON_PAUSE")) assertEquals(s, PanelToggle.Act.HIDE, PanelToggle.actionFor(s))
    }

    @Test
    fun twoPressesComeBackToTheSameState() {
        // a press from open hides (ON_STOP), the next one restores; from closed it opens
        val after = mapOf(PanelToggle.Act.HIDE to "ON_STOP", PanelToggle.Act.RESTORE to "ON_RESUME", PanelToggle.Act.OPEN to "ON_RESUME")
        for (start in listOf("ON_RESUME", "ON_STOP")) {
            val one = after.getValue(PanelToggle.actionFor(start))
            val two = after.getValue(PanelToggle.actionFor(one))
            assertEquals(start, two)
        }
        assertTrue(PanelToggle.isOpen(after.getValue(PanelToggle.actionFor("ON_DESTROY"))))
    }

    @Test
    fun theKeyNeverDependsOnHeadPitch() {
        // the action is a function of the window state only: there is no head input to the decision at all
        val m = PanelToggle::class.java.declaredMethods.first { it.name == "actionFor" }
        assertEquals(1, m.parameterCount)
    }

    private val wmm = PanelToggle.KEY_W_DP * 0.5f
    private val hmm = PanelToggle.KEY_H_DP * 0.5f

    private data class R(val x0: Float, val x1: Float, val y0: Float, val y1: Float) {
        fun overlaps(o: R) = x0 < o.x1 && o.x0 < x1 && y0 < o.y1 && o.y0 < y1
    }

    private fun footprint(c: Mm, wmm: Float, hmm: Float): R {
        val d = hmm * cos(Math.toRadians(PlatePlacement.TILT_DEG.toDouble())).toFloat()
        return R(c.x - wmm / 2, c.x + wmm / 2, c.y - d / 2, c.y + d / 2)
    }

    @Test
    fun keyIsBesideThePaperAndClearOfThePlates() {
        for (preset in SheetPreset.values()) for (hand in Hand.values()) {
            val f = PaperFrame(PaperPose(Vec3(0f, 0.78f, -0.45f), Math.PI.toFloat()), preset.w, preset.h)
            val key = footprint(PanelToggle.onFrame(f, hand, wmm, hmm).first, wmm, hmm)
            val paper = R(-preset.w / 2, preset.w / 2, -preset.h / 2, preset.h / 2)
            assertFalse("$preset $hand covers paper", key.overlaps(paper))
            val stroke = PlatePlacement.strokePlate(f, hand, 180f, 76f).first.let { footprint(it, 180f, 76f) }
            assertFalse("$preset $hand stroke plate", key.overlaps(stroke))
            val hint = PlatePlacement.hintPlate(f, 44f).first.let { footprint(it, 180f, 44f) }
            assertFalse("$preset $hand hint plate", key.overlaps(hint))
            // away from the writing hand
            val sign = if (hand == Hand.RIGHT) 1f else -1f
            assertTrue(sign * (key.x0 + key.x1) < 0f)
        }
    }

    @Test
    fun keyClearOfTheWatchPlate() {
        for (hand in Hand.values()) {
            val f = PaperFrame(PaperPose(Vec3(0f, 0.78f, -0.45f), Math.PI.toFloat()), 240f, 240f)
            val key = footprint(PanelToggle.onFrame(f, hand, wmm, hmm, near = true).first, wmm, hmm)
            val watch = PlatePlacement.watchPlate(hand, 280f, 76f).first.let { footprint(it, 280f, 76f) }
            assertFalse("$hand watch plate", key.overlaps(watch))
            // nearer the eyes than the Watch plate, so the plate never stands between the eyes and the key
            assertTrue("$hand key nearer", key.y1 < watch.y0)
            // the inkstone (hand side) and the brush rest (far edge) are elsewhere
            val sign = if (hand == Hand.RIGHT) 1f else -1f
            assertTrue(sign * (key.x0 + key.x1) < 0f && key.y1 < 0f)
        }
    }

    @Test
    fun keyIsBigEnoughAndBelowTheEyes() {
        // 64 dp key = 32 mm: >= 2 deg at the paper distance; the key centre <= 40 deg below the eyes (D14), seated and standing
        val eyeSeated = Vec3(0f, 1.2f, 0f)
        val f = PaperFrame(PaperPose(Vec3(0f, 0.78f, -0.45f), Math.PI.toFloat()), 210f, 297f)
        val (mm, up) = PanelToggle.onFrame(f, Hand.RIGHT, wmm, hmm)
        val c = f.toWorld(mm, up)
        val d = c - eyeSeated
        val dist = d.length
        val keyDeg = Math.toDegrees(2 * atan2(0.016, dist.toDouble()))
        assertTrue("key $keyDeg deg", keyDeg >= 2.0)
        val below = Math.toDegrees(atan2(-d.y.toDouble(), sqrt((d.x * d.x + d.z * d.z).toDouble())))
        assertTrue("below $below", below in 0.0..40.0)
        // the free-standing key: 0.55 m ahead, 0.31 m down = 29 deg below
        val free = Math.toDegrees(atan2(PanelToggle.AHEAD_DOWN_M.toDouble(), PanelToggle.AHEAD_M.toDouble()))
        assertTrue(free in 10.0..40.0)
    }

    @Test
    fun freeKeyComesBackOnlyWhenOutOfView() {
        val head = Vec3(0f, 1.2f, 0f)
        val ahead = Vec3(0f, 0.9f, -0.55f)
        assertFalse(PanelToggle.needsReplace(ahead, head, 0f))
        assertFalse(PanelToggle.needsReplace(ahead, head, 60f))
        assertTrue(PanelToggle.needsReplace(ahead, head, 90f))
        assertTrue(PanelToggle.needsReplace(ahead, head, 180f))
        assertTrue(PanelToggle.needsReplace(ahead, Vec3(0f, 1.2f, 1.5f), 0f))
        // looking up or down changes nothing: only yaw is passed in
        for (yaw in listOf(-60f, -30f, 0f, 30f, 60f)) assertFalse(PanelToggle.needsReplace(ahead, head, yaw))
    }

    @Suppress("unused")
    private fun unused() = abs(sin(0.0))
}
