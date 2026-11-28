package io.embodit.brushtip.domain

import io.embodit.brushtip.platform.ItemProgress
import io.embodit.brushtip.platform.Progress
import io.embodit.brushtip.platform.Store
import kotlin.math.PI
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Design `assets.brush.calibration`, `spatialLayout.paper / cells`, `panelGeometryCheck`, `dataModel`. */
class BrushAndPaperTest {
    // ------------------------------------------------------------------ brush

    @Test
    fun brushIs270mmWithTheTipAtTheOrigin() {
        val b = BrushTip()
        b.setPose(0.0, 0.0, 0.0, 0.0, doubleArrayOf(0.0, -1.0, 0.0), 0.0, 0.6, baseY = 0.0)
        // the point: the last ring's centre is the tip (ring NR-1, every side collapses onto the axis)
        val o = (BrushTip.NR - 1) * BrushTip.NS * 3
        assertEquals(0.0, b.positions[o].toDouble(), 0.1)
        assertEquals(0.0, b.positions[o + 2].toDouble(), 0.1)
        assertTrue("tip on the paper", b.lowestY() < 0.5f)
        val top = b.shaftRoot[1] + BrushTip.SHAFT_LEN
        assertEquals(270.0, top, 1.0)
    }

    @Test
    fun pressFlattensTheContactToTheInkWidth() {
        val b = BrushTip()
        b.setPose(0.0, 0.0, 0.0, 6.0, doubleArrayOf(0.0, -1.0, 0.0), 0.0, 6.0, baseY = 0.0)
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        for (i in 0 until BrushTip.NR * BrushTip.NS) {
            if (b.positions[i * 3 + 1] > 0.6f) continue
            minX = minOf(minX, b.positions[i * 3]); maxX = maxOf(maxX, b.positions[i * 3])
            minZ = minOf(minZ, b.positions[i * 3 + 2]); maxZ = maxOf(maxZ, b.positions[i * 3 + 2])
        }
        // trailing along x (ang 0), the width across (z) is about the contact width
        assertTrue("contact width ${maxZ - minZ}", maxZ - minZ in 4f..7.5f)
        assertTrue("bristles lie on the paper", maxX - minX > 4f)
    }

    // ------------------------------------------------------------------ paper (reference repo PaperFitTest)

    private val pose = PaperPose(Vec3(0.3f, 0.75f, -0.4f), 2.5f)

    @Test
    fun rigidFitRecoversThePose() {
        val d = CornerDraft.of(pose, 210f, 297f)
        val p = PaperFit.fitRigid(d, 210f, 297f)
        assertEquals(pose.center.x, p.center.x, 1e-4f)
        assertEquals(0f, angleBetween(pose.yaw, p.yaw), 1e-3f)
        assertTrue(PaperFit.residualsMm(d, p, 210f, 297f).all { it < 0.1f })
    }

    @Test
    fun customSizeFitsAnyRectangle() {
        val d = CornerDraft.of(pose, 180f, 240f)
        val (p, w, h) = PaperFit.fitAnySize(d)
        assertEquals(180f, w, 0.5f)
        assertEquals(240f, h, 0.5f)
        assertEquals(0f, angleBetween(pose.yaw, p.yaw), 1e-3f)
    }

    @Test
    fun turnedDraftKeepsItsShape() {
        val d = CornerDraft.of(pose, 210f, 297f).turned(0.3f)
        val p = PaperFit.fitRigid(d, 210f, 297f)
        assertEquals(0f, angleBetween(pose.yaw + 0.3f, p.yaw), 1e-3f)
    }

    @Test
    fun snapNearPreviousOnly() {
        val near = pose.copy(center = pose.center + Vec3(0.008f, 0f, -0.006f), yaw = pose.yaw + 0.05f)
        assertNotNull(FrameSnap.snap(near, pose))
        assertNull(FrameSnap.snap(near.copy(center = pose.center + Vec3(0.03f, 0f, 0f)), pose))
        assertNull(FrameSnap.snap(near.copy(yaw = pose.yaw + 0.2f), pose))
        assertNotNull(FrameSnap.snap(pose.copy(yaw = pose.yaw + PI.toFloat()), pose))
    }

