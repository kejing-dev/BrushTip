package io.embodit.brushtip.domain

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/** Speed steps (design `brushKinematics.speeds` / `pocTiming.note`): tr scales travel, mi the start / end micro-moves. */
enum class Speed(val tr: Double, val mi: Double) { SLOW(2.0, 3.0), NORMAL(1.0, 1.0), FAST(0.625, 0.625) }

/** What the brush is doing (bilingual names live in the string resources: `phase_<name lowercase>`). */
enum class Phase {
    LAND, TUCK, PRESS, QIE, QIE_PRESS, LU, TRAVEL, NEEDLE, LIFT, LU_END, END_STOP, BACK,
    NA_LAND, NA_REV, NA_LAND_LU, NA_TRAVEL, NA_FOOT, NA_OUT, NA_LIFT,
    PIE_LAND, PIE_TRAVEL, PIE_OUT, TI_TRAVEL, DOT_PRESS, TURN, HOOK_STOP, HOOK, MOVE, HOLD, REST,
}

/** One instant of the demonstration, in the demo cell's millimetres. */
data class BrushState(
    val x: Double,
    val z: Double,
    /** Outline width at the tip (mm). */
    val w: Double,
    val tx: Double,
    val tz: Double,
    val s: Double,
    /** Pressure envelope (0 = in the air). */
    val env: Double,
    /** Height of the tip above the paper (mm). */
    val h: Double,
    /** Lean along the travel direction (deg). */
    val lean: Double,
    val wob: Boolean,
    val phase: Phase,
    val stroke: Int,
    val air: Boolean,
) {
    val down: Boolean
        get() = !air && h < 0.3 && env > 0.03
}

/** One part of a stroke's timetable: [f] maps k in 0..1 to (s, env, h, lean, ext, wob). */
class MotionSeg(val phase: Phase, dur: Double, val f: (Double) -> R) {
    val dur: Double = max(0.03, dur)

    data class R(val s: Double, val env: Double, val h: Double, val lean: Double, val ext: Double = 0.0, val wob: Boolean = false)
}

/**
 * The timetable of one stroke (design `brushKinematics.pocTiming` + `schoolVariants`). The approved PoC
 * (design/src/poc1.js `program`) covers 横 / 竖 / 撇 / 捺 exactly; the other kinds and compound strokes follow the
 * design's rules on top of it: the first segment decides the start, the last the end, every corner stops 0.1 s
 * ("折"), a hook stops then flicks out fast ("钩"), 提 starts like 撇 and runs out quickly, 点 presses to its widest
 * and turns back.
 */
object Motion {
    fun ease(k: Double) = k * k * (3 - 2 * k)

    private fun lerp(a: Double, b: Double, k: Double) = a + (b - a) * k

    private fun travelSpeed(k: SegKind): Double =
        when (k) {
            SegKind.H -> 70.0
            SegKind.V -> 65.0
            SegKind.P -> 85.0
            SegKind.N -> 55.0
            SegKind.T -> 95.0
            SegKind.K -> 120.0
            SegKind.D -> 60.0
        }

