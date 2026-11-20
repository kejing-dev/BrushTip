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
 * sheet with its ghost brush tip, and the panel key, are placed clear of the window's estimated footprint, at least
 * [MARGIN_DEG] off its side edges or [V_MARGIN_DEG] clear of its top / bottom (system controls under it included).
 * Profile D9 再补: never thrown to the side — straight ahead for opens from level to 15° down (default spot low and
 * near), lower / nearer first below that, a turn of at most 30° only as a last resort.
 *
 * Pure: an estimate from the head pose at the open, angular overlap tests, and the spot search.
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

    // ------------------------------------------------------------------------------------------- S01 subject

    /**
     * Placement around the head (profile D9 再补, 2026-11-19 总控): opened anywhere from looking up to [STAY_PITCH_DEG]
     * down, the subject stays straight ahead at its default spot, which is low and near enough to leave the window's
     * lower edge (controls included) clear at that pitch. Opened lower than that, it moves down / nearer first and turns
     * aside only as a last resort, never more than [MAX_TURN_DEG].
     */
    data class Spot(val distM: Float, val downDeg: Float, val turnDeg: Float) {
        /** Metres below the eyes. */
        val dropM: Float
            get() = distM * kotlin.math.tan(Math.toRadians(downDeg.toDouble())).toFloat()
    }

    const val STAY_PITCH_DEG = -15f
    const val MAX_TURN_DEG = 30f

    /** Default S01 sheet (centre): 0.45 m out, 45° below the eyes — a desk in front of a seated writer (design `startupScreen` was 0.6 m / 20°, which a level window's lower edge covers). */
    val DEFAULT_SPOT = Spot(0.45f, 45f, 0f)

    /** What the lower / nearer search may use, nearest last; how far down it may go. */
    private val DISTS = floatArrayOf(0.45f, 0.40f, 0.35f)
    const val MAX_DOWN_DEG = 62f

    const val WELCOME_MM = 200f

    /** The ghost brush's tip (45 mm) plus hover and the lower shaft: the part that must never be under the window. */
    const val BRUSH_UP_M = 0.08f

    /** The S01 sheet placed from [eye] at Compass yaw [yawDeg] + spot (yaw only, faces the eye). */
    fun welcomeFrame(eye: Vec3, yawDeg: Float, spot: Spot = DEFAULT_SPOT): PaperFrame {
        val dir = Compass.dirOfYaw(yawDeg + spot.turnDeg)
        val c = Vec3(eye.x + dir.x * spot.distM, eye.y - spot.dropM, eye.z + dir.z * spot.distM)
        return PaperFrame(PaperPose(c, yawOf(P2(dir.x, dir.z))), WELCOME_MM, WELCOME_MM, 0f, virtual = true)
    }

    /** Box corners of a sheet and the brush tip above it, plus the panel key next to it (both are the S01 subject). */
    fun subjectPoints(f: PaperFrame, hand: Hand, keyWmm: Float, keyHmm: Float): List<Vec3> {
        val hw = f.widthMm / 2
        val hh = f.heightMm / 2
        val out = ArrayList<Vec3>(12)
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
     * Where a subject goes for a window opened as [e] (null: no estimate yet → the default spot). The default when it is
     * clear (always so for opens from [STAY_PITCH_DEG] up); else the least-lowered spot that clears (nearest first among
     * equals); else the same with a turn of up to [MAX_TURN_DEG], away from the writing hand first; else the last tried
     * (lowest, nearest, turned furthest) as the best effort.
     */
    fun chooseSpot(e: Est?, preferSign: Float, pointsAt: (Spot) -> List<Vec3>): Spot {
        if (e == null || !overlaps(e, pointsAt(DEFAULT_SPOT))) return DEFAULT_SPOT
        val s = if (preferSign < 0f) -1f else 1f
        val turns = ArrayList<Float>().apply { add(0f); var t = 5f; while (t <= MAX_TURN_DEG) { add(t * s); add(-t * s); t += 5f } }
        for (turn in turns) {
            var down = DEFAULT_SPOT.downDeg
            while (down <= MAX_DOWN_DEG) {
                for (d in DISTS) {
                    val spot = Spot(d, down, turn)
                    if (!overlaps(e, pointsAt(spot))) return spot
                }
                down += 1f
            }
        }
        return Spot(DISTS.last(), MAX_DOWN_DEG, MAX_TURN_DEG * s)
    }

    /** Which side a turn goes to: away from the writing hand (where the panel key already sits on the sheet). */
    fun awaySign(hand: Hand): Float = if (hand == Hand.RIGHT) 1f else -1f

    fun placeWelcome(e: Est?, eye: Vec3, headYawDeg: Float, hand: Hand, keyWmm: Float, keyHmm: Float): Pair<PaperFrame, Spot> {
        val spot = chooseSpot(e, awaySign(hand)) { sp -> subjectPoints(welcomeFrame(eye, headYawDeg, sp), hand, keyWmm, keyHmm) }
        return welcomeFrame(eye, headYawDeg, spot) to spot
    }

    /** The free-standing key (no sheet yet) at a spot (its centre). */
    fun freeKeyAt(eye: Vec3, yawDeg: Float, spot: Spot = DEFAULT_SPOT): Vec3 {
        val dir = Compass.dirOfYaw(yawDeg + spot.turnDeg)
        return Vec3(eye.x + dir.x * spot.distM, eye.y - spot.dropM, eye.z + dir.z * spot.distM)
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
        val spot = chooseSpot(e, awaySign(hand)) { sp -> freeKeyPoints(eye, freeKeyAt(eye, headYawDeg, sp), keyWm, keyHm) }
        return freeKeyAt(eye, headYawDeg, spot)
    }

    private fun deg(r: Float): Float = Math.toDegrees(r.toDouble()).toFloat()
}
