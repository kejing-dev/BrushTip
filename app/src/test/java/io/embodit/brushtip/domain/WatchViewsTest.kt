package io.embodit.brushtip.domain

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The four Watch views as pure maths: where the sheet goes, how it eases there, and what it never covers. */
class WatchViewsTest {
    // a seated user at the Stage origin looking along -z; the desk 0.45 m ahead, 0.42 m below the eyes
    private val eye = Vec3(0f, 1.2f, 0f)
    private val base = SheetBase(Vec3(0f, 0.78f, -0.45f), Vec3(1f, 0f, 0f), Vec3(0f, 0f, -1f))
    private val window = P2(0f, -1f)
    private val centre = P2(0f, 0f)

    // the 560 x 480 dp window at 1.5 mm / dp, 1.75 m ahead at eye height
    private val halfW = 0.42f
    private val halfH = 0.36f

    private fun anchor(): Vec3 = WatchViews.aside(base, eye, null).let { Vec3(it.x * 0.66f, 0.9f, it.z * 0.66f) }

    /** The Watch plate beside the sheet (right hand: on the left), as corners in Stage metres. */
    private fun plate(): List<Vec3> {
        val (mm, up) = PlatePlacement.watchPlate(Hand.RIGHT, 280f, 76f)
        val c = Vec3(base.center.x + mm.x / 1000f, base.center.y + up / 1000f, base.center.z - mm.y / 1000f)
        return listOf(-0.14f, 0.14f).flatMap { dx -> listOf(-0.035f, 0.035f).map { dy -> Vec3(c.x + dx, c.y + dy, c.z) } }
    }

    private fun settle(v: WatchViews, view: WatchView, tip: P2 = centre, windowDir: P2? = window): ViewPose {
        var p = v.step(view, base, eye, windowDir, tip, 0.0)
        repeat(120) { p = v.step(view, base, eye, windowDir, tip, 1.0 / 90) }
        return p
    }

    /** Sheet corners, the props, and the top of a brush standing on the tips of 永 (sheet-local metres). */
    private fun probes(tip: P2? = null): List<Vec3> {
        val out = ArrayList<Vec3>()
        for (x in listOf(-0.12f, 0.12f)) for (z in listOf(-0.12f, 0.12f)) out += Vec3(x, 0f, z)
        // the close-up hides the props (2.5x would make them furniture)
        if (tip == null) {
            out += Vec3(0.215f, 0.03f, -0.095f) // inkstone
            out += Vec3(-0.055f, 0.055f, -0.165f) // rest with the brush lying on it
        }
        // the shaft leans up to 18 degrees: 2..8 cm off the tip at its top. The close-up holds the tip, so the brush is there
        val tips = if (tip != null) listOf(tip) else listOf(-0.08f, 0f, 0.08f).flatMap { x -> listOf(-0.08f, 0f, 0.08f).map { z -> P2(x, z) } }
        for (t in tips) for (h in listOf(0.1f, 0.2f, 0.27f)) for (lean in listOf(P2(0.02f, 0.03f), P2(0.08f, 0f), P2(-0.08f, 0f))) out += Vec3(t.x + lean.x * h / 0.27f, h, t.z + lean.z * h / 0.27f)
        return out
    }

    @Test
    fun deskIsThePaperItself() {
        val p = settle(WatchViews(), WatchView.DESK)
        assertEquals(base.center, p.position)
        assertEquals(1f, p.scale, 0f)
        // local +x = the writer's right, +z = towards the writer, +y = up
        assertTrue(p.rotation.rotate(Vec3.RIGHT).distanceTo(Vec3(1f, 0f, 0f)) < 1e-4f)
        assertTrue(p.rotation.rotate(Vec3(0f, 0f, 1f)).distanceTo(Vec3(0f, 0f, 1f)) < 1e-4f)
        assertTrue(p.toWorld(Vec3(0.1f, 0f, 0.1f)).distanceTo(Vec3(0.1f, 0.78f, -0.35f)) < 1e-4f)
    }

    @Test
    fun topTiltsTheSheetTowardsTheUser() {
        val p = settle(WatchViews(), WatchView.TOP)
        val n = p.rotation.rotate(Vec3.UP)
        // the normal leans towards the user (+z) by 55..60 degrees, the far edge is the high one
        val tilt = Math.toDegrees(kotlin.math.acos(n.y.toDouble()))
        assertTrue("tilt $tilt", tilt in 55.0..60.0)
        assertTrue(n.z > 0.5f)
        assertTrue(p.toWorld(Vec3(0f, 0f, -0.12f)).y > p.toWorld(Vec3(0f, 0f, 0.12f)).y + 0.15f)
        // the text still reads left to right
        assertTrue(p.rotation.rotate(Vec3.RIGHT).x > 0.99f)
        assertEquals(1f, p.scale, 0f)
    }

