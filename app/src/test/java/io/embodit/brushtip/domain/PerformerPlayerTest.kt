package io.embodit.brushtip.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Design `performer.transport` / `phaseOps` / `brushModel.lowFps`: the player on the golden 永 (颜). */
class PerformerPlayerTest {
    private val tl: Timeline by lazy { PerfFixtures.build("yan:永") }

    private fun player(autoplay: Boolean = true) = PerformerPlayer(tl, autoplay)

    /** Plays until the player stops by itself; returns every frame index passed, in order. */
    private fun run(p: PerformerPlayer, dt: Double, maxCalls: Int = 200_000): List<Int> {
        val seen = ArrayList<Int>()
        var calls = 0
        while (p.playing && calls++ < maxCalls) {
            val n = p.advance(dt)
            assertEquals(n, p.passedUntil - p.passedFrom)
            for (i in p.passedFrom until p.passedUntil) seen += i
        }
        return seen
    }

    @Test
    fun oneSecondOfCallsIsOneSecondOfTimeline() {
        val p = player()
        repeat(10) { p.advance(0.1) }
        assertEquals(1.0, p.time, 0.01)
        assertEquals(120, p.head)
        val q = player()
        q.speed = 0.25f
        repeat(10) { q.advance(0.1) }
        assertEquals(0.25, q.time, 0.0025 + tl.dt)
        val h = player()
        h.speed = 0.5f
        repeat(90) { h.advance(1.0 / 90) }
        assertEquals(0.5, h.time, 0.005 + tl.dt)
    }

    @Test
    fun everyFrameIsPassedExactlyOnceAtAnyRenderRate() {
        for (fps in listOf(10.0, 72.0, 90.0)) for (speed in PerformerPlayer.SPEEDS) {
            val p = player()
            p.speed = speed
            val seen = run(p, 1.0 / fps)
            assertEquals("$fps fps at ${speed}x", (0 until tl.size).toList(), seen)
            assertTrue(p.done)
            assertFalse(p.playing)
            assertEquals(PerformerPlayer.Phase.DONE, p.phase)
            assertEquals(1f, p.sealProgress, 0f)
        }
    }

    /** Design `performer.unitTests`: 0.25x takes 4 x the wall time of 1x (+-2 %). */
    @Test
    fun slowMotionOnlyStretchesTheClock() {
        fun calls(speed: Float): Int {
            val p = player()
            p.speed = speed
            var n = 0
            while (p.playing) {
                p.advance(1.0 / 90)
                n++
            }
            return n
        }
        val one = calls(1f)
        assertEquals(4.0, calls(0.25f).toDouble() / one, 0.08)
        assertEquals(tl.duration, one / 90.0, 0.02 * tl.duration)
    }

    @Test
    fun aLongHitchIsCappedAndCaughtUpOverTheNextCalls() {
        val p = player()
        assertEquals(30, p.advance(5.0)) // 0.25 s of timeline at most
        assertEquals(30, p.advance(0.0))
        assertEquals(30, p.advance(0.0))
        assertEquals(30, p.advance(0.0))
        assertEquals(0, p.advance(0.0)) // only 1 s is remembered
        assertEquals(120, p.head)
    }

    @Test
    fun pauseHolds() {
        val p = player()
        repeat(5) { p.advance(0.1) }
        val h = p.head
        p.pause()
        assertEquals(0, p.advance(0.1))
        assertEquals(0, p.advance(3.0))
        assertEquals(h, p.head)
        assertEquals(p.passedFrom, p.passedUntil)
        p.toggle()
        assertTrue(p.playing)
        assertEquals(12, p.advance(0.1)) // nothing piled up while paused
        assertEquals(0, p.inkEpoch)
    }

    @Test
    fun startsPausedUnlessAutoplay() {
        val p = player(autoplay = false)
        assertEquals(0, p.advance(0.1))
        assertEquals(PerformerPlayer.Phase.FROM_REST, p.phase)
        assertEquals(0, p.currentStroke)
        p.play()
        assertEquals(12, p.advance(0.1))
    }

