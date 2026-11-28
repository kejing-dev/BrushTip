package io.embodit.brushtip.domain

import io.embodit.brushtip.domain.ink.InkCanvas
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Performer + player + ink canvas stepped together the way the Watch scene does it. */
class WatchSessionTest {
    private val yong: Timeline by lazy {
        val g = TestGlyphs.styled(Item.char("永"), School.YAN)
        Performer.build(Performer.fromStyled(g, Performer.specsFor("永", g)), "永", "yan")
    }
    private val seal: List<FloatArray> by lazy { WatchSession.sealPolys(TestGlyphs.styled(Item.char("永"), School.YAN)) }

    private fun session() = WatchSession(yong, InkCanvas(), seal)

    /** Plays to the end at [fps], depositing like the scene; returns the ink pixel count before the seal part. */
    private fun play(s: WatchSession, fps: Double, speed: Float = 1f): Int {
        s.player.speed = speed
        var guard = 0
        var inkBeforeSeal = -1
        while (!(s.player.done && s.pending == 0) && guard++ < 200_000) {
            s.advance(1.0 / fps)
            while (s.deposit(WatchSession.SLICE) > 0) Unit
            if (inkBeforeSeal < 0 && s.player.head >= yong.sealFrom) inkBeforeSeal = s.canvas.inkPixelCount()
        }
        assertTrue("finished", s.player.done)
        return inkBeforeSeal
    }

    @Test
    fun tenFpsAndNinetyFpsLeaveTheSameInk() {
        val slow = session()
        val fast = session()
        play(slow, 10.0)
        play(fast, 90.0)
        val a = slow.canvas.inkPixelCount()
        val b = fast.canvas.inkPixelCount()
        assertTrue("ink $a vs $b", a > 20_000 && b > 20_000)
        assertTrue("10 fps $a px, 90 fps $b px", abs(a - b) <= 0.03 * maxOf(a, b))
        // every timeline frame went in exactly once, at both rates
        assertEquals(yong.size, slow.deposited)
        assertEquals(yong.size, fast.deposited)
        assertEquals(slow.canvas.stampCount, fast.canvas.stampCount)
        // slow motion changes the time, not the ink
        val quarter = session()
        play(quarter, 30.0, 0.25f)
        assertTrue(abs(quarter.canvas.inkPixelCount() - b) <= 0.03 * b)
    }

    @Test
    fun wallClockKeepsUpAtTenFps() {
        // 10 fps for the timeline's own duration (+ a little) is enough: the play head follows time, not frames
        val s = session()
        val steps = (yong.duration / 0.1).toInt() + 3
        repeat(steps) {
            s.advance(0.1)
            s.deposit(100_000)
        }
        assertTrue("head ${s.player.head} of ${yong.size}", s.player.done)
    }

    @Test
    fun aFinishedSheetAsksForExactlyOneSave() {
        val s = session()
        assertFalse(s.takeSaveRequest())
        play(s, 30.0)
        assertTrue(s.sealed)
        assertEquals(1, s.saveRequests)
        assertTrue(s.takeSaveRequest())
        assertFalse(s.takeSaveRequest())
        // more frames after the end: nothing more
        repeat(50) {
            s.advance(0.1)
            s.deposit()
        }
        assertEquals(1, s.saveRequests)
        assertTrue(s.progress().done)
        // replay = a new sheet: clean paper, no seal, and one more request when that one is finished
        s.apply(WatchCmd.Replay)
        s.deposit()
        assertFalse(s.sealed)
        assertEquals(0, s.canvas.sealPixelCount())
        assertEquals(0, s.canvas.inkPixelCount())
        assertFalse(s.progress().done)
        play(s, 30.0)
        assertEquals(2, s.saveRequests)
    }

    @Test
    fun leavingMidStrokeAsksForNothing() {
        val s = session()
        s.player.seek(2, 0.5f)
        while (s.deposit() > 0) Unit
        assertTrue(s.canvas.inkPixelCount() > 0)
        assertEquals(0, s.saveRequests)
        assertFalse(s.sealed)
    }

