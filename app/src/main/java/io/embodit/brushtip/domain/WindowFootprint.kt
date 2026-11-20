package io.embodit.brushtip.domain

import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Where the system window lands, and keeping the 3D subject out of it (v0.2.2, QA #5 q5-1; profile D9 改·补 / D20).
 *
 * The system opens a Planar window on the line of sight at the moment of the open, pitch included, about 1.75 m out,
 * its face square to that line (native-window-move §4 / §7.9). SDK 6.1 gives no window pose and no way to set one, and
 * since v0.2.1 the window opens at once whatever the head does (no LevelGate). So the subject moves instead: the S01
 * sheet with its ghost brush, and the panel key, are placed clear of the window's estimated footprint, at least
 * [MARGIN_DEG] off its side edges (or [V_MARGIN_DEG] clear of its top / bottom incl. the system controls under it).
 *
 * Pure: an estimate from the head pose at the open, angular overlap tests, and the smallest yaw offset that clears.
 */
object WindowFootprint {
    /** Window centre distance along the line of sight (native-window-move §4, simulator-measured). */
    const val DIST_M = 1.75f

    /** Metres per window dp: never less than the measured 1.5–1.75 mm / dp (aquarium / kinetica lessons). */
    const val MIN_DP_M = 0.00175f

    /** System controls under the window (dot, ×, grab bar, −): about 60 dp (native-window-move §2). */
    const val CONTROLS_DP = 60f

    /** The TabBar pill above the window's top edge (pages with tabs): about 88 dp (traffic-signals q3-3). */
    const val TABBAR_DP = 88f

    /** Horizontal clearance between the window's side edge and the subject, as seen from the eye. */
    const val MARGIN_DEG = 10f

    /** Vertical clearance when the subject is wholly above / below the window (its controls band included; the 1.75 mm / dp floor is already the high end). */
    const val V_MARGIN_DEG = 1f

    /**
     * The window as opened from [eye] looking at [yawDeg] (Compass) / [pitchDeg] (+ up). [right] is horizontal, [fwd] the
     * line of sight, [up] square to both; half sizes in metres, [below] includes the system controls.
     */
    data class Est(val eye: Vec3, val yawDeg: Float, val pitchDeg: Float, val fwd: Vec3, val right: Vec3, val up: Vec3, val dist: Float, val halfW: Float, val above: Float, val below: Float) {
        val center: Vec3
            get() = eye + fwd * dist

        /** Half widths as angles from the line of sight (deg): left/right, up, down. */
        val halfWDeg: Float
            get() = deg(atan(halfW / dist))
        val upDeg: Float
            get() = deg(atan(above / dist))
        val downDeg: Float
            get() = deg(atan(below / dist))
    }

    /** Angular box of a set of points in the window's frame: u = right of the line of sight, w = above it (deg). */
    data class Box(val uMin: Float, val uMax: Float, val wMin: Float, val wMax: Float)

    fun estimate(eye: Vec3, yawDeg: Float, pitchDeg: Float, dpM: Float, wDp: Float, hDp: Float, tabs: Boolean = false): Est {
        val m = max(dpM, MIN_DP_M)
        val p = Math.toRadians(pitchDeg.toDouble())
        val flat = Compass.dirOfYaw(yawDeg)
        val fwd = (flat * cos(p).toFloat() + Vec3.UP * sin(p).toFloat()).normalized()
        val right = fwd.cross(Vec3.UP).normalized()
        val up = right.cross(fwd).normalized()
        val above = hDp / 2 * m + if (tabs) TABBAR_DP * m else 0f
        return Est(eye, yawDeg, pitchDeg, fwd, right, up, DIST_M, wDp / 2 * m, above, hDp / 2 * m + CONTROLS_DP * m)
    }

    /** The angular box of [points] seen from the window's eye; null when any point is beside / behind the eye. */
    fun boxOf(e: Est, points: List<Vec3>): Box? {
        var uMin = Float.MAX_VALUE
        var uMax = -Float.MAX_VALUE
        var wMin = Float.MAX_VALUE
        var wMax = -Float.MAX_VALUE
        for (pt in points) {
            val v = pt - e.eye
            val f = v.dot(e.fwd)
            if (f <= 1e-3f) return null
            val u = deg(atan2(v.dot(e.right), f))
            val w = deg(atan2(v.dot(e.up), f))
            uMin = min(uMin, u)
            uMax = max(uMax, u)
            wMin = min(wMin, w)
            wMax = max(wMax, w)
        }
        return Box(uMin, uMax, wMin, wMax)
    }

    /**
     * True when the subject [points] overlap the window, or come within [MARGIN_DEG] of its sides while level with it
     * (within [V_MARGIN_DEG] of its top / bottom band). Points behind the line of sight's plane count as clear.
     */
    fun overlaps(e: Est, points: List<Vec3>): Boolean {
        val ahead = points.filter { (it - e.eye).dot(e.fwd) > 1e-3f }
        val b = boxOf(e, ahead) ?: return false
        return ahead.isNotEmpty() && hit(e, b)
    }

    private fun hit(e: Est, b: Box): Boolean {
        val hu = e.halfWDeg + MARGIN_DEG
        val horizontal = b.uMax > -hu && b.uMin < hu
        val vertical = b.wMax > -e.downDeg - V_MARGIN_DEG && b.wMin < e.upDeg + V_MARGIN_DEG
        return horizontal && vertical
    }

    /** Horizontal gap (deg) between the subject and the nearer side edge of the window; negative = overlapping across. */
    fun sideGapDeg(e: Est, points: List<Vec3>): Float {
        val ahead = points.filter { (it - e.eye).dot(e.fwd) > 1e-3f }
        if (ahead.isEmpty()) return Float.MAX_VALUE
        val b = boxOf(e, ahead) ?: return Float.MAX_VALUE
        return max(b.uMin - e.halfWDeg, -e.halfWDeg - b.uMax)
    }

    /**
     * The smallest yaw offset (deg, Compass: + = to the user's left) for a subject built by [pointsAt] that clears the
     * window: 0 if it already does, else the first of ±1°, ±2°, … (the [preferSign] side first at each step) up to
     * [maxDeg]. Returns [maxDeg] * [preferSign] if nothing clears (cannot happen for a sane subject).
     */
    fun clearOffset(e: Est, preferSign: Float, maxDeg: Float = 100f, pointsAt: (Float) -> List<Vec3>): Float {
        if (!overlaps(e, pointsAt(0f))) return 0f
        val s = if (preferSign < 0f) -1f else 1f
        var a = 1f
        while (a <= maxDeg) {
            if (!overlaps(e, pointsAt(a * s))) return a * s
            if (!overlaps(e, pointsAt(-a * s))) return -a * s
            a += 1f
        }
        return maxDeg * s
    }

    /** Which side the subject moves to: away from the writing hand (where the panel key already sits on the sheet). */
    fun awaySign(hand: Hand): Float = if (hand == Hand.RIGHT) 1f else -1f

    // ------------------------------------------------------------------------------------------- S01 subject

    /** S01 sheet: 20 x 20 cm, 0.6 m out, 20° below the eyes (design `startupScreen`). */
    const val WELCOME_MM = 200f
    const val WELCOME_DIST_M = 0.6f
    const val WELCOME_DOWN_DEG = 20f

    /** The ghost brush (270 mm tip + shaft, BrushGeometry.TOTAL_LEN) writes in the 176 mm S01 cell, inside the 200 mm sheet: the box is the sheet raised 0.28 m. */
    const val BRUSH_UP_M = 0.28f
    const val BRUSH_OUT_M = 0f

    /** The S01 sheet placed from [eye] at Compass yaw [yawDeg] (yaw only, faces the eye). */
    fun welcomeFrame(eye: Vec3, yawDeg: Float): PaperFrame {
        val dir = Compass.dirOfYaw(yawDeg)
        val d = WELCOME_DIST_M
        val down = sin(Math.toRadians(WELCOME_DOWN_DEG.toDouble())).toFloat() * d
        val c = Vec3(eye.x + dir.x * d * 0.94f, eye.y - down, eye.z + dir.z * d * 0.94f)
        return PaperFrame(PaperPose(c, yawOf(P2(dir.x, dir.z))), WELCOME_MM, WELCOME_MM, 0f, virtual = true)
    }

    /** Box corners of a sheet and the brush above it, plus the panel key next to it (both are the S01 subject). */
    fun subjectPoints(f: PaperFrame, hand: Hand, keyWmm: Float, keyHmm: Float): List<Vec3> {
        val hw = f.widthMm / 2 + BRUSH_OUT_M * 1000f
        val hh = f.heightMm / 2 + BRUSH_OUT_M * 1000f
        val out = ArrayList<Vec3>(16)
        for (x in listOf(-hw, hw)) for (y in listOf(-hh, hh)) for (up in listOf(0f, BRUSH_UP_M * 1000f)) out += f.toWorld(Mm(x, y), up)
        out += keyPoints(f, hand, keyWmm, keyHmm)
        return out
    }

    /** The four corners of the panel key plate on [f] (where [PanelToggle.onFrame] puts it). */
    fun keyPoints(f: PaperFrame, hand: Hand, keyWmm: Float, keyHmm: Float): List<Vec3> {
        val (mm, up) = PanelToggle.onFrame(f, hand, keyWmm, keyHmm)
        val tilt = Math.toRadians(PlatePlacement.TILT_DEG.toDouble())
        val dz = keyHmm / 2 * sin(tilt).toFloat()
        val dy = keyHmm / 2 * cos(tilt).toFloat()
        val out = ArrayList<Vec3>(4)
        for (sx in listOf(-1f, 1f)) for (sy in listOf(-1f, 1f)) out += f.toWorld(Mm(mm.x + sx * keyWmm / 2, mm.y + sy * dz), up + sy * dy)
        return out
    }

    /**
     * Where the S01 sheet goes from [eye] / [headYawDeg] with a window opened as [e] (null: no estimate, straight
     * ahead): straight ahead when that is clear, else turned aside by the smallest yaw that clears, away from the writing
     * hand first. Returns the sheet and the yaw offset used.
     */
    fun placeWelcome(e: Est?, eye: Vec3, headYawDeg: Float, hand: Hand, keyWmm: Float, keyHmm: Float): Pair<PaperFrame, Float> {
        if (e == null) return welcomeFrame(eye, headYawDeg) to 0f
        val off = clearOffset(e, awaySign(hand)) { a -> subjectPoints(welcomeFrame(eye, headYawDeg + a), hand, keyWmm, keyHmm) }
        return welcomeFrame(eye, headYawDeg + off) to off
    }

    /** The free-standing key (no sheet yet): 0.55 m out, 0.31 m down, turned aside if the window covers it. */
    const val KEY_AHEAD_M = 0.55f
    const val KEY_DOWN_M = 0.31f

    fun freeKeyAt(eye: Vec3, yawDeg: Float): Vec3 {
        val dir = Compass.dirOfYaw(yawDeg)
        return Vec3(eye.x + dir.x * KEY_AHEAD_M, eye.y - KEY_DOWN_M, eye.z + dir.z * KEY_AHEAD_M)
    }

    /** Corners of a free-standing key plate (upright, facing [eye]) centred at [at]. */
    fun freeKeyPoints(eye: Vec3, at: Vec3, keyWm: Float, keyHm: Float): List<Vec3> {
        val toward = Vec3(eye.x - at.x, 0f, eye.z - at.z).normalized()
        val side = toward.cross(Vec3.UP).normalized()
        val out = ArrayList<Vec3>(4)
        for (sx in listOf(-1f, 1f)) for (sy in listOf(-1f, 1f)) out += at + side * (sx * keyWm / 2) + Vec3.UP * (sy * keyHm / 2)
        return out
    }

    fun placeFreeKey(e: Est?, eye: Vec3, headYawDeg: Float, hand: Hand, keyWm: Float, keyHm: Float): Vec3 {
        if (e == null) return freeKeyAt(eye, headYawDeg)
        val off = clearOffset(e, awaySign(hand)) { a -> freeKeyAt(eye, headYawDeg + a).let { freeKeyPoints(eye, it, keyWm, keyHm) } }
        return freeKeyAt(eye, headYawDeg + off)
    }

    private fun deg(r: Float): Float = Math.toDegrees(r.toDouble()).toFloat()
}
