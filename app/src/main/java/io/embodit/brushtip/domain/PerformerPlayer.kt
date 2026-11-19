package io.embodit.brushtip.domain

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pressure (0..1) and speed (mm/s) over one stroke's time on the paper, for the "pressure & speed" chart. */
class PerfCurve(val p: FloatArray, val v: FloatArray)

/**
 * Plays a [Timeline] against wall-clock time (design `performer.transport`, `brushModel.lowFps`, `performer.phaseOps`).
 *
 * The play head counts timeline frames, not render frames: [head] is the number of frames passed, so frames
 * `[0, head)` are "written" and the frame shown is `head - 1` ([currentIndex]). [advance] moves the head by
 * `dt x speed` whatever the render rate is (the system may drop the container to 10 fps), so ink is deposited once per
 * timeline frame and slow motion never changes the ink.
 *
 * Ink contract. The caller owns the ink canvas and keeps one number, the epoch it last saw:
 * ```
 * if (player.inkEpoch != seenEpoch) { clearCanvas(); seenEpoch = player.inkEpoch }
 * for (i in player.inkFrom until player.head) deposit(timeline, i)   // refill and seal stamp included
 * player.inkTaken()
 * ```
 * [inkFrom] is the first frame not yet handed out. Whenever the head moves backward (prev stroke, replay, seek or
 * scrub to the left, a new timeline) [inkEpoch] goes up by one and [inkFrom] returns to 0: the canvas must be cleared
 * and frames `[0, head)` deposited again. Forward jumps (next stroke, scrub to the right) never bump the epoch; the
 * skipped frames simply show up in `[inkFrom, head)` and are deposited at once. [advance] also reports the range it
 * just passed ([passedFrom] until [passedUntil]) for callers that only ever play forward.
 *
 * Not thread-safe: call everything from the one thread that steps the timeline.
 */
class PerformerPlayer(timeline: Timeline, autoplay: Boolean = false) {
    /** Where the performance is (the columns of design `performer.phaseOps`, with the two rest moves apart). */
    enum class Phase { FROM_REST, DIP, AIR, WRITING, TO_REST, SEAL, DONE }

    var timeline: Timeline = timeline
        private set

    /** Play-back rate: 1, 0.5 or 0.25 (anything else snaps to the nearest of the three). It never changes the ink. */
    var speed: Float = 1f
        set(value) {
            field = SPEEDS.minByOrNull { kotlin.math.abs(it - value) } ?: 1f
        }

    var playing: Boolean = autoplay
        private set

    /** Number of timeline frames passed: frames `[0, head)` are written. */
    var head: Int = 0
        private set

    /** Goes up by one each time the canvas must be cleared and re-deposited from frame 0 (see the class comment). */
    var inkEpoch: Int = 0
        private set

    /** First frame not yet handed to the caller in this epoch; frames `[inkFrom, head)` wait to be deposited. */
    var inkFrom: Int = 0
        private set

    /** The half-open frame range the last [advance] passed (empty when it did not move). */
    var passedFrom: Int = 0
        private set
    var passedUntil: Int = 0
        private set

    /** Playing one stroke after [nextStroke] / [prevStroke]; it pauses at that stroke's end. */
    val stepping: Boolean
        get() = stopAt >= 0

    /** Paused because the stepped stroke is finished (state S13: "that stroke is done, play to keep going"). */
    var stepDone: Boolean = false
        private set

    var scrubbing: Boolean = false
        private set

    /** Everything is written and the seal is stamped. */
    val done: Boolean
        get() = head >= timeline.size

    private var pos = 0.0 // play head in frames
    private var backlog = 0.0 // timeline seconds still owed after a capped advance
    private var stopAt = -1 // last frame of the stepped stroke
    private var armed = -1 // stroke whose start the head was just placed at
    private var scrubStroke = -1
    private var scrubAnchor = 0
    private val scratch = PerfFrame()

    /** Swaps in another timeline (new character / school): fresh paper, head at 0. */
    fun load(timeline: Timeline, autoplay: Boolean = false) {
        this.timeline = timeline
        head = 0
        pos = 0.0
        inkEpoch++
        inkFrom = 0
        clearTransient()
        playing = autoplay
    }