    @Test
    fun alignmentStateMachineHasAnEnd() {
        // design D1-placeHasEnd: drop -> corners -> aligned; the next corner advances and ends at null
        var d = CornerDraft.of(pose, 210f, 297f)
        assertEquals(0, d.nextCorner)
        for (i in 0 until 4) d = d.with(i, d.points[i])
        assertNull(d.nextCorner)
    }

    @Test
    fun stickHasDeadZoneAndSign() {
        assertEquals(0f, Stick.rateDeg(0.1f), 0f)
        assertTrue(Stick.rateDeg(1f) > 0f && Stick.rateDeg(-1f) < 0f)
    }

    @Test
    fun deskFilterKeepsDeskHeightHorizontalPlanes() {
        fun quad(id: String, sem: String, y: Float) = PlaneSurface(id, sem, listOf(Vec3(0f, y, 0f), Vec3(1f, y, 0f), Vec3(1f, y, 1f), Vec3(0f, y, 1f)))
        val desks = Desks.desks(listOf(quad("f", "FLOOR", 0f), quad("t", "TABLE", 0.75f), quad("c", "TABLE", 0.35f), quad("u", "UNKNOWN", 0.72f)), 1.2f)
        assertEquals(listOf("t", "u"), desks.map { it.id })
    }

    // ------------------------------------------------------------------ cells (design `cells.size`, R2-2)

    @Test
    fun cellLayoutsOfTheDesign() {
        val a4 = CellGrid.layout(210f, 297f, 80f, Hand.RIGHT)
        assertEquals(2 to 3, a4.cols to a4.rows)
        val x28 = CellGrid.layout(280f, 280f, 80f, Hand.RIGHT)
        assertEquals(3 to 3, x28.cols to x28.rows)
        val x34 = CellGrid.layout(340f, 340f, 80f, Hand.RIGHT)
        assertEquals(3 to 3, x34.cols to x34.rows)
        assertEquals(4 to 4, CellGrid.layout(340f, 340f, 70f, Hand.RIGHT).let { it.cols to it.rows })
        // A4 8 cm: demo cell centre x = -40 mm, practice +40 mm (R1-13)
        assertEquals(-40f, a4.demo.center.x, 1e-3f)
        assertEquals(40f, a4.practice.first().center.x, 1e-3f)
    }

    @Test
    fun demoCellIsTheFarCornerAwayFromTheWritingHand() {
        val r = CellGrid.layout(280f, 280f, 80f, Hand.RIGHT)
        assertEquals(0 to 0, r.demo.row to r.demo.col)
        val l = CellGrid.layout(280f, 280f, 80f, Hand.LEFT)
        assertEquals(0 to 2, l.demo.row to l.demo.col)
        assertTrue("far row has the largest y", r.demo.center.y > r.cell(1, 0).center.y)
        assertEquals(8, r.practice.size)
        assertEquals(1, r.practice.first().col)
        assertEquals(1, l.practice.first().col)
        assertFalse(r.practice.any { it.row == 0 && it.col == 0 })
    }

    @Test
    fun cellsShrinkWhenTwoDoNotFit() {
        val g = CellGrid.layout(150f, 150f, 120f, Hand.RIGHT)
        assertTrue(g.shrunk)
        assertTrue(g.cols * g.rows >= 2)
        assertTrue(g.cellMm >= CellGrid.MIN_CELL_MM)
    }

    // ------------------------------------------------------------------ panels (design `panelGeometryCheck`, D8 / D35)

    @Test
    fun strokePlateSitsBeyondTheFarEdgeAtTheWritingHandCorner() {
        val f = PaperFrame(PaperPose(Vec3(0f, 0.75f, -0.45f), yawOf(P2(0f, -1f))), 210f, 297f)
        val (r, up) = PlatePlacement.strokePlate(f, Hand.RIGHT, 180f, 76f)
        assertTrue(r.x > 0f && r.y > f.heightMm / 2 + PlatePlacement.GAP_MM)
        val (l, _) = PlatePlacement.strokePlate(f, Hand.LEFT, 180f, 76f)
        assertEquals(-r.x, l.x, 1e-3f)
        // lower edge 3 cm above the desk, tilted 25 deg: centre ~6.4 cm up
        assertEquals(30f + 38f * kotlin.math.cos(Math.toRadians(25.0)).toFloat(), up, 0.5f)
    }

