package io.embodit.brushtip.domain

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/** The two ways to open an item (v0.2): the brush writes by itself, or the ghost brush over the user's paper. */
enum class Mode { WATCH, WRITE }

/** Where the Watch sheet is shown (ink-brush design `spatialLayout.views`). The user stays seated: the content moves. */
enum class WatchView(val id: String) {
    DESK("desk"), TOP("top"), SIDE("side"), CLOSE("close");

    fun next(): WatchView = values()[(ordinal + 1) % values().size]

    companion object {
        fun byId(id: String?): WatchView? = values().firstOrNull { it.id.equals(id, true) || it.name.equals(id, true) }
    }
}

/**
 * The transform of the Watch sheet's root in Stage metres. The root's local space is the sheet: origin at the sheet
 * centre, +x the writer's right, +y the sheet's normal, +z towards the writer; one local unit is one metre x [scale].
 */
data class ViewPose(val position: Vec3, val rotation: Quat4, val scale: Float) {
    fun toWorld(local: Vec3): Vec3 = position + rotation.rotate(local * scale)
}

/** Where the sheet lies on the desk: its centre and its two horizontal unit axes (right, and away from the writer). */
data class SheetBase(val center: Vec3, val right: Vec3, val away: Vec3) {
    val rotation: Quat4
        get() = Quat4.fromBasis(right, Vec3.UP, -away)

    companion object {
        fun of(f: PaperFrame, upMm: Float = 1f): SheetBase {
            val r = f.pose.right
            val a = f.pose.away
            return SheetBase(f.toWorld(Mm(0f, 0f), upMm), Vec3(r.x, 0f, r.z), Vec3(a.x, 0f, a.z))
        }
    }
}

/**
 * The four views as pure maths: view + sheet base + the eye the view was taken for + the brush tip (sheet-local
 * metres) + the previous state + dt -> the root transform. Head pose never steers anything here: [eye] is a position
 * sampled once when the view is chosen (a placement, like the plates), not a per-frame input.
 *
 * - DESK: flat where the paper is.
 * - TOP: the sheet tilted [TOP_TILT_DEG] up towards the user about its near edge, then brought to [TOP_AHEAD_M]
 *   ahead and [TOP_BELOW_M] below the eye, so it reads like a look from above.
 * - SIDE: turned 90 degrees about its vertical axis (its left edge towards the user, so the inkstone on the right
 *   ends up behind the sheet) and raised to [SIDE_BELOW_M] below the eye: the eye sits low to the paper.
 * - CLOSE: x [CLOSE_SCALE] about the brush tip, the tip held near a point [CLOSE_AHEAD_M] ahead and
 *   [CLOSE_BELOW_M] below the eye; the sheet only follows once the tip has left a dead zone of [CLOSE_DEAD_M], with
 *   smoothing and a speed limit of [CLOSE_MAX_SPEED] m/s.
 *
 * SIDE and CLOSE bring the sheet up between the eyes and the desk, with a standing brush up to eye level: they are
 * placed [AVOID_DEG] to the writing hand's side of the desk direction (the Watch plate stays in view on the other
 * side of the desk), and further that way while the main window would still be behind them.
 */
class WatchViews {
    var view: WatchView = WatchView.DESK
        private set

    /** The transform in force (after easing). */
    var pose: ViewPose? = null
        private set

    private var from: ViewPose? = null
    private var t = 1f
    private var focus: P2? = null

    /** 0..1 of the running transition (1 = settled). */
    val progress: Float
        get() = t

    /** What CLOSE holds at the anchor point (sheet-local metres), for the tests and the dump. */
    val closeFocus: P2?
        get() = focus

    fun reset() {
        pose = null
        from = null
        t = 1f
        focus = null
        view = WatchView.DESK
    }

    /**
     * One frame. [tip] is the brush tip in sheet-local metres (x right, z towards the writer). [windowDir] is the
     * horizontal unit direction from the eye to the main window's centre, null while the window is closed.
     */
    fun step(view: WatchView, base: SheetBase, eye: Vec3?, windowDir: P2?, tip: P2, dt: Double, rightHand: Boolean = true): ViewPose {
        val cur = pose
        if (view != this.view || cur == null) {
            from = cur
            t = if (cur == null) 1f else 0f
            this.view = view
            if (view == WatchView.CLOSE) focus = tip
        }
        val target = when {
            eye == null || view == WatchView.DESK -> desk(base)
            view == WatchView.TOP -> top(base, eye)
            view == WatchView.SIDE -> side(base, eye, windowDir, rightHand)
            else -> {
                focus = follow(focus ?: tip, tip, dt)
                close(base, eye, windowDir, focus ?: tip, rightHand)
            }
        }
        if (t < 1f) t = (t + (dt / TRANSITION_S).toFloat()).coerceAtMost(1f)
        val f = from
        val out = if (f == null || t >= 1f) target else blend(f, target, ease(t))
        pose = out
        return out
    }