    private fun clearTransient() {
        backlog = 0.0
        stopAt = -1
        armed = -1
        stepDone = false
        scrubbing = false
        passedFrom = head
        passedUntil = head
    }

    private fun jump(to: Int) {
        val nh = to.coerceIn(0, timeline.size)
        if (nh < head) {
            inkEpoch++
            inkFrom = 0
        }
        head = nh
        pos = nh.toDouble()
        backlog = 0.0
        armed = -1
        passedFrom = nh
        passedUntil = nh
    }

    /**
     * Moves the play head by [dtSeconds] x [speed] of timeline time and returns how many frames were newly passed
     * ([passedFrom] until [passedUntil]). One call passes at most 0.25 s of timeline; what is left over (up to 1 s)
     * is caught up over the next calls. Does nothing while paused, scrubbing or done.
     */
    fun advance(dtSeconds: Double): Int {
        passedFrom = head
        passedUntil = head
        if (!playing || scrubbing) {
            backlog = 0.0
            return 0
        }
        backlog = min(MAX_BACKLOG_S, backlog + max(0.0, dtSeconds) * speed)
        val step = min(backlog, MAX_STEP_S)
        backlog -= step
        var np = pos + step / timeline.dt
        val limit = if (stopAt >= 0) stopAt + 1 else timeline.size
        if (np + EPS >= limit) {
            np = limit.toDouble()
            playing = false
            backlog = 0.0
            if (stopAt >= 0) {
                stopAt = -1
                stepDone = true
            }
        }
        pos = np
        val nh = floor(np + EPS).toInt().coerceIn(head, timeline.size)
        if (nh != head) armed = -1
        head = nh
        passedUntil = nh
        return nh - passedFrom
    }

    fun advance(dtSeconds: Float): Int = advance(dtSeconds.toDouble())

    /** Marks frames `[inkFrom, head)` as deposited. */
    fun inkTaken() {
        inkFrom = head
    }

    /** Starts or resumes continuous play (a pending step stop is dropped); after the end it replays from the top. */
    fun play() {
        if (done) {
            replay()
            return
        }
        stopAt = -1
        stepDone = false
        scrubbing = false
        playing = true
    }

    fun pause() {
        playing = false
        backlog = 0.0
    }

    /** The play / pause / replay key, and a tap on the brush. */
    fun toggle() {
        if (playing) pause() else play()
    }

    /** Clean paper (same sheet), the brush goes back to dip, writing starts from the first stroke. */
    fun replay() {
        jump(0)
        clearTransient()
        playing = true
    }

    /** The speed key (interaction I2): 1x -> 0.5x -> 0.25x -> 1x. Returns the new speed. */
    fun cycleSpeed(): Float {
        speed = if (speed == 1f) 0.5f else if (speed == 0.5f) 0.25f else 1f
        return speed
    }

    /** Index of the frame shown: the last one passed (0 before anything is). */
    val currentIndex: Int
        get() = (head - 1).coerceIn(0, timeline.size - 1)

    /** The frame shown, copied into [out] (a shared scratch object by default: read it before the next call). */
    fun sample(out: PerfFrame = scratch): PerfFrame = timeline.read(currentIndex, out)

    private fun atArmedStart(): Boolean = armed >= 0 && armed < timeline.strokes.size && head == timeline.strokes[armed].from

    /**
     * The stroke the read-outs talk about: the one being written or flown to; the first one before the writing
     * starts, the last one after it. -1 for a timeline without strokes.
     */
    val currentStroke: Int
        get() {
            val st = timeline.strokes
            if (st.isEmpty()) return -1
            if (atArmedStart()) return armed
            val i = currentIndex
            val s = timeline.stroke[i]
            return if (s >= 0) s else if (i < st[0].from) 0 else st.size - 1
        }

    val phase: Phase
        get() {
            if (done) return Phase.DONE
            if (atArmedStart()) return Phase.AIR
            return when (timeline.segAt(currentIndex)) {
                PerfSeg.FROM_REST -> Phase.FROM_REST
                PerfSeg.DIP -> Phase.DIP
                PerfSeg.AIR -> Phase.AIR
                PerfSeg.TO_REST -> Phase.TO_REST
                PerfSeg.SEAL -> Phase.SEAL
                else -> Phase.WRITING
            }
        }