    @Test
    fun panelCoverDetection() {
        val eye = Vec3(0f, 1.2f, 0f)
        val window = PanelRect.facing(Vec3(0f, 1.2f, -1.75f), 0f, 0.22f, 0.19f)
        assertTrue(window.covers(eye, Vec3(0f, 1.2f, -0.5f)))
        assertFalse(window.covers(eye, Vec3(0f, 0.8f, -0.45f)))
        assertFalse("behind the window does not cover it", window.covers(eye, Vec3(0f, 1.2f, -2.5f)))
    }

    @Test
    fun ghostBrushOverTheDemoCellNeverCoversAWindowAtEyeLevel() {
        // the system window opens ~1.75 m ahead at eye level; the brush stands on the desk 0.42 m below the eyes
        val eye = Vec3(0f, 1.2f, 0f)
        val window = PanelRect.facing(Vec3(0f, 1.2f, -1.75f), 0f, 0.22f, 0.19f)
        for (h in listOf(0.38f, 0.42f, 0.48f)) {
            val tip = Vec3(-0.04f, 1.2f - h, -0.55f)
            val pts = listOf(tip, tip + Vec3(0f, 0.15f, 0.02f), tip + Vec3(0.05f, 0.27f, 0.05f))
            assertFalse("eye height $h", window.anyCovered(eye, pts))
        }
    }

    // ------------------------------------------------------------------ data

    @Test
    fun progressRoundTrips() {
        val p = Progress(mapOf("c:永" to ItemProgress(true, true), "s:0:一:0" to ItemProgress(true, false)), "c:永", 2, 3, listOf("福", "安"))
        assertEquals(p, Store.decodeProgress(Store.encodeProgress(p)))
    }

    @Test
    fun anyCharacterLibraryIsTheGb2312LevelOneSet() {
        // design `content.coverage`: GB2312 level 1 (3755) as covered by Make Me a Hanzi, every lesson character included
        assertTrue("library ${TestGlyphs.lib.size}", TestGlyphs.lib.size >= 3500)
        Lessons.ALL.forEach { assertNotNull(it.ch, TestGlyphs.lib[it.ch]) }
        assertNotNull(TestGlyphs.lib["书"])
        assertTrue(java.io.File("src/main/assets/licenses/ARPHICPL.TXT").let { if (it.exists()) it else java.io.File("app/src/main/assets/licenses/ARPHICPL.TXT") }.readText().startsWith("ARPHIC PUBLIC LICENSE"))
    }

    @Test
    fun lessonOrderAndNext() {
        assertTrue("${Lessons.ALL.size} items", Lessons.ALL.size >= 110) // 33 in v0.1; v0.2 had 14 sets; v0.3 has 14 strokes + 10 sets of ten or more (stele characters only)
        assertEquals("c:一", Lessons.next(Lessons.BASICS.items.last())?.id)
        assertNull(Lessons.next(Lessons.ALL.last()))
        assertEquals(Speed.SLOW, Lessons.BASICS.defaultSpeed)
        assertEquals(Lessons.BASICS.items[3], Item.parse(Lessons.BASICS.items[3].id))
    }

    @Test
    fun isolatedStrokeIsCentredAndEnlarged() {
        val g = Lessons.glyphFor(Lessons.BASICS.items[0], TestGlyphs.lib)!!
        assertEquals(1, g.strokeCount)
        val xs = g.medians[0].map { it.x }
        assertEquals(512.0, (xs.minOrNull()!! + xs.maxOrNull()!!) / 2, 1.0)
        assertTrue(abs(xs.maxOrNull()!! - xs.minOrNull()!!) > 700)
    }

    @Test
    fun headSamplerWaitsForALevelStillHead() {
        val s = HeadSampler()
        s.start(0)
        // looking at the panel 30 deg off and still turning: no sample
        assertNull(s.step(100, Vec3.ZERO, 30f, 0f, 20f))
        var r: HeadSampler.Sample? = null
        var t = 900L
        while (r == null && t < 3000) {
            r = s.step(t, Vec3.ZERO, 0f, 2f)
            t += 16
        }
        assertNotNull(r)
        assertEquals(0f, r!!.yawDeg, 1e-6f)
        assertFalse(r.timedOut)
    }
}