    fun program(p: StrokePath, sp: Speed, k: SchoolMotion): List<MotionSeg> {
        val ln = p.len
        val segs = ArrayList<MotionSeg>()
        val tr = sp.tr
        val mi = sp.mi
        val hv = k.hoverMm
        fun add(ph: Phase, dur: Double, f: (Double) -> MotionSeg.R) {
            segs += MotionSeg(ph, dur, f)
        }
        fun land(kk: Double) = hv * (1 - ease(min(1.0, kk * 2.2)))
        val kinds = p.kinds.ifEmpty { listOf(SegKind.H) }
        val first = kinds.first()
        val last = kinds.last()
        val single = kinds.size == 1
        // segment boundaries along the path (mm); the last segment ends at len
        val bounds = ArrayList<Double>()
        bounds += 0.0
        p.jointsMm.forEach { bounds += it.coerceIn(bounds.last(), ln) }
        bounds += ln

        // ------------------------------------------------------------------- 点
        if (single && first == SegKind.D) {
            val back = min(1.5, 0.15 * ln)
            add(Phase.LAND, 0.18 * mi) { kk -> MotionSeg.R(0.0, 0.25 * kk, hv * (1 - ease(kk)), 4.0) }
            add(Phase.DOT_PRESS, max(0.12, ln / (60 * k.v)) * tr) { kk -> MotionSeg.R(lerp(0.0, ln, ease(kk)), lerp(0.25, 1.05, kk), 0.0, lerp(4.0, 8.0, kk)) }
            add(Phase.END_STOP, 0.08 * mi * k.dwell) { MotionSeg.R(ln, 1.05, 0.0, 8.0) }
            add(Phase.BACK, 0.12 * mi) { kk -> MotionSeg.R(lerp(ln, ln - back, ease(kk)), lerp(1.05, 0.3, kk), 0.0, 8.0) }
            add(Phase.LIFT, 0.15 * mi) { kk -> MotionSeg.R(ln - back, 0.3 * (1 - kk), hv * ease(kk), 6.0) }
            return segs
        }

        // ------------------------------------------------------------------- start
        var s0: Double
        val pieStart = first == SegKind.P || first == SegKind.T
        if (pieStart) {
            s0 = min(0.3, ln * 0.1)
            add(Phase.PIE_LAND, 0.2 * mi) { kk -> MotionSeg.R(s0, kk, hv * (1 - ease(kk)), 5.0) }
        } else if (first == SegKind.N) {
            if (k.entry == SchoolMotion.Entry.CANG) {
                s0 = 0.0
                val inS = min(2.0, ln * 0.1)
                add(Phase.NA_LAND, 0.2 * mi) { kk -> MotionSeg.R(inS, 0.3 * kk, hv * (1 - ease(kk)), 4.0) }
                add(Phase.NA_REV, 0.15 * mi) { kk -> MotionSeg.R(lerp(inS, 0.0, ease(kk)), lerp(0.3, 0.8, kk), 0.0, 4.0) }
            } else {
                s0 = min(1.5, ln * 0.08)
                val end = s0
                add(Phase.NA_LAND_LU, 0.2 * mi) { kk -> MotionSeg.R(lerp(0.0, end, ease(kk)), lerp(0.1, 0.8, kk), land(kk), 4.0) }
            }
        } else {
            val a = min(3.0, 0.1 * ln)
            when (k.entry) {
                SchoolMotion.Entry.CANG -> {
                    val a1 = a * k.tuck
                    s0 = 0.6 * a1
                    val sEnd = s0
                    add(Phase.LAND, 0.2 * mi) { kk -> MotionSeg.R(a1, 0.15 * kk, hv * (1 - ease(kk)), 3.0) }
                    add(Phase.TUCK, 0.2 * mi) { kk -> MotionSeg.R(lerp(a1, 0.0, ease(kk)), lerp(0.15, 0.5, kk), 0.0, 3.0) }
                    add(Phase.PRESS, 0.15 * mi * k.dwell) { kk -> MotionSeg.R(lerp(0.0, sEnd, ease(kk)), lerp(0.5, 1.0, kk), 0.0, 3.0) }
                }
                SchoolMotion.Entry.QIE -> {
                    s0 = 0.7 * a
                    val sEnd = s0
                    add(Phase.QIE, 0.22 * mi) { kk -> MotionSeg.R(lerp(0.2 * a, 0.5 * a, ease(kk)), lerp(0.1, 0.75, kk), land(kk), 4.0) }
                    add(Phase.QIE_PRESS, 0.1 * mi) { kk -> MotionSeg.R(lerp(0.5 * a, sEnd, ease(kk)), lerp(0.75, 1.0, kk), 0.0, 3.0) }
                }
                SchoolMotion.Entry.LU -> {
                    s0 = a
                    add(Phase.LU, 0.22 * mi) { kk -> MotionSeg.R(lerp(0.0, a, ease(kk)), lerp(0.05, 0.9, kk), land(kk), 5.0) }
                }
            }
        }

        // ------------------------------------------------------------------- middle segments (all but the last)
        var cur = s0
        for (j in 0 until kinds.size - 1) {
            val e = bounds[j + 1].coerceAtLeast(cur)
            val v = travelSpeed(kinds[j]) * k.v
            val from = cur
            val ph = when (kinds[j]) {
                SegKind.P -> Phase.PIE_TRAVEL
                SegKind.T -> Phase.TI_TRAVEL
                SegKind.N -> Phase.NA_TRAVEL
                else -> Phase.TRAVEL
            }
            add(ph, (e - from) / v * tr) { kk -> MotionSeg.R(lerp(from, e, ease(kk) * 0.4 + kk * 0.6), lerp(0.9, 1.0, min(1.0, kk * 4)), 0.0, if (kinds[j] == SegKind.P) lerp(5.0, 12.0, kk) else 3.0, wob = true) }
            val turnPhase = if (j + 1 == kinds.size - 1 && last == SegKind.K) Phase.HOOK_STOP else Phase.TURN
            add(turnPhase, 0.1 * mi * max(0.6, k.dwell)) { MotionSeg.R(e, 1.05, 0.0, 3.0) }
            cur = e
        }

        // ------------------------------------------------------------------- last segment + end
        val lastFrom = cur
        when (last) {
            SegKind.K -> {
                add(Phase.HOOK, max(0.08, (ln - lastFrom) / 120.0) * tr) { kk -> MotionSeg.R(lerp(lastFrom, ln, kk), lerp(1.0, 0.1, kk.pow(0.8)), 0.0, lerp(4.0, 12.0, kk)) }
                add(Phase.LIFT, 0.15 * mi) { kk -> MotionSeg.R(ln, 0.0, hv * ease(kk), 12.0, ext = 4 * kk) }
            }
            SegKind.P, SegKind.T -> {
                val v = if (last == SegKind.P) k.pieV else 95.0 * k.v
                val ph = if (last == SegKind.P) Phase.PIE_TRAVEL else Phase.TI_TRAVEL
                add(ph, (ln - lastFrom) / v * tr) { kk -> MotionSeg.R(lerp(lastFrom, ln, kk.pow(1.5)), 1.0, 0.0, lerp(5.0, 17.0, kk)) }
                add(Phase.PIE_OUT, 0.16 * mi) { kk -> MotionSeg.R(ln, 0.0, hv * ease(kk), 17.0, ext = 10 * kk) }
            }
            SegKind.N -> {
                val sw = p.sWide.coerceIn(lastFrom, ln)
                add(Phase.NA_TRAVEL, (sw - lastFrom) / (55 * k.v) * tr) { kk -> MotionSeg.R(lerp(lastFrom, sw, (kk - 0.275 * kk * kk) / 0.725), lerp(0.8, 1.0, min(1.0, kk * 3)), 0.0, lerp(4.0, 8.0, kk)) }
                add(Phase.NA_FOOT, k.naStop * mi) { MotionSeg.R(sw, 1.0, 0.0, 8.0) }
                add(Phase.NA_OUT, (ln - sw) / k.naOut * tr) { kk -> MotionSeg.R(lerp(sw, ln, kk), 1.0, 0.0, lerp(8.0, 18.0, kk)) }
                add(Phase.NA_LIFT, 0.18 * mi) { kk -> MotionSeg.R(ln, 0.0, hv * ease(kk), 18.0, ext = 8 * kk) }
            }
            else -> {
                // 横 / 竖 / 点-like end: stop + turn back (颜 / 柳 / 欧), or a light stop and lift (赵); 悬针 for 柳 / 欧
                val v = (if (last == SegKind.H) 70.0 else 65.0) * k.v
                val back = min(2.5, 0.08 * ln)
                val b = (ln - min(3.0, 0.1 * ln)).coerceAtLeast(lastFrom)
                if (p.needle) {
                    val bn = max(lastFrom, 0.58 * ln)
                    add(Phase.TRAVEL, (bn - lastFrom) / v * tr) { kk -> MotionSeg.R(lerp(lastFrom, bn, kk * kk * (1.5 - 0.5 * kk)), lerp(0.9, 1.0, min(1.0, kk * 4)), 0.0, 3.0, wob = true) }
                    add(Phase.NEEDLE, (ln - bn) / (v * 1.1) * tr) { kk -> MotionSeg.R(lerp(bn, ln, kk), lerp(1.0, 0.08, kk.pow(0.8)), 0.0, lerp(3.0, 6.0, kk)) }
                    add(Phase.LIFT, 0.15 * mi) { kk -> MotionSeg.R(ln, 0.0, hv * ease(kk), 6.0, ext = 6 * kk) }
                } else {
                    add(Phase.TRAVEL, (b - lastFrom) / v * tr) { kk ->
                        val e = 0.5 * kk + 0.5 * (kk - sin(2 * PI * kk) / (2 * PI))
                        MotionSeg.R(lerp(lastFrom, b, e), lerp(0.9, 1.0, min(1.0, kk * 4)), 0.0, 3.0, wob = true)
                    }
                    if (k.entry == SchoolMotion.Entry.LU) {
                        add(Phase.LU_END, 0.14 * mi) { kk -> MotionSeg.R(lerp(b, ln - 0.3 * back, ease(kk)), lerp(1.0, 0.3, kk * kk), 0.0, 4.0) }
                        add(Phase.LIFT, 0.12 * mi) { kk -> MotionSeg.R(ln - 0.3 * back, 0.3 * (1 - kk), hv * ease(kk), 4.0) }
                    } else {
                        add(Phase.END_STOP, 0.12 * mi * k.dwell) { kk -> MotionSeg.R(b, lerp(1.0, 1.1, kk), 0.0, 3.0) }
                        add(Phase.BACK, 0.15 * mi) { kk ->
                            val s = if (kk < 0.5) lerp(b, ln, ease(kk * 2)) else lerp(ln, ln - back, ease(kk * 2 - 1))
                            MotionSeg.R(s, lerp(1.1, 0.25, kk * kk), 0.0, 3.0)
                        }
                        add(Phase.LIFT, 0.15 * mi) { kk -> MotionSeg.R(ln - back, 0.25 * (1 - kk), hv * ease(kk), 3.0) }
                    }
                }
            }
        }
        return segs
    }

