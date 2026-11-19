package io.embodit.brushtip.domain.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** ink-brush design `brushModel.unitTests` and the rules round them. */
class InkModelTest {
    private val dt = 1f / 120f

    /** A straight line at constant pressure and speed as 120 Hz timeline frames, starting on the paper. */
    private fun line(x0: Float, z0: Float, x1: Float, z1: Float, p: Float, v: Float, stroke: Int = 0): List<InkSample> {
        val len = hypot(x1 - x0, z1 - z0)
        val n = Math.ceil((len / v / dt).toDouble()).toInt()
        return (0..n).map { i ->
            val t = i / n.toFloat()
            InkSample(x0 + (x1 - x0) * t, z0 + (z1 - z0) * t, p, v, 0f, dt, stroke)
        }
    }

    private fun air(seconds: Float): List<InkSample> = List((seconds / dt).toInt()) { InkSample(0f, 0f, 0f, 150f, 25f, dt, -1) }

    @Test
    fun widthFollowsPressure() {
        assertEquals(1.0f, InkModel.width(0f), 0.1f)
        assertEquals(7.9f, InkModel.width(0.5f), 0.1f)
        assertEquals(18.0f, InkModel.width(1f), 0.1f)
        assertEquals(1.9f, InkModel.width(0.1f), 0.1f)
        for (p in listOf(0.06f, 0.3f, 0.77f, 1f)) assertEquals(p, InkModel.pressureOfWidth(InkModel.width(p)), 1e-3f)
    }

    @Test
    fun aFullBrushLosesElevenPercentOverA200MmBar() {
        assertEquals(0.89f, InkModel.loadAfterLine(1f, 0.5f, 200f), 0.03f)
        val c = InkCanvas()
        c.refill()
        line(-100f, 0f, 100f, 0f, 0.5f, 100f).forEach(c::deposit)
        assertEquals(0.89f, c.inkLoad, 0.03f)
        assertEquals(InkModel.loadAfterLine(1f, 0.5f, 200f), c.inkLoad, 0.003f)
        c.refill()
        assertEquals(1f, c.inkLoad, 0f)
    }

    @Test
    fun dwellingBleedsByTheSquareRootOfTime() {
        val w = InkModel.width(0.5f)
        assertEquals(w / 2, InkModel.bleedRadius(w, 1f, 1f, 0.35f), 1e-4f)
        assertEquals(w / 2 + 5.5f, InkModel.bleedRadius(w, 1f, 1f, 1.35f), 0.3f)
        assertEquals(w / 2 + 7f, InkModel.bleedRadius(w, 1f, 1f, 10f), 1e-4f)
        assertEquals(w / 2 + 10f, InkModel.bleedRadius(w, 0.5f, 1f, 60f), 1e-4f)

        val c = InkCanvas(showGrid = false)
        val frames = Math.round(1.35f / dt)
        c.deposit(InkSample(0f, 0f, 0.5f, 0f, 0f, dt, 0))
        val before = c.inkPixelCount()
        repeat(frames) { c.deposit(InkSample(0f, 0f, 0.5f, 0f, 0f, dt, 0)) }
        assertEquals(w / 2 + 5.5f, c.bleedRadiusMm, 0.3f)
        assertTrue("the ring is on the canvas", c.inkPixelCount() > before * 2)
        // on the canvas the paper is touched well beyond the stroke and no further than the ring plus its fibre hairs
        // (a hair starts on the rim and is at most 0.4 of the radius long)
        val img = c.snapshotArgb()
        val plain = InkCanvas(showGrid = false).snapshotArgb()
        var far = 0f
        for (y in 0 until c.sizePx) for (x in 0 until c.sizePx) {
            if (img[y * c.sizePx + x] != plain[y * c.sizePx + x]) {
                far = maxOf(far, hypot((x + 0.5f) / c.pxPerMm - 120f, (y + 0.5f) / c.pxPerMm - 120f))
            }
        }
        assertTrue("reach $far", far > w / 2 + 4f && far < (w / 2 + 5.8f) * 1.45f)
    }

    @Test
    fun aMovingTipDoesNotBleedAndAShortStopDoesNot() {
        val c = InkCanvas()
        line(-50f, 0f, 50f, 0f, 0.5f, 110f).forEach(c::deposit)
        assertEquals(0f, c.bleedRadiusMm, 0f)
        repeat(30) { c.deposit(InkSample(50f, 0f, 0.5f, 0f, 0f, dt, 0)) }
        assertEquals("0.25 s is under the delay", 0f, c.bleedRadiusMm, 0f)
    }

