package io.embodit.brushtip.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Design `brushKinematics` (pocTiming, speeds, schoolVariants) and `inkOnPaper`. */
class MotionTest {
    private fun stroke(ch: String, i: Int, sc: School = School.YAN) = TestGlyphs.paths(Item.char(ch), sc)[i]

    private fun dur(segs: List<MotionSeg>, ph: Phase) = segs.filter { it.phase == ph }.sumOf { it.dur }

    @Test
    fun travelScalesTwoToOneToFiveEighths() {
        val p = stroke("一", 0)
        val k = School.YAN.k
        val slow = dur(Motion.program(p, Speed.SLOW, k), Phase.TRAVEL)
        val normal = dur(Motion.program(p, Speed.NORMAL, k), Phase.TRAVEL)
        val fast = dur(Motion.program(p, Speed.FAST, k), Phase.TRAVEL)
        assertEquals(2.0, slow / normal, 0.01)
        assertEquals(0.625, fast / normal, 0.01)
    }

    @Test
    fun slowTucksThreeTimesAsLong() {
        val p = stroke("一", 0)
        val k = School.YAN.k
        assertEquals(3.0, dur(Motion.program(p, Speed.SLOW, k), Phase.TUCK) / dur(Motion.program(p, Speed.NORMAL, k), Phase.TUCK), 0.01)
    }

    @Test
    fun hengHasThePocPhasesInOrder() {
        val names = Motion.program(stroke("一", 0), Speed.NORMAL, School.LIU.k).map { it.phase }
        assertEquals(listOf(Phase.LAND, Phase.TUCK, Phase.PRESS, Phase.TRAVEL, Phase.END_STOP, Phase.BACK, Phase.LIFT), names)
    }

    @Test
    fun naHasTheFootAndTheSendOff() {
        val names = Motion.program(stroke("人", 1), Speed.NORMAL, School.YAN.k).map { it.phase }
        assertEquals(listOf(Phase.NA_LAND, Phase.NA_REV, Phase.NA_TRAVEL, Phase.NA_FOOT, Phase.NA_OUT, Phase.NA_LIFT), names)
        // yan holds the foot 0.16 s, zhao 0.03 s (design `schoolVariants`)
        assertEquals(0.16, dur(Motion.program(stroke("人", 1), Speed.NORMAL, School.YAN.k), Phase.NA_FOOT), 1e-9)
        assertEquals(0.03, dur(Motion.program(stroke("人", 1, School.ZHAO), Speed.NORMAL, School.ZHAO.k), Phase.NA_FOOT), 1e-9)
    }

    @Test
    fun pieFlicksOut() {
        val names = Motion.program(stroke("人", 0), Speed.NORMAL, School.YAN.k).map { it.phase }
        assertEquals(listOf(Phase.PIE_LAND, Phase.PIE_TRAVEL, Phase.PIE_OUT), names)
    }

    @Test
    fun zhaoDoesNotTurnBack() {
        val names = Motion.program(stroke("一", 0, School.ZHAO), Speed.NORMAL, School.ZHAO.k).map { it.phase }
        assertTrue(Phase.LU in names && Phase.LU_END in names && Phase.BACK !in names && Phase.TUCK !in names)
    }

    @Test
    fun ouCutsInWithoutTucking() {
        val names = Motion.program(stroke("一", 0, School.OU), Speed.NORMAL, School.OU.k).map { it.phase }
        assertTrue(Phase.QIE in names && Phase.TUCK !in names)
    }

    @Test
    fun liuNeedleLightensAfter58Percent() {
        val p = stroke("十", 1, School.LIU)
        val segs = Motion.program(p, Speed.NORMAL, School.LIU.k)
        assertTrue(segs.any { it.phase == Phase.NEEDLE })
        val needle = segs.first { it.phase == Phase.NEEDLE }
        assertEquals(0.58 * p.len, needle.f(0.0).s, 0.5)
        assertTrue(needle.f(1.0).env < 0.1)
    }