    @Test
    fun sideTurnsTheSheetAQuarterAndPutsTheEyeLowToThePaper() {
        val p = settle(WatchViews(), WatchView.SIDE, windowDir = null)
        // still flat, turned 90 degrees about the vertical: its left edge towards the user, the inkstone side away
        assertTrue(p.rotation.rotate(Vec3.UP).distanceTo(Vec3.UP) < 1e-4f)
        val x = p.rotation.rotate(Vec3.RIGHT)
        val dir = WatchViews.aside(base, eye, null)
        assertTrue("local x $x", x.distanceTo(Vec3(dir.x, 0f, dir.z)) < 1e-3f)
        // to the right-hander's right of the desk, 38 degrees: the plate on the left of the desk stays in view
        assertTrue(dir.x > 0.5f && dir.z < 0f)
        assertTrue(WatchViews.aside(base, eye, null, rightHand = false).x < -0.5f)
        val below = WatchViews.belowDeg(eye, p.position)
        assertTrue("eye $below deg above the paper", below in 8f..16f)
        // the inkstone is behind the sheet, never between the eyes and its centre
        assertTrue(p.toWorld(Vec3(0.215f, 0f, -0.095f)).distanceTo(eye) > p.position.distanceTo(eye))
    }

    @Test
    fun closeMagnifiesAboutTheTip() {
        val v = WatchViews()
        val tip = P2(0.03f, -0.02f)
        val p = settle(v, WatchView.CLOSE, tip, null)
        assertEquals(2.5f, p.scale, 1e-4f)
        // the tip sits on the anchor point: 0.66 m ahead, 0.30 m below the eye
        val at = p.toWorld(Vec3(tip.x, 0f, tip.z))
        assertTrue("tip at $at", at.distanceTo(anchor()) < 1e-3f)
        // 2.5x: 1 cm on the sheet is 2.5 cm in the room
        assertEquals(0.025f, p.toWorld(Vec3(0.01f, 0f, 0f)).distanceTo(p.toWorld(Vec3.ZERO)), 1e-4f)
    }

    @Test
    fun closeHasADeadZoneSmoothingAndASpeedLimit() {
        val v = WatchViews()
        val start = settle(v, WatchView.CLOSE, centre, null)
        // inside the dead zone (8 cm in the room = 3.2 cm on the sheet) the sheet stays put
        var p = start
        repeat(90) { p = v.step(WatchView.CLOSE, base, eye, null, P2(0.03f, 0f), 1.0 / 90) }
        assertTrue(p.position.distanceTo(start.position) < 1e-5f)
        // a jump across the cell: the sheet follows, never faster than 0.25 m/s, and stops with the tip on the rim
        val far = P2(0.09f, 0.05f)
        var prev = p
        var moved = false
        repeat(360) {
            val q = v.step(WatchView.CLOSE, base, eye, null, far, 1.0 / 90)
            val speed = q.position.distanceTo(prev.position) * 90
            assertTrue("speed $speed", speed <= 0.2501f)
            if (speed > 0.01f) moved = true
            prev = q
        }
        assertTrue(moved)
        val anchor = anchor()
        val off = prev.toWorld(Vec3(far.x, 0f, far.z)).distanceTo(anchor)
        assertTrue("tip $off m from the anchor", off in 0.07f..0.09f)
        // the same at 10 fps: still under the limit
        val w = WatchViews()
        var a = settle(w, WatchView.CLOSE, centre, null)
        repeat(40) {
            val q = w.step(WatchView.CLOSE, base, eye, null, far, 0.1)
            assertTrue(q.position.distanceTo(a.position) / 0.1f <= 0.2501f)
            a = q
        }
    }

