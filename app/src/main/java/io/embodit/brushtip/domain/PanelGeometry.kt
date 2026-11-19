package io.embodit.brushtip.domain

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A flat panel in the room (the main window, the stroke plate): centre, half sizes and its right / up axes (unit).
 * Used for the design's sight-cone rule (`panelGeometryCheck`): any point of the ghost brush inside the cone from the eye
 * to the panel's four corners, and nearer than the panel, makes the brush drop to 25 %.
 */
data class PanelRect(val center: Vec3, val right: Vec3, val up: Vec3, val halfW: Float, val halfH: Float) {
    val corners: List<Vec3>
        get() = listOf(center - right * halfW - up * halfH, center + right * halfW - up * halfH, center + right * halfW + up * halfH, center - right * halfW + up * halfH)

    /** True when the segment eye -> [p] passes through this panel's rectangle beyond [p] (i.e. [p] hides part of it). */
    fun covers(eye: Vec3, p: Vec3): Boolean {
        val n = right.cross(up)
        val d = p - eye
        val denom = d.dot(n)
        if (abs(denom) < 1e-6f) return false
        val t = (center - eye).dot(n) / denom
        if (t <= 1f) return false // the panel is nearer than the point: the point does not cover it
        val hit = eye + d * t
        val rel = hit - center
        return abs(rel.dot(right)) <= halfW && abs(rel.dot(up)) <= halfH
    }

    /** True when [p] lies on the near side of the panel and inside its sight cone from [eye]. */
    fun anyCovered(eye: Vec3, points: List<Vec3>): Boolean = points.any { covers(eye, it) }

    companion object {
        /** A panel facing the viewer at [yawDeg] (Compass yaw of the direction from the viewer to the panel), leaning back [tiltDeg]. */
        fun facing(center: Vec3, yawDeg: Float, halfW: Float, halfH: Float, tiltDeg: Float = 0f): PanelRect {
            val ahead = Compass.dirOfYaw(yawDeg)
            val right = ahead.cross(Vec3.UP).normalized()
            val t = Math.toRadians(tiltDeg.toDouble()).toFloat()
            val up = (Vec3.UP * cos(t) + ahead * sin(t)).normalized()
            return PanelRect(center, right, up, halfW, halfH)
        }
    }
}

/**
 * Where the stroke plate sits (design `strokePlate.surface` + R3 geometry): beyond the sheet's far edge by 4 cm, at the
 * writing hand's far corner, its lower edge 3 cm above the desk, leaning back 25 deg. Paper mm, plus the height (mm).
 */
object PlatePlacement {
    const val TILT_DEG = 25f
    const val GAP_MM = 40f
    const val LOWER_EDGE_MM = 30f

    fun strokePlate(f: PaperFrame, hand: Hand, plateWmm: Float, plateHmm: Float): Pair<Mm, Float> {
        val sign = if (hand == Hand.RIGHT) 1f else -1f
        val x = sign * (f.widthMm / 2 - plateWmm / 2)
        val depth = plateHmm * sin(Math.toRadians(TILT_DEG.toDouble())).toFloat()
        val y = f.heightMm / 2 + GAP_MM + depth / 2
        val up = LOWER_EDGE_MM + plateHmm / 2 * cos(Math.toRadians(TILT_DEG.toDouble())).toFloat()
        return Mm(x, y) to up
    }

    /**
     * The Watch plate (v0.2, ink-brush design `edgeCard`): beside the 240 mm sheet on the side away from the writing
     * hand, level with the sheet's middle. The inkstone is on the hand's side, the rest along the far edge, the brush
     * over the sheet, and the raised views go to the hand's side: nothing comes between the plate and the eyes, and
     * the plate never covers the sheet, whatever the desk height.
     */
    fun watchPlate(hand: Hand, plateWmm: Float, plateHmm: Float): Pair<Mm, Float> {
        val sign = if (hand == Hand.RIGHT) 1f else -1f
        return Mm(-sign * (WATCH_SHEET_HALF_MM + GAP_MM + plateWmm / 2), WATCH_AWAY_MM) to (LOWER_EDGE_MM + plateHmm / 2 * cos(Math.toRadians(TILT_DEG.toDouble())).toFloat())
    }

    const val WATCH_SHEET_HALF_MM = 120f
    const val WATCH_AWAY_MM = 20f

    /** The hint plate during the alignment: the middle of the far edge, same height and tilt. */
    fun hintPlate(f: PaperFrame, plateHmm: Float): Pair<Mm, Float> {
        val depth = plateHmm * sin(Math.toRadians(TILT_DEG.toDouble())).toFloat()
        return Mm(0f, f.heightMm / 2 + GAP_MM + depth / 2) to (LOWER_EDGE_MM + plateHmm / 2 * cos(Math.toRadians(TILT_DEG.toDouble())).toFloat())
    }
}