    @Test
    fun compoundStrokesStopAtEveryCorner() {
        val segs = Motion.program(stroke("永", 1), Speed.NORMAL, School.YAN.k)
        assertEquals(1, segs.count { it.phase == Phase.TURN })
        assertEquals(1, segs.count { it.phase == Phase.HOOK_STOP })
        assertEquals(1, segs.count { it.phase == Phase.HOOK })
        segs.filter { it.phase == Phase.TURN || it.phase == Phase.HOOK_STOP }.forEach { assertEquals(0.1 * School.YAN.k.dwell, it.dur, 1e-9) }
    }

    @Test
    fun theTipNeverLeavesThePath() {
        for (item in Lessons.ALL) for (p in TestGlyphs.paths(item, School.YAN)) for (sg in Motion.program(p, Speed.NORMAL, School.YAN.k)) {
            for (k in listOf(0.0, 0.25, 0.5, 0.75, 1.0)) {
                val r = sg.f(k)
                assertTrue("${item.id} ${sg.phase} s=${r.s} len=${p.len}", r.s >= -1e-6 && r.s <= p.len + 1e-6)
                if (r.ext > 0) assertTrue("${item.id} ${sg.phase}: send-off only in the air", r.h > 0 || r.env == 0.0)
            }
        }
    }

    @Test
    fun inkNeverWiderThanTheOutline() {
        val paths = TestGlyphs.paths(Item.char("永"), School.YAN)
        val ink = InkLayer(paths)
        val player = Player(paths, Speed.NORMAL, School.YAN.k, -1, ink)
        repeat(4000) {
            player.advance(1.0 / 120)
            for (i in paths.indices) for (j in ink.widths[i].indices) assertTrue(ink.widths[i][j] <= paths[i].w[j] + 1e-9)
        }
    }

    @Test
    fun singleStrokeLoopKeepsEarlierStrokesWrittenAndClearsItself() {
        val paths = TestGlyphs.paths(Item.char("永"), School.YAN)
        val ink = InkLayer(paths)
        val player = Player(paths, Speed.FAST, School.YAN.k, 2, ink)
        assertTrue(ink.complete[0] && ink.complete[1] && !ink.complete[2])
        var sawDone = false
        var t = 0.0
        while (t < player.loopSeconds - 0.05) {
            player.advance(0.01)
            t += 0.01
            if (ink.complete[2]) sawDone = true
        }
        assertTrue(sawDone)
        player.advance(0.2)
        assertTrue("stroke 3 cleared for the replay", !ink.complete[2])
        assertTrue("strokes 1-2 stay", ink.complete[0] && ink.complete[1])
        assertTrue(!ink.complete[3] && !ink.complete[4])
    }

    @Test
    fun autoPlayFinishesEveryStrokeOncePerLoop() {
        val paths = TestGlyphs.paths(Item.char("十"), School.YAN)
        val ink = InkLayer(paths)
        val player = Player(paths, Speed.NORMAL, School.YAN.k, -1, ink)
        val done = ArrayList<Int>()
        var t = 0.0
        while (player.loops < 1 && t < 30) {
            player.advance(0.01)
            t += 0.01
            done += player.takeFinished()
        }
        assertEquals(listOf(0, 1), done)
    }

    @Test
    fun pressSinksTheShaft() {
        val drv = BrushDriver(Hand.RIGHT)
        val st = BrushState(0.0, 0.0, 6.0, 1.0, 0.0, 5.0, 1.0, 0.0, 3.0, false, Phase.TRAVEL, 0, false)
        val pose = drv.step(st, 0.016, 6.0, Speed.NORMAL, false)
        // design: sink 0.55 p x 15 mm, p = w / wmax x env
        assertEquals(0.55 * 1.0 * 15, pose.d, 1e-6)
        val air = drv.step(st.copy(h = 25.0, env = 0.0), 0.016, 6.0, Speed.NORMAL, false)
        assertEquals(0.0, air.d, 1e-9)
    }

    @Test
    fun leftHandMirrorsTheLean() {
        val st = BrushState(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 25.0, 0.0, false, Phase.REST, 0, true)
        val r = BrushDriver(Hand.RIGHT).step(st, 0.016, 6.0, Speed.NORMAL, false)
        val l = BrushDriver(Hand.LEFT).step(st, 0.016, 6.0, Speed.NORMAL, false)
        assertEquals(r.aD[0], -l.aD[0], 1e-9)
        assertEquals(r.aD[2], l.aD[2], 1e-9)
    }
}