    @Test
    fun nextStrokeSkipsTheDipThenStepsStrokeByStroke() {
        val p = player()
        p.advance(0.1)
        assertEquals(PerformerPlayer.Phase.FROM_REST, p.phase)
        assertTrue(p.nextStroke()) // dip: skip the dip, write stroke 1
        assertEquals(tl.strokes[0].from, p.head)
        assertEquals(0, p.currentStroke)
        assertEquals(0, p.inkEpoch) // a forward jump: the skipped frames (refill included) are just handed out
        assertEquals(0, p.inkFrom)
        assertTrue((p.inkFrom until p.head).any { tl.isRefill(it) })
        p.inkTaken()
        assertTrue(p.stepping)
        run(p, 1.0 / 30)
        assertEquals(tl.strokes[0].to + 1, p.head) // wrote that stroke, then stopped
        assertTrue(p.stepDone)
        assertFalse(p.playing)
        assertEquals(tl.strokes[0].to + 1 - tl.strokes[0].from, p.head - p.inkFrom)
        assertTrue(p.nextStroke()) // after a finished stroke: the next one
        assertEquals(tl.strokes[1].from, p.head)
        assertEquals(1, p.currentStroke)
        assertEquals(PerformerPlayer.Phase.AIR, p.phase)
        assertTrue(p.nextStroke()) // in the air: still that stroke
        assertEquals(tl.strokes[1].from, p.head)
        // into the contact part of stroke 2, then next: stroke 2 is finished at once, stroke 3 starts
        while (p.phase != PerformerPlayer.Phase.WRITING) p.advance(1.0 / 90)
        assertTrue(p.nextStroke())
        assertEquals(tl.strokes[2].from, p.head)
        assertEquals(0, p.inkEpoch)
        // play resumes continuous play: no stop at the end of the stroke
        p.play()
        assertFalse(p.stepping)
        run(p, 1.0 / 30)
        assertTrue(p.done)
        assertFalse(p.nextStroke()) // done: no effect
    }

    @Test
    fun nextOnTheLastStrokeAndDuringTheSealJumpsToTheEnd() {
        val p = player()
        p.seek(tl.strokes.size - 1, 0.5f)
        assertFalse(p.playing)
        assertTrue(p.nextStroke())
        assertTrue(p.done)
        val q = player()
        q.seek(tl.strokes.size - 1, 1f)
        q.play()
        while (q.phase != PerformerPlayer.Phase.SEAL) q.advance(0.1)
        assertTrue(q.sealProgress > 0f && q.sealProgress < 1f)
        assertTrue(q.nextStroke())
        assertTrue(q.done)
        assertEquals(tl.size, q.head)
    }

    @Test
    fun prevStrokeFollowsThePhaseTable() {
        val p = player()
        // opening dip: back to the very start, dips again
        while (p.phase != PerformerPlayer.Phase.DIP) p.advance(0.05)
        p.inkTaken()
        assertTrue(p.prevStroke())
        assertEquals(0, p.head)
        assertEquals(1, p.inkEpoch)
        assertEquals(0, p.inkFrom)
        run(p, 1.0 / 30)
        assertEquals(tl.strokes[0].to + 1, p.head) // ... then writes stroke 1 and stops
        // writing stroke 3: prev goes to stroke 2's start
        p.seek(2, 0.5f)
        val e = p.inkEpoch
        assertTrue(p.prevStroke())
        assertEquals(tl.strokes[1].from, p.head)
        assertEquals(e + 1, p.inkEpoch)
        assertTrue(p.playing)
        // in the air toward stroke 2: prev goes to stroke 1
        p.advance(0.05)
        assertEquals(PerformerPlayer.Phase.AIR, p.phase)
        assertTrue(p.prevStroke())
        assertEquals(tl.strokes[0].from, p.head)
        // writing stroke 1: rewrites stroke 1
        while (p.phase != PerformerPlayer.Phase.WRITING) p.advance(1.0 / 90)
        assertTrue(p.prevStroke())
        assertEquals(tl.strokes[0].from, p.head)
        // seal and done: the last stroke
        p.play()
        while (p.phase != PerformerPlayer.Phase.SEAL) p.advance(0.1)
        assertTrue(p.prevStroke())
        assertEquals(tl.strokes.last().from, p.head)
        assertEquals(0f, p.sealProgress, 0f)
        p.play()
        run(p, 0.1)
        assertTrue(p.done)
        assertTrue(p.prevStroke())
        assertEquals(tl.strokes.last().from, p.head)
        assertEquals(tl.strokes.size - 1, p.currentStroke)
    }

    @Test
    fun replayAndPlayAfterTheEnd() {
        val p = player()
        run(p, 0.1)
        p.inkTaken()
        val e = p.inkEpoch
        p.play() // the key reads [Replay] now
        assertEquals(0, p.head)
        assertEquals(e + 1, p.inkEpoch)
        assertTrue(p.playing)
        assertEquals(12, p.advance(0.1))
        p.replay()
        assertEquals(0, p.head)
        assertEquals(e + 2, p.inkEpoch)
    }

    @Test
    fun seekLandsInsideTheStrokeAndPauses() {
        val p = player()
        for (k in tl.strokes.indices) {
            val s = tl.strokes[k]
            p.seek(k, 0f)
            assertEquals(s.contactFrom, p.currentIndex)
            assertEquals(0f, p.strokeFraction, 0f)
            assertEquals(k, p.currentStroke)
            assertFalse(p.playing)
            p.seek(k, 1f)
            assertEquals(s.contactTo, p.currentIndex)
            assertEquals(1f, p.strokeFraction, 0f)
            p.seek(k, 0.5f)
            assertEquals(0.5f, p.strokeFraction, 0.01f)
            assertEquals(PerformerPlayer.Phase.WRITING, p.phase)
            val f = p.sample()
            assertEquals(k, f.stroke)
            assertTrue(f.contact)
            assertEquals(tl.x[p.currentIndex], f.x, 0f)
        }
    }