    @Test
    fun theBledRingSetsTenPercentLighterAfterTheLift() {
        val c = InkCanvas(showGrid = false)
        repeat(170) { c.deposit(InkSample(0f, 0f, 0.5f, 0f, 0f, dt, 0)) }
        val n = c.sizePx
        // a point of the ring outside the stroke: 6 mm right of the centre
        val i = (n / 2) * n + n / 2 + 6 * c.pxPerMm
        val paper = InkCanvas(showGrid = false).snapshotArgb()[i] and 0xFF
        val wetBlue = c.snapshotArgb()[i] and 0xFF
        assertTrue(wetBlue < paper - 20)
        air(0.5f).forEach(c::deposit)
        val mid = c.snapshotArgb()[i] and 0xFF
        air(1.2f).forEach(c::deposit)
        val dry = c.snapshotArgb()[i] and 0xFF
        assertTrue("$wetBlue $mid $dry", mid in wetBlue..dry && dry > wetBlue)
        val fade = (dry - wetBlue) / (paper - wetBlue).toFloat()
        assertEquals(0.1f, fade, 0.04f)
        air(1f).forEach(c::deposit)
        assertEquals(dry, c.snapshotArgb()[i] and 0xFF)
        // settle() does the same at once
        val d = InkCanvas(showGrid = false)
        repeat(170) { d.deposit(InkSample(0f, 0f, 0.5f, 0f, 0f, dt, 0)) }
        d.settle()
        assertEquals(dry.toFloat(), (d.snapshotArgb()[i] and 0xFF).toFloat(), 2f)
    }

    @Test
    fun dryBrushFraction() {
        assertEquals(0f, InkModel.dryFraction(1f, 110f), 0f)
        assertEquals(0f, InkModel.dryFraction(0.35f, 220f), 1e-6f)
        assertEquals(0.5f, InkModel.dryFraction(0.2f, 100f), 1e-4f)
        assertEquals(0.8f, InkModel.dryFraction(0.0f, 0f), 1e-4f)
        assertEquals(0.1f, InkModel.dryFraction(1f, 260f), 1e-4f)
        assertEquals(0.4f, InkModel.dryFraction(1f, 900f), 1e-4f)
        assertEquals(0.5f + 0.2f, InkModel.dryFraction(0.2f, 300f), 1e-4f)
        assertEquals(1.2f, InkModel.dryFraction(0f, 2000f), 1e-4f)
    }

    @Test
    fun aFastOrThirstyStrokeLeavesWhiteStreaks() {
        fun pixels(load: Float, v: Float): Pair<Int, Int> {
            val c = InkCanvas()
            c.refill(load)
            line(-60f, 0f, 60f, 0f, 0.6f, v).forEach(c::deposit)
            return c.inkPixelCount() to c.streakStampCount
        }
        val (solid, solidStreaks) = pixels(1f, 110f)
        val (fast, fastStreaks) = pixels(1f, 400f)
        val (thirsty, thirstyStreaks) = pixels(0.15f, 110f)
        assertEquals(0, solidStreaks)
        assertTrue(fastStreaks > 0 && thirstyStreaks > 0)
        assertTrue("fast $fast of $solid", fast < solid * 0.85f && fast > solid * 0.25f)
        assertTrue("thirsty $thirsty of $solid", thirsty < solid * 0.6f && thirsty > solid * 0.05f)
        // an empty brush only scratches: pale grey, nothing dark
        val e = InkCanvas()
        e.refill(0.01f)
        line(-60f, 0f, 60f, 0f, 0.6f, 110f).forEach(e::deposit)
        assertEquals(0, e.inkPixelCount())
        assertTrue(e.stampCount > 0)
    }

    @Test
    fun aLiftedTipDepositsNothing() {
        val c = InkCanvas()
        c.dirtyTiles().forEach { c.copyTile(it, IntArray(c.tileStride * c.tileStride)) }
        line(-80f, -20f, 80f, 30f, 0.8f, 110f).map { it.copy(hMm = 0.31f) }.forEach(c::deposit)
        line(-80f, 20f, 80f, 20f, 0.8f, 110f).map { it.copy(hMm = 25f) }.forEach(c::deposit)
        assertEquals(0, c.inkPixelCount())
        assertEquals(0, c.stampCount)
        assertEquals(1f, c.inkLoad, 0f)
        assertEquals(0, c.dirtyTiles().size)
        assertFalse(c.inContact)
        // touching at 0.3 mm and below writes
        c.deposit(InkSample(0f, 0f, 0.5f, 0f, 0.3f, dt, 0))
        assertTrue(c.inkPixelCount() > 0 && c.inContact)
    }