    /** CLOSE: the focus point follows the tip only outside the dead zone, smoothed and speed limited (world metres). */
    private fun follow(focus: P2, tip: P2, dt: Double): P2 {
        val d = tip - focus
        val dist = d.length * CLOSE_SCALE
        if (dist <= CLOSE_DEAD_M || dt <= 0.0) return focus
        // where the focus should be so that the tip sits on the rim of the dead zone
        val want = d * ((dist - CLOSE_DEAD_M) / dist)
        val k = (1 - exp(-dt / CLOSE_TAU_S)).toFloat()
        var move = want * k
        val limit = (CLOSE_MAX_SPEED * dt).toFloat() / CLOSE_SCALE
        if (move.length > limit) move = move * (limit / move.length)
        return focus + move
    }

    companion object {
        const val TRANSITION_S = 0.4
        const val TOP_TILT_DEG = 57f
        const val TOP_AHEAD_M = 0.62f
        const val TOP_BELOW_M = 0.36f
        const val SIDE_AHEAD_M = 0.62f
        const val SIDE_BELOW_M = 0.14f
        const val CLOSE_SCALE = 2.5f
        const val CLOSE_AHEAD_M = 0.66f
        const val CLOSE_BELOW_M = 0.30f
        const val CLOSE_DEAD_M = 0.08f
        const val CLOSE_TAU_S = 0.35 / 3
        const val CLOSE_MAX_SPEED = 0.25
        const val AVOID_DEG = 38f
        const val SHEET_M = 0.24f

        fun ease(k: Float): Float {
            val x = k.coerceIn(0f, 1f)
            return if (x < 0.5f) 4 * x * x * x else 1 - (-2 * x + 2).let { it * it * it } / 2
        }

        fun desk(base: SheetBase) = ViewPose(base.center, base.rotation, 1f)

        /** Horizontal unit direction from the eye to the sheet (the sheet's own away axis when the eye is right above). */
        fun ahead(base: SheetBase, eye: Vec3): P2 {
            val d = P2(base.center.x - eye.x, base.center.z - eye.z)
            return if (d.length < 0.05f) P2(base.away.x, base.away.z) else d.normalized()
        }

        /** Where SIDE and CLOSE go: [AVOID_DEG] to the writing hand's side of the desk direction, clear of the window. */
        fun aside(base: SheetBase, eye: Vec3, windowDir: P2?, rightHand: Boolean = true): P2 =
            clearOfWindow(ahead(base, eye).turned(if (rightHand) AVOID_DEG else -AVOID_DEG), windowDir, rightHand)

        /** [dir] turned away from the window direction until it is [AVOID_DEG] off it (unchanged when already clear). */
        fun clearOfWindow(dir: P2, windowDir: P2?, rightHand: Boolean = true): P2 {
            windowDir ?: return dir
            val a = atan2(dir.z, dir.x)
            val w = atan2(windowDir.z, windowDir.x)
            var d = a - w
            while (d > PI) d -= 2 * PI.toFloat()
            while (d < -PI) d += 2 * PI.toFloat()
            val need = Math.toRadians(AVOID_DEG.toDouble()).toFloat()
            if (abs(d) >= need) return dir
            // in Stage space (x right, z back) a larger atan2 angle is further to the viewer's right. Always on to the
            // writing hand's side: back towards the desk the sheet would end up over the Watch plate
            val to = w + if (rightHand) need else -need
            return P2(cos(to), sin(to))
        }

        fun top(base: SheetBase, eye: Vec3): ViewPose {
            val a = ahead(base, eye)
            val tilt = Quat4.axisAngle(Vec3.RIGHT, Math.toRadians(TOP_TILT_DEG.toDouble()).toFloat())
            val c = Vec3(eye.x + a.x * TOP_AHEAD_M, eye.y - TOP_BELOW_M, eye.z + a.z * TOP_AHEAD_M)
            return ViewPose(c, (base.rotation * tilt).normalized(), 1f)
        }

        fun side(base: SheetBase, eye: Vec3, windowDir: P2?, rightHand: Boolean = true): ViewPose {
            val a = aside(base, eye, windowDir, rightHand)
            // the sheet's left edge towards the user: local +x points away along the line of sight
            val x = Vec3(a.x, 0f, a.z)
            val z = x.cross(Vec3.UP)
            val c = Vec3(eye.x + a.x * SIDE_AHEAD_M, eye.y - SIDE_BELOW_M, eye.z + a.z * SIDE_AHEAD_M)
            return ViewPose(c, Quat4.fromBasis(x, Vec3.UP, z).normalized(), 1f)
        }

        /** CLOSE: the sheet flat as on the desk, scaled, placed so that [focus] sits on the anchor point. */
        fun close(base: SheetBase, eye: Vec3, windowDir: P2?, focus: P2, rightHand: Boolean = true): ViewPose {
            val a = aside(base, eye, windowDir, rightHand)
            val anchor = Vec3(eye.x + a.x * CLOSE_AHEAD_M, eye.y - CLOSE_BELOW_M, eye.z + a.z * CLOSE_AHEAD_M)
            val rot = base.rotation
            return ViewPose(anchor - rot.rotate(Vec3(focus.x, 0f, focus.z) * CLOSE_SCALE), rot, CLOSE_SCALE)
        }

        fun blend(a: ViewPose, b: ViewPose, k: Float): ViewPose = ViewPose(a.position.lerp(b.position, k), slerp(a.rotation, b.rotation, k), a.scale + (b.scale - a.scale) * k)

        fun slerp(a: Quat4, b0: Quat4, k: Float): Quat4 {
            var b = b0
            var d = a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w
            if (d < 0f) {
                b = Quat4(-b.x, -b.y, -b.z, -b.w)
                d = -d
            }
            if (d > 0.9995f) return Quat4(a.x + (b.x - a.x) * k, a.y + (b.y - a.y) * k, a.z + (b.z - a.z) * k, a.w + (b.w - a.w) * k).normalized()
            val th = acos(d.coerceIn(-1f, 1f))
            val s = sin(th)
            val wa = sin((1 - k) * th) / s
            val wb = sin(k * th) / s
            return Quat4(a.x * wa + b.x * wb, a.y * wa + b.y * wb, a.z * wa + b.z * wb, a.w * wa + b.w * wb).normalized()
        }

        /** Degrees below eye level of [p] seen from [eye] (negative = above). */
        fun belowDeg(eye: Vec3, p: Vec3): Float {
            val h = hypot(p.x - eye.x, p.z - eye.z)
            return Math.toDegrees(atan2((eye.y - p.y).toDouble(), h.toDouble())).toFloat()
        }

        /**
         * True when [p] seen from [eye] falls inside the main window: the window's centre is [windowDist] along
         * [windowDir] at eye height, [halfW] x [halfH] metres, facing the eye.
         */
        fun coversWindow(eye: Vec3, windowDir: P2, windowDist: Float, halfW: Float, halfH: Float, p: Vec3): Boolean {
            val d = p - eye
            val along = d.x * windowDir.x + d.z * windowDir.z
            if (along <= 0.01f || along >= windowDist) return false
            val k = windowDist / along
            val side = (d.x * -windowDir.z + d.z * windowDir.x) * k
            val up = d.y * k
            return abs(side) <= halfW && abs(up) <= halfH
        }
    }
}