    fun stateOf(p: StrokePath, r: MotionSeg.R, ph: Phase, idx: Int): BrushState {
        val q = p.at(r.s)
        return BrushState(q.x + q.tx * r.ext, q.z + q.tz * r.ext, q.w, q.tx, q.tz, r.s, r.env, r.h, r.lean, r.wob, ph, idx, false)
    }

    /** Total time of a stroke's timetable (s). */
    fun duration(segs: List<MotionSeg>): Double = segs.sumOf { it.dur }
}

/**
 * Ink on the demo cell (design `spatialLayout.inkOnPaper`), per stroke as the widest stamp along its path: each 0.25 mm
 * sample keeps the largest ink width laid there, never wider than the outline (the PoC clips every stamp to the
 * outline). A finished stroke is the whole outline (the PoC fills the outline at the stroke's end).
 */
class InkLayer(val paths: List<StrokePath>) {
    val widths: List<DoubleArray> = paths.map { DoubleArray(it.pts.size) }
    val complete = BooleanArray(paths.size)
    /** Bumped whenever something changed (the scene rebuilds only then). */
    var version = 0
        private set

    fun stamp(st: BrushState) {
        if (!st.down) return
        val p = paths.getOrNull(st.stroke) ?: return
        if (complete[st.stroke]) return
        val rl = (st.w / 2) * min(st.env, 1.1) * 1.15 + 0.25
        val reach = 0.6 * rl
        val arr = widths[st.stroke]
        val i0 = ((st.s - reach) / StrokePath.STEP).toInt().coerceIn(0, arr.size - 1)
        val i1 = ((st.s + reach) / StrokePath.STEP).toInt().coerceIn(0, arr.size - 1)
        var changed = false
        for (i in i0..i1) {
            val d = (i * StrokePath.STEP - st.s) / max(reach, 1e-3)
            val ellipse = 2 * rl * kotlin.math.sqrt(max(0.0, 1 - d * d))
            val wv = min(ellipse, p.w[i])
            if (wv > arr[i] + 0.02) {
                arr[i] = wv
                changed = true
            }
        }
        if (changed) version++
    }

