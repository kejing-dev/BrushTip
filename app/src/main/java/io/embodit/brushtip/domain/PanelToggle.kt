package io.embodit.brushtip.domain

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The panel key (v0.2.1, gate C: "一个按钮打开面板，然后可以拖动这个面板"; profile D10 re-offence). One small plate on the
 * desk that is always there once the head is tracked; it opens and hides the main window. Nothing about the head's
 * pitch, direction or dwell decides whether the window shows.
 *
 * Pure: the window's lifecycle state in, what the key does out; and where the key sits.
 */
object PanelToggle {
    enum class Act { OPEN, HIDE, RESTORE }

    /** The window counts as shown from ON_CREATE until ON_STOP (minimised) / ON_DESTROY (closed with ×). */
    fun isOpen(lifecycle: String): Boolean = lifecycle != "never" && lifecycle != "ON_DESTROY" && lifecycle != "ON_STOP"

    fun actionFor(lifecycle: String): Act = when {
        isOpen(lifecycle) -> Act.HIDE
        lifecycle == "ON_STOP" -> Act.RESTORE
        else -> Act.OPEN
    }

    /** Plate size in dp; at the plates' 0.5 mm / dp that is 100 x 40 mm, one 64 dp key (≥ 3° at 0.6 m). */
    const val KEY_W_DP = 200f
    const val KEY_H_DP = 80f

    /**
     * On the paper / sheet frame: just outside the far corner on the side away from the writing hand. The stroke plate
     * is on the hand's side of the far edge, the Watch plate level with the sheet's middle on the away side, the
     * alignment hint at the middle of the far edge; the writing hand never reaches there. Same lean-back as the plates.
     * In Watch ([near] true) the key moves to the near corner instead: the Watch plate stands level with the sheet's
     * middle on that side and would hide a key behind it, and nobody writes in Watch.
     * Returns the paper-mm centre and the height above the paper.
     */
    fun onFrame(f: PaperFrame, hand: Hand, plateWmm: Float, plateHmm: Float, near: Boolean = false): Pair<Mm, Float> {
        val sign = if (hand == Hand.RIGHT) 1f else -1f
        val tilt = Math.toRadians(PlatePlacement.TILT_DEG.toDouble())
        val depth = plateHmm * sin(tilt).toFloat()
        val x = -sign * (f.widthMm / 2 + PlatePlacement.GAP_MM + plateWmm / 2)
        val y = if (near) -f.heightMm / 2 + depth / 2 else f.heightMm / 2 - depth / 2
        val up = PlatePlacement.LOWER_EDGE_MM + plateHmm / 2 * cos(tilt).toFloat()
        return Mm(x, y) to up
    }

    /** No paper / sheet yet: straight in front of the head, below the hint plate (0.56 m, 0.2 m down). */
    const val AHEAD_M = 0.55f
    const val AHEAD_DOWN_M = 0.31f

    /** Re-place the free-standing key only when it has gone out of view (> 70° off the head's yaw) or > 1.5 m away. */
    fun needsReplace(keyAt: Vec3, head: Vec3, headYawDeg: Float): Boolean {
        val d = Vec3(keyAt.x - head.x, 0f, keyAt.z - head.z)
        if (d.length > 1.5f) return true
        if (d.length < 1e-3f) return true
        val keyYaw = Compass.yawOf(d)
        var diff = keyYaw - headYawDeg
        while (diff > 180f) diff -= 360f
        while (diff < -180f) diff += 360f
        return abs(diff) > 70f
    }
}
