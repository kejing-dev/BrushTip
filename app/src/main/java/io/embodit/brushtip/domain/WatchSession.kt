package io.embodit.brushtip.domain

import io.embodit.brushtip.domain.ink.InkCanvas
import io.embodit.brushtip.domain.ink.InkSample
import io.embodit.brushtip.domain.ink.StrokeTemplate
import kotlin.math.max

/** What the Watch window and plate show (written by the scene at a low rate, only when something changed). */
data class WatchState(
    val playing: Boolean = true,
    /** 1, 0.5 or 0.25. */
    val speed: Float = 1f,
    val view: WatchView = WatchView.DESK,
    val curves: Boolean = true,
    val numbers: Boolean = false,
    val phase: PerformerPlayer.Phase = PerformerPlayer.Phase.FROM_REST,
    /** Current stroke (0-based) and how many the character has; 0 strokes while the timeline is being built. */
    val stroke: Int = 0,
    val strokes: Int = 0,
    val seg: PerfSeg = PerfSeg.FROM_REST,
    /** The sheet is finished and sealed. */
    val done: Boolean = false,
    /** The stepped stroke is finished and the brush waits. */
    val stepDone: Boolean = false,
    val replayTick: Int = 0,
) {
    fun line(): String = "watch playing=$playing speed=$speed view=${view.id} curves=$curves numbers=$numbers phase=$phase stroke=${stroke + 1}/$strokes seg=${seg.id} done=$done"
}

/** What the scene reports back: the read-outs of the play head. */
data class WatchProgress(val playing: Boolean, val phase: PerformerPlayer.Phase, val stroke: Int, val strokes: Int, val seg: PerfSeg, val done: Boolean, val stepDone: Boolean)

/** A transport command on its way from a key (or the debug receiver) to the player in the frame loop. */
sealed interface WatchCmd {
    object Play : WatchCmd
    object Pause : WatchCmd
    object Toggle : WatchCmd
    object Next : WatchCmd
    object Prev : WatchCmd
    object Replay : WatchCmd
    data class Seek(val stroke: Int, val fraction: Float) : WatchCmd
    data class Scrub(val stroke: Int, val fraction: Float) : WatchCmd
    data class Seal(val fraction: Float) : WatchCmd
}

/** The pure part of the Watch keys: what a key does to the state, before the scene confirms it. */
object WatchFlow {
    fun cycleSpeed(speed: Float): Float = if (speed == 1f) 0.5f else if (speed == 0.5f) 0.25f else 1f

    fun snapSpeed(speed: Float): Float = PerformerPlayer.SPEEDS.minByOrNull { kotlin.math.abs(it - speed) } ?: 1f

    /** The state after a transport command was queued (the scene's next report corrects whatever the player decides). */
    fun expect(w: WatchState, cmd: WatchCmd): WatchState = when (cmd) {
        WatchCmd.Play -> w.copy(playing = true, stepDone = false)
        WatchCmd.Pause -> w.copy(playing = false)
        WatchCmd.Toggle -> if (w.done) w.copy(playing = true, done = false, replayTick = w.replayTick + 1) else w.copy(playing = !w.playing)
        WatchCmd.Replay -> w.copy(playing = true, done = false, stepDone = false, replayTick = w.replayTick + 1)
        WatchCmd.Next -> if (w.done) w else w.copy(playing = true, stepDone = false)
        WatchCmd.Prev -> w.copy(playing = true, done = false, stepDone = false)
        is WatchCmd.Seek, is WatchCmd.Scrub, is WatchCmd.Seal -> w.copy(playing = false)
    }

    /** The scene's read-outs folded into the state; the same state object when nothing changed (no recomposition). */
    fun report(w: WatchState, p: WatchProgress): WatchState {
        val n = w.copy(playing = p.playing, phase = p.phase, stroke = p.stroke, strokes = p.strokes, seg = p.seg, done = p.done, stepDone = p.stepDone)
        return if (n == w) w else n
    }

    /** A fresh sheet for another item / school: the switches, speed and view stay. */
    fun fresh(w: WatchState): WatchState = w.copy(playing = true, phase = PerformerPlayer.Phase.FROM_REST, stroke = 0, strokes = 0, seg = PerfSeg.FROM_REST, done = false, stepDone = false)
}

/**
 * One sheet being written: the timeline, its player and the ink canvas, stepped together (ink-brush design
 * `brushModel.lowFps`). [advance] moves the play head by wall-clock time; [deposit] hands every newly passed timeline
 * frame to the canvas exactly once, in slices, following the player's ink-epoch contract: after a backward move the
 * canvas is cleared and frames from 0 are deposited again, a few hundred per call, so a render frame never stalls.
 *
 * The seal: while the play head is in the timeline's seal part the print comes up at ([sealX], [sealZ]) with rising
 * progress; when the last frame is deposited the print is whole, [sealed] turns true and exactly one save request is
 * raised for this sheet ([takeSaveRequest]). A replay or any backward move clears sheet and seal and arms the request
 * again.
 *
 * Threads: the player belongs to the thread that steps the timeline (the scene's frame loop). The ink may be laid by
 * one other thread: that thread only calls `deposit(epoch, head, maxFrames)` with the two numbers the stepping thread
 * read from the player, and never touches the player; [pending], [sealed] and [takeSaveRequest] may be read from the
 * stepping thread meanwhile. The canvas has its own locks for the display tiles.
 */