    fun finish(stroke: Int) {
        if (stroke !in paths.indices || complete[stroke]) return
        complete[stroke] = true
        version++
    }

    fun clear(stroke: Int) {
        if (stroke !in paths.indices) return
        widths[stroke].fill(0.0)
        complete[stroke] = false
        version++
    }

    fun clearAll() {
        widths.forEach { it.fill(0.0) }
        complete.fill(false)
        version++
    }

    /** Fill strokes before [index] completely (single-stroke loop: earlier strokes stay written). */
    fun completeBefore(index: Int) {
        for (i in paths.indices) {
            if (i < index) complete[i] = true else {
                complete[i] = false
                widths[i].fill(0.0)
            }
        }
        version++
    }

    fun inked(stroke: Int): Double = widths.getOrNull(stroke)?.count { it > 0 }?.times(StrokePath.STEP) ?: 0.0
}

/**
 * Plays the demonstration (design T5): [loopStroke] >= 0 loops that one stroke (earlier strokes stay written, the
 * stroke's ink is cleared before each replay after a 0.8 s lifted hold); [loopStroke] < 0 writes the whole character
 * and starts over after 1.5 s (自动连播). Advances in 4 ms steps so the ink stamps are dense. Pure: the caller ticks it.
 */
class Player(val paths: List<StrokePath>, val speed: Speed, val k: SchoolMotion, val loopStroke: Int, val ink: InkLayer) {
    private class Item(val phase: Phase, val dur: Double, val stroke: Int, val air: Boolean, val f: (Double) -> BrushState, val onEnter: (() -> Unit)? = null, val onExit: (() -> Unit)? = null)