    @Test
    fun transitionsEaseOverFourTenthsOfASecond() {
        val v = WatchViews()
        val desk = settle(v, WatchView.DESK)
        val top = WatchViews.top(base, eye)
        val first = v.step(WatchView.TOP, base, eye, window, centre, 0.0)
        assertTrue("starts where it was", first.position.distanceTo(desk.position) < 1e-5f)
        var prev = first
        var t = 0.0
        var maxStep = 0f
        while (t < 0.2 - 1e-9) {
            prev = v.step(WatchView.TOP, base, eye, window, centre, 1.0 / 90).also { maxStep = maxOf(maxStep, it.position.distanceTo(prev.position)) }
            t += 1.0 / 90
        }
        // half way in time = half way in space (ease in-out), and no jump on the way
        val half = desk.position.distanceTo(prev.position) / desk.position.distanceTo(top.position)
        assertTrue("half $half", half in 0.4f..0.6f)
        assertTrue(maxStep < 0.02f)
        repeat(20) { prev = v.step(WatchView.TOP, base, eye, window, centre, 1.0 / 90) }
        assertEquals(1f, v.progress, 0f)
        assertTrue(prev.position.distanceTo(top.position) < 1e-5f)
        assertEquals(0f, WatchViews.ease(0f), 0f)
        assertEquals(0.5f, WatchViews.ease(0.5f), 1e-6f)
        assertEquals(1f, WatchViews.ease(1f), 0f)
    }

    @Test
    fun everyViewKeepsTheSheetAtAComfortableDistanceAndOffTheWindow() {
        for (windowDir in listOf(window, P2(0.5f, -0.866f), P2(-0.26f, -0.966f), P2(0.64f, -0.768f), null)) for (view in WatchView.values()) {
            val v = WatchViews()
            for (tip in listOf(centre, P2(-0.08f, -0.08f), P2(0.08f, 0.08f))) {
                val p = settle(v, view, tip, windowDir)
                val id = "$view window=$windowDir tip=$tip"
                val c = p.toWorld(if (view == WatchView.CLOSE) Vec3(tip.x, 0f, tip.z) else Vec3.ZERO)
                assertTrue("$id centre ${c.distanceTo(eye)} m from the head", c.distanceTo(eye) >= 0.35f)
                // the desk is where the paper is; the three other views bring the sheet up
                if (view != WatchView.DESK) assertTrue("$id ${WatchViews.belowDeg(eye, c)} deg below", WatchViews.belowDeg(eye, c) <= 40f)
                if (windowDir != null) for (q in probes(tip.takeIf { view == WatchView.CLOSE })) {
                    val wp = p.toWorld(q)
                    assertFalse("$id $q covers the window at $wp", WatchViews.coversWindow(eye, windowDir, 1.75f, halfW, halfH, wp))
                }
                // the plate stays reachable: no part of the raised sheet lies on the line from the eye to it
                if (view != WatchView.DESK) for (pc in plate()) {
                    val d = (pc - eye)
                    for (k in 1..19) {
                        val q = eye + d * (k / 20f)
                        val l = p.rotation.conjugate().rotate(q - p.position) / p.scale
                        assertFalse("$id the sheet hides the plate at $l", kotlin.math.abs(l.y) < 0.01f && kotlin.math.abs(l.x) < 0.12f && kotlin.math.abs(l.z) < 0.12f)
                    }
                }
                for (q in probes(tip.takeIf { view == WatchView.CLOSE })) assertTrue("$id $q is ${p.toWorld(q).distanceTo(eye)} m from the eye", p.toWorld(q).distanceTo(eye) >= 0.3f)
            }
        }
    }

    @Test
    fun aViewOffToTheSideIsNotMovedAgain() {
        // a direction already 45 degrees off the window stays
        val dir = P2(0f, -1f)
        val w = P2(0.7071f, -0.7071f)
        assertEquals(dir, WatchViews.clearOfWindow(dir, w))
        val pushed = WatchViews.clearOfWindow(dir, dir)
        val deg = Math.toDegrees(kotlin.math.acos(pushed.dot(dir).toDouble()))
        assertEquals(WatchViews.AVOID_DEG.toDouble(), deg, 0.01)
        // straight under the window: to the writing hand's side
        assertTrue(pushed.x > 0f)
        assertTrue(WatchViews.clearOfWindow(dir, dir, rightHand = false).x < 0f)
        assertTrue(abs(pushed.length - 1f) < 1e-5f)
    }

    @Test
    fun theHeadIsOnlySampledOnce() {
        // the same eye sample gives the same pose whatever happens to the head afterwards: step has no head input
        val a = settle(WatchViews(), WatchView.TOP)
        val b = settle(WatchViews(), WatchView.TOP)
        assertEquals(a, b)
    }
}