    @Test
    fun noInkIsDrawnAcrossALiftOrIntoTheNextStroke() {
        val c = InkCanvas(showGrid = false)
        // two dots 100 mm apart: one stroke lifted in between, then another stroke index without a lift
        c.deposit(InkSample(-50f, 0f, 0.3f, 0f, 0f, dt, 0))
        c.deposit(InkSample(0f, 0f, 0.3f, 300f, 20f, dt, 0))
        c.deposit(InkSample(50f, 0f, 0.3f, 0f, 0f, dt, 0))
        c.deposit(InkSample(50f, 60f, 0.3f, 0f, 0f, dt, 1))
        val one = InkCanvas(showGrid = false)
        one.deposit(InkSample(-50f, 0f, 0.3f, 0f, 0f, dt, 0))
        assertEquals(3 * one.inkPixelCount(), c.inkPixelCount())
    }

    @Test
    fun tenAndNinetyFramesASecondLeaveTheSameInk() {
        // the same timeline (a bar, a dwell that bleeds, a fast flick, air in between) fed in bursts of a render frame
        val timeline = ArrayList<InkSample>()
        timeline += line(-80f, -40f, 80f, -40f, 0.55f, 105f, 0)
        timeline += List(60) { InkSample(80f, -40f, 0.6f, 0f, 0f, dt, 0) }
        timeline += air(0.4f)
        timeline += line(-60f, 60f, 70f, -10f, 0.35f, 300f, 1)
        timeline += air(0.4f)
        timeline += line(0f, -90f, 0f, 90f, 0.9f, 60f, 2)
        timeline += air(2f)

        fun play(fps: Int): InkCanvas {
            val c = InkCanvas()
            val buf = IntArray(c.tileStride * c.tileStride)
            var fed = 0
            var frame = 1
            while (fed < timeline.size) {
                // a render frame: the timeline thread has advanced to frame / fps seconds, the display copies two tiles
                val upTo = minOf(timeline.size, frame * 120 / fps)
                while (fed < upTo) c.deposit(timeline[fed++])
                c.dirtyTiles().take(2).forEach { c.copyTile(it, buf) }
                frame++
            }
            return c
        }
        val slow = play(10)
        val fast = play(90)
        val a = slow.inkPixelCount()
        val b = fast.inkPixelCount()
        assertTrue("ink $a", a > 20000)
        assertTrue("10 fps $a vs 90 fps $b", abs(a - b) <= 0.03f * b)
        assertEquals(slow.inkLoad, fast.inkLoad, 1e-6f)
        assertTrue(slow.snapshotArgb().contentEquals(fast.snapshotArgb()))
    }

    @Test
    fun coarseAndFineSamplingOfOnePathLeaveTheSameInk() {
        // the stamps go by distance: every 4th timeline frame only (30 Hz) still inks the same track
        val fine = line(-90f, 0f, 90f, 0f, 0.5f, 110f)
        val coarse = fine.filterIndexed { i, _ -> i % 4 == 0 || i == fine.lastIndex }.map { it.copy(dtSec = dt * 4) }
        val a = InkCanvas().also { c -> fine.forEach(c::deposit) }
        val b = InkCanvas().also { c -> coarse.forEach(c::deposit) }
        assertTrue(abs(a.inkPixelCount() - b.inkPixelCount()) <= 0.03f * a.inkPixelCount())
        assertEquals(a.inkLoad, b.inkLoad, 0.003f)
    }

    @Test
    fun inkOverInkIsBlackerAndClearGivesAFreshSheet() {
        val c = InkCanvas(showGrid = false)
        val i = (c.sizePx / 2) * c.sizePx + c.sizePx / 2
        line(-40f, 0f, 40f, 0f, 0.5f, 110f, 0).forEach(c::deposit)
        air(0.1f).forEach(c::deposit)
        val once = c.snapshotArgb()[i] and 0xFF
        line(0f, -40f, 0f, 40f, 0.5f, 110f, 1).forEach(c::deposit)
        air(0.1f).forEach(c::deposit)
        val twice = c.snapshotArgb()[i] and 0xFF
        assertTrue("$once $twice", twice < once && once < 0x20)
        val load = c.inkLoad
        c.clear()
        assertEquals(0, c.inkPixelCount())
        assertEquals(load, c.inkLoad, 0f)
        assertEquals(0.0, c.timeSec, 0.0)
        assertTrue(c.snapshotArgb().contentEquals(InkCanvas(showGrid = false).snapshotArgb()))
    }
}