class WatchSession(
    val timeline: Timeline,
    val canvas: InkCanvas,
    private val sealPolys: List<FloatArray>,
    val sealX: Float = SEAL_X_MM,
    val sealZ: Float = SEAL_Z_MM,
    autoplay: Boolean = true,
    /** The copybook outline of each stroke ([templates]): the ink then is the character on the copybook. */
    templates: List<StrokeTemplate?> = emptyList(),
    /** The square the seal outlines live in and the share of the face they take (`InkCanvas.stampSeal`). */
    private val sealExtentMm: Float = 200f,
    private val sealFill: Float = 0.78f,
) {
    init {
        canvas.setTemplates(templates)
    }


    val player = PerformerPlayer(timeline, autoplay)
    @Volatile private var seenEpoch = player.inkEpoch
    @Volatile private var cursor = 0
    private var sealShown = 0f
    private var saveArmed = true
    @Volatile private var savePending = false

    /** Save requests raised so far (tests: exactly one per finished sheet). */
    @Volatile
    var saveRequests = 0
        private set

    /** The print is whole on this sheet. */
    @Volatile
    var sealed = false
        private set

    /** Timeline frames the canvas still has to catch up with. */
    val pending: Int
        get() = if (player.inkEpoch != seenEpoch) player.head else (player.head - cursor).coerceAtLeast(0)

    /** Frames deposited in this epoch. */
    val deposited: Int
        get() = cursor

    fun advance(dtSeconds: Double): Int = player.advance(dtSeconds)

    /** Deposits up to [maxFrames] waiting frames; returns how many are still waiting. */
    fun deposit(maxFrames: Int = SLICE): Int {
        val left = deposit(player.inkEpoch, player.head, maxFrames)
        player.inkTaken()
        return left
    }

    /**
     * The same for an ink thread: [epoch] and [head] are the player's `inkEpoch` and `head` as the stepping thread
     * read them. One caller at a time.
     */
    @Synchronized
    fun deposit(epoch: Int, head: Int, maxFrames: Int): Int {
        if (epoch != seenEpoch) {
            seenEpoch = epoch
            canvas.clear()
            cursor = 0
            sealShown = 0f
            sealed = false
            saveArmed = true
            savePending = false
        }
        if (head <= cursor) return 0
        val until = minOf(head, cursor + max(1, maxFrames))
        val tl = timeline
        val dt = tl.dt.toFloat()
        var sealK = Float.NaN
        for (i in cursor until until) {
            if (tl.isRefill(i)) canvas.refill()
            val contact = tl.isContact(i)
            canvas.deposit(InkSample(tl.x[i], tl.z[i], tl.p[i], tl.v[i], if (contact) tl.h[i] else max(tl.h[i], 1f), dt, tl.stroke[i], tl.arc[i]))
            if (i >= tl.sealFrom) sealK = (i + 1 - tl.sealFrom).toFloat() / (tl.size - tl.sealFrom)
        }
        cursor = until
        if (!sealK.isNaN()) {
            val p = sealPrint(sealK)
            if (p != sealShown) {
                canvas.stampSeal(sealPolys, sealX, sealZ, progress = p, polyExtentMm = sealExtentMm, glyphFill = sealFill)
                sealShown = p
            }
        }
        if (cursor >= tl.size && !sealed) {
            canvas.settle()
            if (sealShown < 1f) {
                canvas.stampSeal(sealPolys, sealX, sealZ, progress = 1f, polyExtentMm = sealExtentMm, glyphFill = sealFill)
                sealShown = 1f
            }
            sealed = true
            if (saveArmed) {
                saveArmed = false
                savePending = true
                saveRequests++
            }
        }
        return head - cursor
    }

    /** True once per finished sheet: the caller plays the tick and saves the work. */
    fun takeSaveRequest(): Boolean {
        val r = savePending
        savePending = false
        return r
    }

    /** `wscrub`: stroke [stroke] dragged to [fraction] of its time on the paper through scrubBegin / scrubBy / scrubEnd. */
    fun scrubTo(stroke: Int, fraction: Float): Boolean {
        val s = timeline.strokes.getOrNull(stroke) ?: return false
        player.seek(stroke, 0f)
        if (!player.scrubBegin()) return false
        val anchor = player.head
        val target = s.contactFrom + ((s.contactTo - s.contactFrom) * fraction.coerceIn(0f, 1f)).toInt() + 1
        val span = s.to + 1 - s.from
        player.scrubBy((target - anchor).toFloat() / span * PerformerPlayer.SCRUB_STROKE_M)
        player.scrubEnd()
        return true
    }

    fun apply(cmd: WatchCmd) {
        when (cmd) {
            WatchCmd.Play -> player.play()
            WatchCmd.Pause -> player.pause()
            WatchCmd.Toggle -> player.toggle()
            WatchCmd.Next -> player.nextStroke()
            WatchCmd.Prev -> player.prevStroke()
            WatchCmd.Replay -> player.replay()
            is WatchCmd.Seek -> player.seek(cmd.stroke, cmd.fraction)
            is WatchCmd.Scrub -> scrubTo(cmd.stroke, cmd.fraction)
            is WatchCmd.Seal -> player.seekSeal(cmd.fraction)
        }
    }

    fun progress(): WatchProgress {
        val p = player
        val done = p.done && sealed && seenEpoch == p.inkEpoch
        return WatchProgress(p.playing, p.phase, p.currentStroke.coerceAtLeast(0), timeline.strokes.size, if (p.done) PerfSeg.DONE else timeline.segAt(p.currentIndex), done, p.stepDone)
    }

    companion object {
        /** Where the seal lands on the sheet (ink-brush design `performer.seal`): the writer's bottom right. */
        const val SEAL_X_MM = 78f
        const val SEAL_Z_MM = 86f

        /** Frames per [deposit] call while catching up. */
        const val SLICE = 120

        /** The print comes up between 30 % and 70 % of the seal part (the stone lands at 0.58 in the sample). */
        fun sealPrint(k: Float): Float = ((k - 0.3f) / 0.4f).coerceIn(0f, 1f)

        /**
         * The copybook outlines of [inputs] (what the timeline was built from) cut for [canvas]: the centre line is the
         * performer's own ([Performer.strokeGeom]), so the tip is always on it.
         */
        fun templates(canvas: InkCanvas, inputs: List<PerfStrokeInput>): List<StrokeTemplate?> = inputs.map { input ->
            val g = Performer.strokeGeom(input.polys, input.median)
            val centre = FloatArray(g.pts.size * 2) { g.pts[it / 2][it % 2].toFloat() }
            val polys = input.polys.map { poly -> FloatArray(poly.size * 2) { poly[it / 2][it % 2].toFloat() } }
            canvas.template(polys, centre, Performer.STEP.toFloat())
        }

        /** The outline of a styled glyph as seal polygons: x, z pairs in mm about the cell centre, as it reads on paper. */
        fun sealPolys(glyph: StyledGlyph): List<FloatArray> = glyph.strokes.flatMap { st ->
            st.polys.map { poly ->
                val out = FloatArray(poly.size * 2)
                poly.forEachIndexed { i, q ->
                    val mm = Performer.g2mm(q.x, q.y)
                    out[i * 2] = mm[0].toFloat()
                    out[i * 2 + 1] = mm[1].toFloat()
                }
                out
            }
        }

        /** The brush pose of timeline frame [f] for the deforming tip mesh (design `performer.brushPose`). */
        fun pose(f: PerfFrame, hand: Hand): BrushDriver.Pose {
            val lean = Math.toRadians(f.lean.toDouble().coerceIn(0.0, 90.0))
            val hold = Math.toRadians(4.0)
            val m0x = if (hand == Hand.RIGHT) 0.4472 else -0.4472
            val m0z = 0.8944
            // down the shaft: straight down, leaning with the travel (the hairs trail along `ang`), plus the hand's 4 degrees
            val upright = kotlin.math.cos(lean)
            var ax = kotlin.math.cos(f.ang.toDouble()) * kotlin.math.sin(lean) - m0x * kotlin.math.tan(hold) * upright
            var ay = -upright
            var az = kotlin.math.sin(f.ang.toDouble()) * kotlin.math.sin(lean) - m0z * kotlin.math.tan(hold) * upright
            val l = kotlin.math.sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-6)
            ax /= l
            ay /= l
            az /= l
            val down = f.h <= 0.3f && f.contact
            val p = if (down) f.p.toDouble().coerceIn(0.0, 1.0) else 0.0
            val w = if (down) (1.0 + 17.0 * Math.pow(p, 1.3)) else 0.6
            return BrushDriver.Pose(f.x.toDouble(), f.z.toDouble(), max(0f, f.h).toDouble(), p * PRESS_MM, doubleArrayOf(ax, ay, az), f.ang.toDouble(), max(0.6, w), p, Math.toDegrees(kotlin.math.acos((-ay).coerceIn(-1.0, 1.0))))
        }

        /** Press depth at full pressure (design: p x 15 mm, shown as the tip bending and spreading on the paper). */
        const val PRESS_MM = 15.0
    }
}