/**
 * Drag-scrub mapping (ink-brush design `performer.transport.scrub`): the head's horizontal right vector is taken once
 * at the press; the hand's total displacement since the press is projected on it. Turning the head during the drag
 * changes nothing, because the head is never read again.
 */
class ScrubAxis(headRight: Vec3) {
    val axis: Vec3 = Vec3(headRight.x, 0f, headRight.z).let { if (it.length < 1e-3f) Vec3.RIGHT else it.normalized() }

    /** Metres along the axis for the hand's total displacement since the press (Stage metres). */
    fun along(totalDisplacement: Vec3): Float = totalDisplacement.dot(axis)
}

/** Stroke-order numbers: one label per stroke at the place the tip first touches the paper (paper mm). */
object WatchNumbers {
    /** The first contact point of every stroke. */
    fun starts(tl: Timeline): List<P2> = tl.strokes.map { P2(tl.x[it.contactFrom], tl.z[it.contactFrom]) }

    /**
     * Where the label is drawn: [offMm] behind the start against the stroke's first direction, so the number does not
     * sit on the ink, kept inside the cell.
     */
    fun labels(tl: Timeline, offMm: Float = 9f, limitMm: Float = 94f): List<P2> = tl.strokes.map { s ->
        val a = P2(tl.x[s.contactFrom], tl.z[s.contactFrom])
        val j = (s.contactFrom + 30).coerceAtMost(s.contactTo)
        val d = P2(tl.x[j] - a.x, tl.z[j] - a.z)
        val dir = if (d.length < 0.5f) P2(1f, 0f) else d.normalized()
        P2((a.x - dir.x * offMm).coerceIn(-limitMm, limitMm), (a.z - dir.z * offMm).coerceIn(-limitMm, limitMm))
    }

    fun glyph(index: Int): String = if (index in 0 until 20) String(Character.toChars(0x2460 + index)) else (index + 1).toString()
}