    /** 0 before the seal starts, rising to 1 when it is back in place (the stamp lands at 0.58 in the sample). */
    val sealProgress: Float
        get() {
            val n = timeline.size - timeline.sealFrom
            return if (n <= 0) (if (done) 1f else 0f) else ((head - timeline.sealFrom).toFloat() / n).coerceIn(0f, 1f)
        }

    /** Timeline seconds played. */
    val time: Double
        get() = head * timeline.dt

    /** Where the play head is within [currentStroke]'s time on the paper, 0..1 (the cursor of [curve]). */
    val strokeFraction: Float
        get() {
            val s = timeline.strokes.getOrNull(currentStroke) ?: return 0f
            if (atArmedStart()) return 0f
            val span = s.contactTo - s.contactFrom
            return if (span <= 0) 0f else ((currentIndex - s.contactFrom).toFloat() / span).coerceIn(0f, 1f)
        }

    /**
     * Pressure and speed of stroke [strokeIndex] over its time on the paper, [samples] values each (first touch to
     * last contact, evenly spaced in time). p is clamped to 0..1; v is in mm/s.
     */
    fun curve(strokeIndex: Int, samples: Int = 64): PerfCurve {
        val n = max(2, samples)
        val s = timeline.strokes.getOrNull(strokeIndex) ?: return PerfCurve(FloatArray(n), FloatArray(n))
        val p = FloatArray(n)
        val v = FloatArray(n)
        val span = s.contactTo - s.contactFrom
        for (j in 0 until n) {
            val f = s.contactFrom + span * j.toDouble() / (n - 1)
            val i0 = floor(f).toInt().coerceIn(s.contactFrom, s.contactTo)
            val i1 = min(s.contactTo, i0 + 1)
            val k = (f - i0).toFloat()
            p[j] = (timeline.p[i0] + (timeline.p[i1] - timeline.p[i0]) * k).coerceIn(0f, 1f)
            v[j] = max(0f, timeline.v[i0] + (timeline.v[i1] - timeline.v[i0]) * k)
        }
        return PerfCurve(p, v)
    }

    private fun writingOrLift(): Boolean {
        if (atArmedStart()) return false
        val i = currentIndex
        val seg = timeline.segAt(i)
        return timeline.stroke[i] >= 0 && seg != PerfSeg.AIR && seg != PerfSeg.DIP
    }

    private fun restOrSeal(): Boolean {
        if (atArmedStart()) return false
        val seg = timeline.segAt(currentIndex)
        return seg == PerfSeg.SEAL || seg == PerfSeg.TO_REST
    }

    /** Places the head just before stroke [k] and plays that one stroke, then pauses ([stepDone]). */
    private fun goStroke(k: Int) {
        val st = timeline.strokes
        scrubbing = false
        stepDone = false
        if (k >= st.size) {
            jump(timeline.size)
            stopAt = -1
            playing = false
            return
        }
        val i = max(0, k)
        jump(st[i].from)
        armed = i
        stopAt = st[i].to
        playing = true
    }

    /**
     * The "next stroke" key (design `performer.phaseOps`): while dipping, skips the dip and writes stroke 1; in the
     * air, writes the stroke it was flying to; while writing, finishes that stroke at once and writes the next one
     * (after the last stroke: jumps to the very end); while the brush returns / the seal stamps, finishes the seal at
     * once. The stroke it lands on is played and then the player pauses. Returns false when there is nothing to do
     * (already done).
     */
    fun nextStroke(): Boolean {
        if (done || timeline.strokes.isEmpty()) return false
        if (restOrSeal()) {
            goStroke(timeline.strokes.size)
            return true
        }
        val s = currentStroke
        goStroke(if (writingOrLift()) s + 1 else s)
        return true
    }