    private val items = ArrayList<Item>()
    private var idx = 0
    private var t = 0.0
    private var entered = false
    var state: BrushState
        private set
    var loops = 0
        private set
    /** Strokes finished since the last call of [takeFinished] (sound "笃" on the last one). */
    private val finishedQueue = ArrayList<Int>()
    var segmentStartedAt = HashMap<Phase, Int>()
        private set

    init {
        build()
        state = items[0].f(0.0)
    }

    private fun hoverAt(st: BrushState, ph: Phase): BrushState = st.copy(env = 0.0, h = k.hoverMm, phase = ph, air = true)

    private fun build() {
        items.clear()
        if (paths.isEmpty()) {
            val rest = BrushState(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, k.hoverMm, 3.0, false, Phase.REST, 0, true)
            items += Item(Phase.REST, 1.0, 0, true, { rest })
            return
        }
        val strokes = if (loopStroke >= 0) listOf(loopStroke.coerceIn(paths.indices)) else paths.indices.toList()
        var prevEnd: BrushState? = null
        for (i in strokes) {
            val p = paths[i]
            val segs = Motion.program(p, speed, k)
            val first = Motion.stateOf(p, segs[0].f(0.0), segs[0].phase, i)
            val pe = prevEnd
            if (pe != null) {
                val d = hypot(first.x - pe.x, first.z - pe.z)
                items += Item(Phase.MOVE, max(0.25, d / k.airMmS) + 0.3, i, true, { kk ->
                    val m = Motion.ease(min(1.0, kk * 1.25))
                    BrushState(pe.x + (first.x - pe.x) * m, pe.z + (first.z - pe.z) * m, 0.0, first.tx, first.tz, 0.0, 0.0, k.hoverMm, 3.0, false, Phase.MOVE, i, true)
                })
            } else {
                // settle above the start
                items += Item(Phase.REST, 0.3, i, true, { hoverAt(first, Phase.REST) })
            }
            segs.forEachIndexed { j, sg ->
                items += Item(
                    sg.phase, sg.dur, i, false, { kk -> Motion.stateOf(p, sg.f(kk), sg.phase, i) },
                    onExit = if (j == segs.size - 1) ({ ink.finish(i); finishedQueue += i }) else null,
                )
            }
            prevEnd = Motion.stateOf(p, segs.last().f(1.0), segs.last().phase, i)
        }
        val end = hoverAt(prevEnd!!, Phase.HOLD)
        val single = loopStroke >= 0
        val hold = if (single || paths.size == 1) 0.8 else 1.5
        items += Item(Phase.HOLD, hold, strokes.last(), true, { end }, onExit = {
            if (single) ink.clear(strokes.first()) else ink.clearAll()
        })
        if (single) ink.completeBefore(strokes.first()) else ink.clearAll()
    }