    @Test
    fun theSealLandsAtTheWritersBottomRight() {
        val s = session()
        play(s, 30.0)
        val c = s.canvas
        assertTrue(c.sealPixelCount() > 1000)
        val n = c.sizePx
        val px = c.snapshotArgb()
        var red = 0
        var minX = n
        var minY = n
        var maxX = -1
        var maxY = -1
        for (y in 0 until n) for (x in 0 until n) {
            val v = px[y * n + x]
            val r = (v shr 16) and 0xFF
            val g = (v shr 8) and 0xFF
            val b = v and 0xFF
            // cinnabar: clearly red, away from the cell's thin grid lines (the seal sits in the corner of the cell)
            if (r > 150 && g < 90 && b < 90) {
                val mmX = (x + 0.5f) / c.pxPerMm - c.paperMm / 2
                val mmZ = (y + 0.5f) / c.pxPerMm - c.paperMm / 2
                if (abs(mmX - WatchSession.SEAL_X_MM) < 20 && abs(mmZ - WatchSession.SEAL_Z_MM) < 20) {
                    red++
                    minX = minOf(minX, x); maxX = maxOf(maxX, x); minY = minOf(minY, y); maxY = maxOf(maxY, y)
                }
            }
        }
        assertTrue("red pixels $red", red > 1000)
        // +x = the writer's right = the right half of the picture, +z = towards the writer = the lower half
        assertTrue("seal box x $minX..$maxX y $minY..$maxY", minX > n / 2 && minY > n / 2 && maxX < n && maxY < n)
        val cx = (minX + maxX) / 2f / c.pxPerMm - c.paperMm / 2
        val cz = (minY + maxY) / 2f / c.pxPerMm - c.paperMm / 2
        assertEquals(78f, cx, 2f)
        assertEquals(86f, cz, 2f)
        // the print comes up with the press: nothing before 30 %, whole from 70 %
        assertEquals(0f, WatchSession.sealPrint(0.2f), 0f)
        assertEquals(1f, WatchSession.sealPrint(0.8f), 0f)
        assertTrue(WatchSession.sealPrint(0.5f) in 0.4f..0.6f)
    }

    @Test
    fun theSealComesUpDuringTheSealPartAndGoesWithAStepBack() {
        val s = session()
        s.apply(WatchCmd.Seal(0.5f))
        while (s.deposit() > 0) Unit
        val half = s.canvas.sealPixelCount()
        assertFalse(s.sealed)
        assertEquals(0, s.saveRequests)
        s.apply(WatchCmd.Seal(1f))
        while (s.deposit() > 0) Unit
        assertTrue(s.sealed)
        assertTrue("half $half full ${s.canvas.sealPixelCount()}", half in 1 until s.canvas.sealPixelCount())
        assertEquals(1, s.saveRequests)
        s.apply(WatchCmd.Prev)
        while (s.deposit() > 0) Unit
        assertEquals(0, s.canvas.sealPixelCount())
        assertFalse(s.sealed)
    }

    @Test
    fun aBackwardSeekRedepositsFromTheStartInSlices() {
        val s = session()
        s.player.seek(3, 1f)
        while (s.deposit() > 0) Unit
        val ink = s.canvas.inkPixelCount()
        val head = s.player.head
        s.player.seek(4, 0.5f)
        while (s.deposit() > 0) Unit
        s.player.seek(3, 1f)
        // one slice at a time: never more than SLICE frames per call, and the same ink at the end
        var calls = 0
        var before = 0
        do {
            val left = s.deposit(WatchSession.SLICE)
            assertTrue(s.deposited - before <= WatchSession.SLICE)
            before = s.deposited
            calls++
        } while (left > 0)
        assertEquals(head, s.deposited)
        assertTrue("calls $calls for $head frames", calls == (head + WatchSession.SLICE - 1) / WatchSession.SLICE)
        assertEquals(ink, s.canvas.inkPixelCount())
    }