    /**
     * The "previous stroke" key (design `performer.phaseOps`): during the opening dip, back to the very start (dips
     * again, then writes stroke 1); in the air, the stroke before the one it was flying to; while writing, the stroke
     * before this one (stroke 1 is rewritten); during the return / seal and when done, the last stroke (the seal is
     * cleared). Always a backward move, so [inkEpoch] goes up. The stroke it lands on is played, then the player pauses.
     */
    fun prevStroke(): Boolean {
        val st = timeline.strokes
        if (st.isEmpty()) return false
        if (done || restOrSeal()) {
            goStroke(st.size - 1)
            return true
        }
        if (!atArmedStart() && currentIndex < st[0].from) {
            jump(0)
            scrubbing = false
            stepDone = false
            stopAt = st[0].to
            playing = true
            return true
        }
        goStroke(currentStroke - 1)
        return true
    }

    /**
     * Jumps into stroke [strokeIndex]: [fraction] 0..1 of its time on the paper (0 = first touch, 1 = last contact),
     * and pauses there.
     */
    fun seek(strokeIndex: Int, fraction: Float) {
        val s = timeline.strokes.getOrNull(strokeIndex) ?: return
        val idx = (s.contactFrom + (s.contactTo - s.contactFrom) * fraction.coerceIn(0f, 1f)).roundToInt()
        jump(idx + 1)
        stopAt = -1
        stepDone = false
        scrubbing = false
        playing = false
    }

    /**
     * Jumps into the seal part: [fraction] 0..1 of it (0 = the brush is back on the rest, 1 = the print is whole and
     * the sheet is done), and pauses there. The debug `wseal` command; the keys never need it.
     */
    fun seekSeal(fraction: Float) {
        val n = timeline.size - timeline.sealFrom
        jump(timeline.sealFrom + (n * fraction.coerceIn(0f, 1f)).roundToInt())
        stopAt = -1
        stepDone = false
        scrubbing = false
        playing = false
    }

    /**
     * Starts dragging the brush through time (interaction I4). The stroke being dragged is the one being written; in
     * the air or during a mid-character dip, the next one; when done, the last one (the seal is cleared). Returns
     * false, and changes nothing, where dragging does not apply: before the first stroke's flight ("drag once it is
     * writing") and while the brush returns / the seal stamps. Play is paused for the drag.
     */
    fun scrubBegin(): Boolean {
        val st = timeline.strokes
        if (st.isEmpty()) return false
        val k: Int
        if (done) {
            k = st.size - 1
        } else {
            if (restOrSeal()) return false
            if (!atArmedStart() && currentIndex < st[0].from) return false
            k = currentStroke
        }
        scrubStroke = k
        scrubAnchor = head.coerceIn(st[k].from, st[k].to + 1)
        scrubbing = true
        playing = false
        stopAt = -1
        stepDone = false
        backlog = 0.0
        return true
    }

    /**
     * Drag update. [metersAlongHeadRight] is the hand's displacement since [scrubBegin] projected on the head's
     * horizontal right vector (total, not per call): +0.10 m = the whole dragged stroke forward, negative rewinds;
     * the head stays inside that stroke (from just before its flight to the end of its lift). Moving left bumps
     * [inkEpoch]. Ignored outside a drag.
     */
    fun scrubBy(metersAlongHeadRight: Float) {
        if (!scrubbing) return
        val s = timeline.strokes.getOrNull(scrubStroke) ?: return
        val span = s.to + 1 - s.from
        val target = (scrubAnchor + (metersAlongHeadRight / SCRUB_STROKE_M * span).roundToInt()).coerceIn(s.from, s.to + 1)
        if (target != head) jump(target)
    }

    /** Ends the drag; the player stays paused where the hand let go. */
    fun scrubEnd() {
        scrubbing = false
        playing = false
    }

    companion object {
        val SPEEDS = floatArrayOf(1f, 0.5f, 0.25f)

        /** Hand travel that covers one whole stroke while dragging (m). */
        const val SCRUB_STROKE_M = 0.10f

        /** One [advance] never passes more than this much timeline (s) ... */
        const val MAX_STEP_S = 0.25

        /** ... and at most this much is remembered to catch up later (s). */
        const val MAX_BACKLOG_S = 1.0

        private const val EPS = 1e-6
    }
}