    @Test
    fun scrubDragsTheCurrentStrokeBothWays() {
        val p = player()
        val s = tl.strokes[1]
        p.seek(0, 1f)
        p.nextStroke() // at the start of the second stroke, about to fly to it
        assertEquals(s.from, p.head)
        p.inkTaken()
        val e = p.inkEpoch
        assertTrue(p.scrubBegin())
        assertTrue(p.scrubbing)
        assertFalse(p.playing)
        assertEquals(0, p.advance(0.1)) // time does not run during a drag
        p.scrubBy(0.05f)
        assertEquals(s.from + (s.to + 1 - s.from + 1) / 2, p.head) // half way
        p.scrubBy(0.10f)
        assertEquals(s.to + 1, p.head) // +10 cm = the whole stroke
        assertEquals(e, p.inkEpoch) // forward only so far
        assertEquals(s.from, p.inkFrom)
        p.inkTaken()
        p.scrubBy(0.30f)
        assertEquals(s.to + 1, p.head) // clamped to the stroke
        p.scrubBy(0.04f)
        assertTrue(p.head < s.to + 1)
        assertEquals(e + 1, p.inkEpoch) // a move to the left: clear and re-deposit [0, head)
        assertEquals(0, p.inkFrom)
        p.scrubBy(0f)
        assertEquals(s.from, p.head)
        p.scrubBy(-0.10f)
        assertEquals(s.from, p.head)
        p.scrubEnd()
        assertFalse(p.scrubbing)
        assertFalse(p.playing)
        p.scrubBy(0.1f) // ignored outside a drag
        assertEquals(s.from, p.head)
    }

    @Test
    fun scrubFromTheMiddleRewindsToTheStrokeStart() {
        val p = player()
        val s = tl.strokes[2]
        p.seek(2, 0.5f)
        val h = p.head
        val e = p.inkEpoch
        assertTrue(p.scrubBegin())
        p.scrubBy(-0.10f)
        assertEquals(s.from, p.head)
        assertTrue(p.inkEpoch > e)
        p.scrubBy(0f)
        assertEquals(h, p.head)
        p.scrubBy(0.10f)
        assertEquals(s.to + 1, p.head)
        p.scrubEnd()
    }

    @Test
    fun scrubDoesNotApplyBeforeWritingOrDuringTheSeal() {
        val p = player()
        p.advance(0.1)
        assertFalse(p.scrubBegin()) // off the rest / opening dip
        assertTrue(p.playing)
        while (p.phase != PerformerPlayer.Phase.DIP) p.advance(0.05)
        assertFalse(p.scrubBegin())
        p.seek(tl.strokes.size - 1, 1f)
        p.play()
        while (p.phase != PerformerPlayer.Phase.SEAL) p.advance(0.1)
        assertFalse(p.scrubBegin())
        run(p, 0.1)
        // done: drags the last stroke, the seal is cleared
        val e = p.inkEpoch
        assertTrue(p.scrubBegin())
        p.scrubBy(-0.02f)
        assertTrue(p.head <= tl.strokes.last().to + 1)
        assertEquals(e + 1, p.inkEpoch)
        assertEquals(0f, p.sealProgress, 0f)
    }

    @Test
    fun curvesAreInRange() {
        val p = player()
        for (k in tl.strokes.indices) {
            val c = p.curve(k)
            assertEquals(64, c.p.size)
            assertEquals(64, c.v.size)
            assertTrue(c.p.all { it in 0f..1f })
            assertTrue(c.v.all { it >= 0f && it <= 400f })
            assertTrue("stroke $k presses", c.p.max() > 0.3f)
            assertTrue("stroke $k moves", c.v.max() > 20f)
            assertEquals(16, p.curve(k, 16).p.size)
        }
        assertEquals(64, p.curve(99).p.size) // no such stroke: flat zeros
        assertEquals(0f, p.curve(99).p.max(), 0f)
    }

    @Test
    fun speedKeyCyclesAndSnaps() {
        val p = player()
        assertEquals(0.5f, p.cycleSpeed(), 0f)
        assertEquals(0.25f, p.cycleSpeed(), 0f)
        assertEquals(1f, p.cycleSpeed(), 0f)
        p.speed = 0.3f
        assertEquals(0.25f, p.speed, 0f)
    }

    @Test
    fun loadingAnotherTimelineStartsACleanSheet() {
        val p = player()
        repeat(20) { p.advance(0.1) }
        p.inkTaken()
        val e = p.inkEpoch
        val other = PerfFixtures.build("liu:山")
        p.load(other, autoplay = true)
        assertEquals(0, p.head)
        assertEquals(0, p.inkFrom)
        assertEquals(e + 1, p.inkEpoch)
        assertEquals((0 until other.size).toList(), run(p, 1.0 / 72))
    }
}