    @Test
    fun scrubMapsTheHandAlongTheRightAxisTakenAtThePress() {
        val s = session()
        s.player.seek(1, 0f)
        val right = Vec3(0.8f, 0.3f, -0.6f) // the head, a little tilted, at the press
        assertTrue(s.player.scrubBegin())
        val axis = ScrubAxis(right)
        assertEquals(0f, axis.axis.y, 0f)
        assertEquals(1f, axis.axis.length, 1e-5f)
        val st = yong.strokes[1]
        val h0 = s.player.head
        // the head turns during the drag: the axis was taken once, nothing is read again, the play head stays
        s.player.scrubBy(axis.along(Vec3.ZERO))
        assertEquals(h0, s.player.head)
        // the hand moves 10 cm along the axis: the whole stroke
        s.player.scrubBy(axis.along(axis.axis * 0.10f))
        assertEquals(st.to + 1, s.player.head)
        // straight up or along the line of sight: no change
        // 0.04 m, not 0.05: half a stroke can land exactly on a rounding boundary when the frame count is odd
        s.player.scrubBy(axis.along(axis.axis * 0.04f))
        val mid = s.player.head
        s.player.scrubBy(axis.along(axis.axis * 0.04f + Vec3(0f, 0.2f, 0f) + Vec3(0.6f, 0f, 0.8f) * 0.2f))
        assertEquals(mid, s.player.head)
        // back to the left of the press: rewinds to the stroke's start, the sheet is redone
        val epoch = s.player.inkEpoch
        s.player.scrubBy(axis.along(axis.axis * -0.10f))
        assertEquals(st.from, s.player.head)
        assertTrue(s.player.inkEpoch > epoch)
        s.player.scrubEnd()
        assertFalse(s.player.playing)
    }

    @Test
    fun debugScrubGoesThroughTheSameThreeCalls() {
        val s = session()
        assertTrue(s.scrubTo(2, 0.5f))
        val st = yong.strokes[2]
        val want = st.contactFrom + (st.contactTo - st.contactFrom) / 2 + 1
        assertTrue("head ${s.player.head} want $want", abs(s.player.head - want) <= 1)
        assertFalse(s.player.scrubbing)
        assertFalse(s.player.playing)
    }

    @Test
    fun numbersSitAtTheStrokeStarts() {
        val starts = WatchNumbers.starts(yong)
        assertEquals(yong.strokes.size, starts.size)
        yong.strokes.forEachIndexed { i, st ->
            assertEquals(yong.x[st.contactFrom], starts[i].x, 0f)
            assertEquals(yong.z[st.contactFrom], starts[i].z, 0f)
            assertTrue(yong.isContact(st.contactFrom))
        }
        // the labels are drawn just behind the start, inside the cell
        WatchNumbers.labels(yong).forEachIndexed { i, l ->
            val d = (l - starts[i]).length
            assertTrue("label $i is $d mm from its start", d <= 9.01f)
            assertTrue(abs(l.x) <= 94f && abs(l.z) <= 94f)
        }
        assertEquals("①", WatchNumbers.glyph(0))
    }

    @Test
    fun aSingleStrokeOfTheBasicsSetPlaysToo() {
        val item = Lessons.BASICS.items.first()
        val g = TestGlyphs.styled(item, School.YAN)
        val tl = Performer.build(Performer.fromStyled(g, Performer.specsFor(item.id, g)), item.id, "yan")
        assertEquals(1, tl.strokes.size)
        val s = WatchSession(tl, InkCanvas(), seal)
        var guard = 0
        while (!(s.player.done && s.pending == 0) && guard++ < 10_000) {
            s.advance(0.1)
            s.deposit()
        }
        assertTrue(s.sealed)
        assertTrue(s.canvas.inkPixelCount() > 500)
    }

    @Test
    fun theBrushPoseNeverGoesThroughThePaper() {
        val f = PerfFrame()
        for (i in 0 until yong.size step 3) {
            yong.read(i, f)
            val p = WatchSession.pose(f, Hand.RIGHT)
            assertTrue(p.h >= 0.0)
            assertTrue(p.d in 0.0..15.0)
            assertEquals(1.0, kotlin.math.sqrt(p.aD[0] * p.aD[0] + p.aD[1] * p.aD[1] + p.aD[2] * p.aD[2]), 1e-6)
            assertTrue("shaft points down or lies flat", p.aD[1] <= 1e-9)
            if (!f.contact) assertEquals(0.0, p.d, 0.0)
        }
        // on the rest the brush lies flat
        yong.read(0, f)
        assertEquals(90.0, WatchSession.pose(f, Hand.RIGHT).tiltDeg, 0.5)
    }
}