    /** Advances by [dt] seconds. */
    fun advance(dt: Double) {
        var left = dt
        while (left > 1e-6) {
            val it = items[idx]
            if (!entered) {
                entered = true
                it.onEnter?.invoke()
            }
            val step = min(min(left, 0.004), it.dur - t)
            t += step
            left -= step
            val st = it.f(min(1.0, t / it.dur))
            state = st
            if (!it.air) ink.stamp(st)
            if (t >= it.dur - 1e-9) {
                it.onExit?.invoke()
                idx++
                t = 0.0
                entered = false
                if (idx >= items.size) {
                    idx = 0
                    loops++
                }
            }
        }
    }

    fun takeFinished(): List<Int> {
        val out = ArrayList(finishedQueue)
        finishedQueue.clear()
        return out
    }

    /** Time spent in each phase over one loop (debug dump / speed tests). */
    fun phaseDurations(): Map<Phase, Double> {
        val m = LinkedHashMap<Phase, Double>()
        for (i in items) m[i.phase] = (m[i.phase] ?: 0.0) + i.dur
        return m
    }

    val loopSeconds: Double
        get() = items.sumOf { it.dur }

    val currentPhaseIndex: Int
        get() = idx
}

/**
 * Brush pose from a [BrushState] (design `spatialLayout.ghostBrush.pose`, the PoC frame loop in design/src/poc3.js):
 * the bristle trail angle follows the travel direction with a short lag, the shaft leans towards the writer and the
 * writing hand by 4 deg plus the stroke's lean along the travel, the press sinks the shaft by 0.55 p x 15 mm.
 */
class BrushDriver(val hand: Hand) {
    var ang = 0.0
        private set
    private var prevX = Double.NaN
    private var prevZ = Double.NaN
    private var clock = 0.0

    data class Pose(val ax: Double, val az: Double, val h: Double, val d: Double, val aD: DoubleArray, val ang: Double, val wC: Double, val p: Double, val tiltDeg: Double)

    fun reset(st: BrushState) {
        ang = atan2(-st.tz, -st.tx)
        prevX = st.x
        prevZ = st.z
    }

    fun step(st: BrushState, dt: Double, wmax: Double, speed: Speed, paused: Boolean): Pose {
        val down = st.h < 0.3
        if (!paused) clock += dt
        if (!prevX.isNaN() && down && !paused) {
            val dx = st.x - prevX
            val dz = st.z - prevZ
            if (hypot(dx, dz) > 0.02) {
                val target = atan2(-dz, -dx)
                var df = target - ang
                while (df > PI) df -= 2 * PI
                while (df < -PI) df += 2 * PI
                ang += df * (1 - exp(-dt / (0.07 * speed.mi)))
            }
        }
        if (prevX.isNaN()) reset(st)
        prevX = st.x
        prevZ = st.z
        var p = if (down) (st.w / max(wmax, 1e-3) * st.env).coerceIn(0.0, 1.15) else 0.0
        if (st.wob) p *= 1 + 0.03 * sin(clock * 2 * PI)
        val ln = tan(Math.toRadians(st.lean))
        val t4 = tan(Math.toRadians(4.0))
        val m0x = if (hand == Hand.RIGHT) 0.4472 else -0.4472
        val m0z = 0.8944
        var ax = -m0x * t4 + kotlin.math.cos(ang) * ln
        var ay = -1.0
        var az = -m0z * t4 + sin(ang) * ln
        val l = kotlin.math.sqrt(ax * ax + ay * ay + az * az)
        ax /= l
        ay /= l
        az /= l
        val tilt = Math.toDegrees(kotlin.math.acos((-ay).coerceIn(-1.0, 1.0)))
        return Pose(st.x, st.z, st.h, 0.55 * p * 15, doubleArrayOf(ax, ay, az), ang, max(0.6, st.w * min(st.env, 1.1)), p, tilt)
    }
}
