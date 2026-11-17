package io.embodit.brushtip.domain

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** A world anchor's pose when the paper frame was saved (design `dataModel.frame`: one anchor at the paper centre). */
data class AnchorPose(val position: Vec3, val rotation: Quat4) {
    fun toLocal(world: Vec3): Vec3 = rotation.conjugate().rotate(world - position)

    fun toWorld(local: Vec3): Vec3 = rotation.rotate(local) + position
}

/** Yaw convention for head / window placement: yaw y is the horizontal direction (-sin y, 0, -cos y); yaw 0 = -Z. */
object Compass {
    fun dirOfYaw(yawDeg: Float): Vec3 {
        val r = Math.toRadians(yawDeg.toDouble())
        return Vec3(-sin(r).toFloat(), 0f, -cos(r).toFloat())
    }

    fun yawOf(d: Vec3): Float = Math.toDegrees(atan2(-d.x.toDouble(), -d.z.toDouble())).toFloat()
}

/**
 * "Move in front of me" sampling (design `spatialLayout.virtualDesk.adjust`, D29): wait until |pitch| <= 10 deg and the
 * yaw rate < 5 deg/s for 300 ms, then take position + yaw of that frame; after 5 s take the last frame anyway.
 */
class HeadSampler(
    val maxPitchDeg: Float = 10f,
    val maxYawRate: Float = 5f,
    val dwellMs: Long = 300L,
    val timeoutMs: Long = 5000L,
    /** The user is still looking at the panel when pressing; give them time to read the hint and turn. */
    val minDelayMs: Long = 800L,
) {
    data class Sample(val position: Vec3, val yawDeg: Float, val timedOut: Boolean)

    private var startMs = -1L
    private var stableSince = -1L
    private var lastYaw = Float.NaN
    private var lastMs = -1L
    var active = false
        private set

    fun start(now: Long) {
        active = true
        startMs = now
        stableSince = -1L
        lastYaw = Float.NaN
        lastMs = -1L
    }

    fun cancel() {
        active = false
    }

    fun step(now: Long, position: Vec3?, yawDeg: Float?, pitchDeg: Float?, yawRateOverride: Float? = null): Sample? {
        if (!active) return null
        if (position == null || yawDeg == null || pitchDeg == null) {
            if (now - startMs >= timeoutMs) active = false
            return null
        }
        val rate = yawRateOverride ?: if (lastMs < 0 || lastYaw.isNaN() || now <= lastMs) 0f else abs(wrapDeg(yawDeg - lastYaw)) * 1000f / (now - lastMs)
        lastYaw = yawDeg
        lastMs = now
        val stable = abs(pitchDeg) <= maxPitchDeg && rate < maxYawRate
        if (!stable) stableSince = -1L else if (stableSince < 0) stableSince = now
        if (stable && now - startMs < minDelayMs) stableSince = now
        if (stable && now - stableSince >= dwellMs) {
            active = false
            return Sample(position, yawDeg, false)
        }
        if (now - startMs >= timeoutMs) {
            active = false
            return Sample(position, yawDeg, true)
        }
        return null
    }
}

/** Yaw-only placement (D9): a point [distance] ahead along [yawDeg] at [dy] from the head height. */
object Upright {
    fun ahead(head: Vec3, yawDeg: Float, distance: Float, dy: Float = 0f): Vec3 {
        val d = Compass.dirOfYaw(yawDeg)
        return Vec3(head.x + d.x * distance, head.y + dy, head.z + d.z * distance)
    }
}
