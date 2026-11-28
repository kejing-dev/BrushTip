package io.embodit.brushtip.domain

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/*
 * The brush that writes by itself (v0.2 design `performer`): one timeline per character, a sample every 1/120 s with
 * the tip position on the paper, its height, the pressure, the lean, the tip heading and the name of the move. Ink,
 * brush-head mesh, read-outs and curves all read the same timeline.
 *
 * Ported 1:1 from the approved sample's source (apps/ink-brush/design/performer.js `strokeGeom` + `build`): same
 * constants and the same order of operations, so the frame counts match the golden timeline
 * (design/golden-timeline.json, checked by PerformerGoldenTest).
 *
 * Coordinates: paper millimetres in a 200 mm reference cell, origin at the paper centre, x right, z toward the writer.
 * Glyph units (1024 per em, y up, baseline 900) map through [Performer.g2mm].
 */

/** The moves of the performer (performer.js `SEGNAME`); [id] is the JS / golden name. */
enum class PerfSeg(val id: String, val zh: String, val en: String) {
    FROM_REST("fromRest", "从笔架上拿起来", "Off the rest"),
    AIR("air", "提笔，换下一笔", "Lift, next stroke"),
    DIP("dip", "蘸墨", "Dipping ink"),
    CANG("cang", "藏锋：先往回缩一下", "Tuck the tip back first"),
    QIE("qie", "切入：笔尖斜着切进纸", "Cut in at an angle"),
    LU("lu", "露锋：顺势落下", "Touch down on the move"),
    DUN("dun", "顿：压下去", "Press in"),
    XING("xing", "行笔：稳着走，笔尖在中间", "Move steady, tip centered"),
    ZHE("zhe", "转折：提一下，再按下去转", "Lift a hair, press, turn"),
    GOU("gou", "钩：顿住，往上一踢", "Stop, then kick up"),
    HUI("hui", "收笔：顿一下，往回收", "Stop, then tuck back"),
    CHU("chu", "出锋：越走越轻，送出去", "Ease off and flick out"),
    NA("na", "捺脚：压住，停半拍", "Hold the foot a beat"),
    LIFT("lift", "提笔", "Lift"),
    TO_REST("toRest", "放回笔架", "Back on the rest"),
    SEAL("seal", "盖章", "Stamping the seal"),
    DONE("done", "写完了", "Done");

    fun label(zh: Boolean): String = if (zh) this.zh else en

    companion object {
        val ALL: List<PerfSeg> = values().toList()

        fun byId(id: String): PerfSeg? = ALL.firstOrNull { it.id == id }
    }
}

/** How a stroke starts: 藏锋 tuck, 切入 cut, 露锋 touch down on the move, 顿 press in place. */
enum class PerfStart(val id: String, val seg: PerfSeg) { CANG("cang", PerfSeg.CANG), QIE("qie", PerfSeg.QIE), LU("lu", PerfSeg.LU), DUN("dun", PerfSeg.DUN) }

/** How a stroke ends: 回锋 stop and tuck back, 出锋 flick out, 捺脚 hold the foot then push out. */
enum class PerfEnd(val id: String) { HUI("hui"), CHU("chu"), NA("na") }

/**
 * One row of the stroke table: bilingual name and the start / end move. [dot] lengthens the end stop so the dot
 * bleeds a little (the JS checks `name === '点'`).
 */
data class StrokeSpec(val zh: String, val en: String, val start: PerfStart, val end: PerfEnd, val dot: Boolean = zh == "点")

/** One stroke fed to the performer: its own outline polygons and its median, both in paper millimetres. */
class PerfStrokeInput(val polys: List<List<DoubleArray>>, val median: List<DoubleArray>, val spec: StrokeSpec)

/** Motion parameters per school (performer.js `SCHOOL`; speeds are for the 200 mm cell). */
data class PerfSchool(
    val id: String,
    val entry: PerfStart,
    val tuck: Double,
    val v: Double,
    val dwell: Double,
    val naStop: Double,
    val hover: Double,
    val air: Double,
    val endBack: Boolean,
)

/** A fixed place on the desk in paper coordinates: [y] is the height of the tip there (mm above the paper). */
data class PerfAnchor(val x: Double, val z: Double, val y: Double)

/** A run of consecutive frames with the same move inside one stroke (the golden's `segments`), frames inclusive. */
data class SegRun(val seg: PerfSeg, val from: Int, val to: Int, val t0: Double, val t1: Double)

/** What the timeline knows about one stroke. Frame indices are inclusive. */
data class PerfStroke(
    val index: Int,
    val zh: String,
    val en: String,
    /** The start actually used (a 藏锋 start becomes the school's entry for 欧 / 赵). */
    val start: PerfStart,
    val end: PerfEnd,
    /** First frame of the stroke: the flight to its start (a dip before it is not included). */
    val from: Int,
    /** Last frame of the stroke: the end of its lift. */
    val to: Int,
    val lengthMm: Double,
    val corners: Int,
    val hook: Boolean,
    val segments: List<SegRun>,
    /** First / last frame with the tip on the paper (h <= 0.3 mm, not in the air). */
    val contactFrom: Int,
    val contactTo: Int,
    /** Pressure range and top speed (mm/s) over the frames with the tip on the paper. */
    val pMin: Double,
    val pMax: Double,
    val vMax: Double,
)

/** One frame read out of a [Timeline] (reusable, see [Timeline.read]). */
class PerfFrame {
    var index = 0
    var t = 0f
    /** Tip position on the paper (mm). */
    var x = 0f
    var z = 0f
    /** Height of the tip above the paper (mm); <= 0.3 means on the paper. */
    var h = 0f
    /** Pressure, 0..1 (the press after a tuck may reach 1.1). */
    var p = 0f
    /** Lean of the shaft toward the travel direction (deg); 90 = lying on the rest. */
    var lean = 0f
    /** Heading of the tip hairs (rad, atan2(z, x)): they trail behind the travel direction. */
    var ang = 0f
    /** Side-tip amount; > 0.35 reads as 侧锋, else 中锋. */
    var side = 0f
    /** Speed along the paper (mm/s). */
    var v = 0f
    var seg = PerfSeg.FROM_REST
    /** Stroke index; -1 on the rest and while the seal stamps. */
    var stroke = -1
    /** The tip is inside the ink pool. */
    var dip = false
    /** The frame where the brush is full again (ink load = 1). */
    var refill = false
    /** Progress 0..1 of fromRest / toRest / seal; NaN elsewhere. */
    var k = Float.NaN
    /** The tip deposits ink on this frame. */
    var contact = false
}

/**
 * A finished timeline. Frames are parallel arrays indexed 0 until [size]; frame i is at time `t[i]` (= i x [dt]).
 */
class Timeline(
    val ch: String,
    val schoolId: String,
    val dt: Double,
    val size: Int,
    val t: FloatArray,
    val x: FloatArray,
    val z: FloatArray,
    val h: FloatArray,
    val p: FloatArray,
    val lean: FloatArray,
    val ang: FloatArray,
    val side: FloatArray,
    val v: FloatArray,
    /** [PerfSeg] ordinal per frame. */
    val seg: IntArray,
    /** Stroke index per frame, -1 outside the strokes. */
    val stroke: IntArray,
    /** Bit 0 = dip, bit 1 = refill. */
    val flags: ByteArray,
    /** Progress of fromRest / toRest / seal, NaN elsewhere. */
    val k: FloatArray,
    val strokes: List<PerfStroke>,
    /** First frame of the seal part. */
    val sealFrom: Int,
    /** Seconds, = [size] x [dt]. */
    val duration: Double,
    /** Where the tip is along its stroke's centre line ([StrokeGeom.pts], mm from its start); NaN off the line. */
    val arc: FloatArray = FloatArray(size) { Float.NaN },
) {
    fun segAt(i: Int): PerfSeg = PerfSeg.ALL[seg[i]]

    fun isDip(i: Int): Boolean = flags[i].toInt() and 1 != 0

    fun isRefill(i: Int): Boolean = flags[i].toInt() and 2 != 0

    /** The tip deposits ink on frame [i] (the sample's `deposit` rule). */
    fun isContact(i: Int): Boolean = stroke[i] >= 0 && !isDip(i) && h[i] <= 0.3f && p[i] > 0.02f && seg[i] != PerfSeg.AIR.ordinal

    /** Copies frame [i] (clamped) into [out]. */
    fun read(i: Int, out: PerfFrame = PerfFrame()): PerfFrame {
        val j = i.coerceIn(0, size - 1)
        out.index = j
        out.t = t[j]
        out.x = x[j]
        out.z = z[j]
        out.h = h[j]
        out.p = p[j]
        out.lean = lean[j]
        out.ang = ang[j]
        out.side = side[j]
        out.v = v[j]
        out.seg = segAt(j)
        out.stroke = stroke[j]
        out.dip = isDip(j)
        out.refill = isRefill(j)
        out.k = k[j]
        out.contact = isContact(j)
        return out
    }
}

/** One stroke's geometry (performer.js `strokeGeom`): centre line every 0.5 mm, width, pressure and corners. */
class StrokeGeom(
    val polys: List<List<DoubleArray>>,
    val pts: List<DoubleArray>,
    /** Outline width across the centre line at each point (mm, 1..18, smoothed). */
    val w: DoubleArray,
    /** Pressure at each point, from the width: ((w - 1) / 17)^(1 / 1.3), 0.06..1. */
    val p: DoubleArray,
    val length: Double,
    /** Arc positions (mm) of the corners. */
    val corners: List<Double>,
    /** Arc position of the widest place in the last 45 % (the 捺 foot). */
    val sWide: Double,
) {
    class At(val x: Double, val z: Double, val w: Double, val p: Double, val tx: Double, val tz: Double)

    fun at(s: Double): At {
        val f = Performer.clamp(s / Performer.STEP, 0.0, (pts.size - 1).toDouble())
        val i0 = floor(f).toInt()
        val i1 = min(pts.size - 1, i0 + 1)
        val k = f - i0
        val t = Performer.tanAt(pts, i0, 2)
        return At(
            Performer.lerp(pts[i0][0], pts[i1][0], k), Performer.lerp(pts[i0][1], pts[i1][1], k),
            Performer.lerp(w[i0], w[i1], k), Performer.lerp(p[i0], p[i1], k), t[0], t[1],
        )
    }
}

object Performer {
    const val DT = 1.0 / 120
    const val CELL = 200.0
    const val STEP = 0.5

    /** The ink pool and the brush rest in paper coordinates (the sample's desk; the app passes its own). */
    val POOL = PerfAnchor(215.0, -126.0, 24.75)
    val REST = PerfAnchor(20.0, -162.0, 50.0)

    val SCHOOLS: Map<String, PerfSchool> = listOf(
        PerfSchool("yan", PerfStart.CANG, 1.15, 0.82, 1.5, 0.16, 25.0, 150.0, true),
        PerfSchool("liu", PerfStart.CANG, 0.85, 1.05, 0.9, 0.08, 25.0, 150.0, true),
        PerfSchool("ou", PerfStart.QIE, 0.0, 0.95, 0.85, 0.10, 25.0, 150.0, true),
        PerfSchool("zhao", PerfStart.LU, 0.0, 1.25, 1.15, 0.12, 16.0, 190.0, false),
    ).associateBy { it.id }

    fun school(id: String?): PerfSchool = SCHOOLS[id] ?: SCHOOLS.getValue("yan")

    private fun spec(zh: String, en: String, start: PerfStart, end: PerfEnd) = StrokeSpec(zh, en, start, end)

    /** The hand-made stroke table of the five sample characters (performer.js `TABLE`); it overrides [specFor]. */
    val TABLE: Map<String, List<StrokeSpec>> = mapOf(
        "一" to listOf(spec("横", "bar", PerfStart.CANG, PerfEnd.HUI)),
        "永" to listOf(
            spec("点", "dot", PerfStart.LU, PerfEnd.HUI), spec("横折钩", "bar, turn, hook", PerfStart.CANG, PerfEnd.CHU),
            spec("横撇", "bar into sweep", PerfStart.CANG, PerfEnd.CHU), spec("撇", "sweep", PerfStart.DUN, PerfEnd.CHU),
            spec("捺", "flare", PerfStart.LU, PerfEnd.NA),
        ),
        "山" to listOf(
            spec("竖", "drop", PerfStart.CANG, PerfEnd.HUI), spec("竖折", "drop and turn", PerfStart.CANG, PerfEnd.HUI),
            spec("竖", "drop", PerfStart.CANG, PerfEnd.HUI),
        ),
        "水" to listOf(
            spec("竖钩", "drop with hook", PerfStart.CANG, PerfEnd.CHU), spec("横撇", "bar into sweep", PerfStart.CANG, PerfEnd.CHU),
            spec("撇", "sweep", PerfStart.DUN, PerfEnd.CHU), spec("捺", "flare", PerfStart.LU, PerfEnd.NA),
        ),
        "心" to listOf(
            spec("点", "dot", PerfStart.LU, PerfEnd.HUI), spec("卧钩", "lying hook", PerfStart.LU, PerfEnd.CHU),
            spec("点", "dot", PerfStart.LU, PerfEnd.HUI), spec("点", "dot", PerfStart.LU, PerfEnd.HUI),
        ),
    )

    /** The JS fallback row for a stroke the table does not cover. */
    val DEFAULT_SPEC = StrokeSpec("笔", "stroke", PerfStart.CANG, PerfEnd.HUI)

    /** The table rows of [ch] exactly as performer.js picks them: the table's row, else [DEFAULT_SPEC]. */
    fun tableSpecs(ch: String, strokeCount: Int): List<StrokeSpec> {
        val tab = TABLE[ch]
        return List(strokeCount) { tab?.getOrNull(it) ?: DEFAULT_SPEC }
    }

    /**
     * Start / end rule for any stroke, from its segment kinds: the first segment decides the start (横 / 竖 -> 藏锋;
     * 点, 捺 and a lying hook, which starts as 捺 -> 露锋; 撇 / 提 -> 顿), the last one the end (横 / 竖 -> 回锋, a
     * needle 竖 -> 出锋; 点 -> 回锋; 撇 / 钩 / 提 -> 出锋; 捺 -> 捺脚). Names default to [StrokeWords.name].
     */
    fun specFor(kinds: List<SegKind>, needle: Boolean, zh: String? = null, en: String? = null): StrokeSpec {
        val nameZh = zh ?: StrokeWords.name(kinds, true)
        val nameEn = en ?: StrokeWords.name(kinds, false)
        if (kinds.isEmpty()) return StrokeSpec(nameZh, nameEn, PerfStart.CANG, PerfEnd.HUI)
        val start = when (kinds.first()) {
            SegKind.H, SegKind.V -> PerfStart.CANG
            SegKind.D, SegKind.N, SegKind.K -> PerfStart.LU
            SegKind.P, SegKind.T -> PerfStart.DUN
        }
        val end = when (kinds.last()) {
            SegKind.H -> PerfEnd.HUI
            SegKind.V -> if (needle) PerfEnd.CHU else PerfEnd.HUI
            SegKind.D -> PerfEnd.HUI
            SegKind.P, SegKind.K, SegKind.T -> PerfEnd.CHU
            SegKind.N -> PerfEnd.NA
        }
        return StrokeSpec(nameZh, nameEn, start, end, dot = kinds.size == 1 && kinds[0] == SegKind.D)
    }

    /** The specs of a styled glyph: the hand-made [TABLE] when it covers [ch] stroke for stroke, else [specFor]. */
    fun specsFor(ch: String, glyph: StyledGlyph): List<StrokeSpec> {
        val tab = TABLE[ch]
        if (tab != null && tab.size == glyph.strokes.size) return tab
        return glyph.strokes.map { specFor(it.kinds, it.needle) }
    }

    /** Glyph units -> paper mm. */
    fun g2mm(gx: Double, gy: Double): DoubleArray = doubleArrayOf(gx * CELL / 1024 - 100, (900 - gy) * CELL / 1024 - 100)

    /** The app's styled glyph (outline polygons + median in glyph units, y up) as performer input. */
    fun fromStyled(glyph: StyledGlyph, specs: List<StrokeSpec>): List<PerfStrokeInput> =
        glyph.strokes.mapIndexed { i, s ->
            PerfStrokeInput(
                s.polys.filter { it.size > 2 }.map { poly -> poly.map { g2mm(it.x, it.y) } },
                s.median.map { g2mm(it.x, it.y) },
                specs.getOrNull(i) ?: DEFAULT_SPEC,
            )
        }

    /** SVG outline paths + medians in glyph units (the sample's `IB_GLYPHS` entries) as performer input. */
    fun fromSvg(paths: List<String>, medians: List<List<DoubleArray>>, specs: List<StrokeSpec>): List<PerfStrokeInput> =
        paths.mapIndexed { i, d -> PerfStrokeInput(flatten(d), medians[i].map { g2mm(it[0], it[1]) }, specs.getOrNull(i) ?: DEFAULT_SPEC) }

    internal fun clamp(v: Double, a: Double, b: Double) = if (v < a) a else if (v > b) b else v

    internal fun lerp(a: Double, b: Double, k: Double) = a + (b - a) * k

    private fun ease(k0: Double): Double {
        val k = clamp(k0, 0.0, 1.0)
        return k * k * (3 - 2 * k)
    }

    /** JS `Math.round`: halves go up. */
    private fun jsRound(x: Double): Int = floor(x + 0.5).toInt()

    /** An SVG path (M / L / Q / C / Z, absolute, glyph units) as closed polylines in paper mm. */
    fun flatten(d: String): List<List<DoubleArray>> {
        val t = d.trim().split(Regex("[\\s,]+"))
        val polys = ArrayList<List<DoubleArray>>()
        var out = ArrayList<DoubleArray>()
        var i = 0
        var x = 0.0
        var y = 0.0
        while (i < t.size) {
            val c = t[i++]
            when (c) {
                "M" -> {
                    if (out.size > 2) polys += out
                    out = ArrayList()
                    x = t[i].toDouble()
                    y = t[i + 1].toDouble()
                    i += 2
                    out += g2mm(x, y)
                }
                "L" -> {
                    x = t[i].toDouble()
                    y = t[i + 1].toDouble()
                    i += 2
                    out += g2mm(x, y)
                }
                "Q" -> {
                    val a = DoubleArray(4) { t[i + it].toDouble() }
                    i += 4
                    for (k in 1..8) {
                        val s = k / 8.0
                        val u = 1 - s
                        out += g2mm(u * u * x + 2 * u * s * a[0] + s * s * a[2], u * u * y + 2 * u * s * a[1] + s * s * a[3])
                    }
                    x = a[2]
                    y = a[3]
                }
                "C" -> {
                    val b = DoubleArray(6) { t[i + it].toDouble() }
                    i += 6
                    for (k in 1..10) {
                        val s = k / 10.0
                        val u = 1 - s
                        out += g2mm(
                            u * u * u * x + 3 * u * u * s * b[0] + 3 * u * s * s * b[2] + s * s * s * b[4],
                            u * u * u * y + 3 * u * u * s * b[1] + 3 * u * s * s * b[3] + s * s * s * b[5],
                        )
                    }
                    x = b[4]
                    y = b[5]
                }
                "Z", "z" -> {}
                else -> {
                    val n = c.toDoubleOrNull()
                    if (n != null) {
                        x = n
                        y = t[i++].toDouble()
                        out += g2mm(x, y)
                    }
                }
            }
        }
        if (out.size > 2) polys += out
        return polys
    }

    /** The chord of one polygon along the line through (px, pz) with direction (nx, nz): the one holding 0, else the nearest. */
    private fun span1(poly: List<DoubleArray>, px: Double, pz: Double, nx: Double, nz: Double): DoubleArray? {
        val ts = ArrayList<Double>()
        val n = poly.size
        for (i in 0 until n) {
            val a = poly[i]
            val b = poly[(i + 1) % n]
            val ex = b[0] - a[0]
            val ez = b[1] - a[1]
            val ax = a[0] - px
            val az = a[1] - pz
            val den = nx * ez - nz * ex
            if (abs(den) < 1e-9) continue
            val tt = (ax * ez - az * ex) / den
            val uu = (ax * nz - az * nx) / den
            if (uu >= 0 && uu < 1) ts += tt
        }
        ts.sort()
        var best: DoubleArray? = null
        var bd = 1e9
        var i = 0
        while (i + 1 < ts.size) {
            val lo = ts[i]
            val hi = ts[i + 1]
            val d = if (lo <= 0 && hi >= 0) 0.0 else min(abs(lo), abs(hi))
            if (d < bd) {
                bd = d
                best = doubleArrayOf(lo, hi)
            }
            i += 2
        }
        return best
    }

    /**
     * The chord of a stroke's outline: a regular-script stroke is often several swept sub-outlines laid over each
     * other, so every polygon gives its own chord and the ones holding 0 (or within 0.5 mm of it) are merged.
     */
    private fun span(polys: List<List<DoubleArray>>, px: Double, pz: Double, nx: Double, nz: Double): DoubleArray? {
        var has = false
        var lo = 0.0
        var hi = 0.0
        var best: DoubleArray? = null
        var bd = 1e9
        for (poly in polys) {
            val sp = span1(poly, px, pz, nx, nz) ?: continue
            val d = if (sp[0] <= 0 && sp[1] >= 0) 0.0 else min(abs(sp[0]), abs(sp[1]))
            if (d <= 0.5) {
                lo = if (!has) sp[0] else min(lo, sp[0])
                hi = if (!has) sp[1] else max(hi, sp[1])
                has = true
            } else if (d < bd) {
                bd = d
                best = sp
            }
        }
        return if (has) doubleArrayOf(lo, hi) else best
    }

    private fun resample(pts: List<DoubleArray>, step: Double): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        out += pts[0]
        var acc = 0.0
        for (i in 1 until pts.size) {
            val a = pts[i - 1]
            val b = pts[i]
            val d = hypot(b[0] - a[0], b[1] - a[1])
            var pos = 0.0
            if (d < 1e-9) continue
            while (acc + (d - pos) >= step) {
                pos += step - acc
                acc = 0.0
                out += doubleArrayOf(a[0] + (b[0] - a[0]) * pos / d, a[1] + (b[1] - a[1]) * pos / d)
            }
            acc += d - pos
        }
        val last = pts.last()
        val e = out.last()
        if (hypot(last[0] - e[0], last[1] - e[1]) > step * 0.3) out += last
        return out
    }

    /** Catmull-Rom smoothing (a median has only 3..13 points). */
    private fun catmull(p: List<DoubleArray>, seg: Int): List<DoubleArray> {
        if (p.size < 3) return p.toList()
        val o = ArrayList<DoubleArray>()
        for (i in 0 until p.size - 1) {
            val p0 = p[max(0, i - 1)]
            val p1 = p[i]
            val p2 = p[i + 1]
            val p3 = p[min(p.size - 1, i + 2)]
            for (k in 0 until seg) {
                val t = k.toDouble() / seg
                val t2 = t * t
                val t3 = t2 * t
                o += doubleArrayOf(
                    0.5 * ((2 * p1[0]) + (-p0[0] + p2[0]) * t + (2 * p0[0] - 5 * p1[0] + 4 * p2[0] - p3[0]) * t2 + (-p0[0] + 3 * p1[0] - 3 * p2[0] + p3[0]) * t3),
                    0.5 * ((2 * p1[1]) + (-p0[1] + p2[1]) * t + (2 * p0[1] - 5 * p1[1] + 4 * p2[1] - p3[1]) * t2 + (-p0[1] + 3 * p1[1] - 3 * p2[1] + p3[1]) * t3),
                )
            }
        }
        o += p.last()
        return o
    }

    internal fun tanAt(p: List<DoubleArray>, i: Int, w: Int): DoubleArray {
        val a = p[max(0, i - w)]
        val b = p[min(p.size - 1, i + w)]
        val dx = b[0] - a[0]
        val dz = b[1] - a[1]
        var l = hypot(dx, dz)
        if (l == 0.0) l = 1.0
        return doubleArrayOf(dx / l, dz / l)
    }

    /** One stroke's geometry from its outline polygons and median (both paper mm). */
    fun strokeGeom(poly: List<List<DoubleArray>>, med: List<DoubleArray>): StrokeGeom {
        var pts = resample(catmull(resample(med, 2.0), 4), STEP)

        // both ends reach to 0.6 mm inside the outline's end (a median often stops short of it)
        fun ext(p: DoubleArray, q: DoubleArray): DoubleArray? {
            var dx = p[0] - q[0]
            var dz = p[1] - q[1]
            var l = hypot(dx, dz)
            if (l == 0.0) l = 1.0
            dx /= l
            dz /= l
            val sp = span(poly, p[0], p[1], dx, dz) ?: return null
            val e = min(6.0, sp[1] - 0.6)
            return if (e > 0.3) doubleArrayOf(p[0] + dx * e, p[1] + dz * e) else null
        }

        val n = pts.size
        val a = ext(pts[0], pts[min(6, n - 1)])
        val b = ext(pts[n - 1], pts[max(0, n - 7)])
        if (a != null || b != null) {
            val grown = ArrayList<DoubleArray>(n + 2)
            if (a != null) grown += a
            grown.addAll(pts)
            if (b != null) grown += b
            pts = grown
        }
        pts = resample(pts, STEP)
        val m = pts.size
        val w0 = DoubleArray(m) { i ->
            val t = tanAt(pts, i, 3)
            val sp = span(poly, pts[i][0], pts[i][1], -t[1], t[0])
            if (sp != null) clamp(sp[1] - sp[0], 1.0, 18.0) else 2.0
        }
        val w = DoubleArray(m) { i ->
            var x = 0.0
            var c = 0
            for (j in max(0, i - 3)..min(m - 1, i + 3)) {
                x += w0[j]
                c++
            }
            x / c
        }
        val p = DoubleArray(m) { clamp((max(0.0, w[it] - 1) / 17).pow(1 / 1.3), 0.06, 1.0) }
        val len = (m - 1) * STEP
        // corners: direction change > 50 deg over a +-9 mm window, local maxima, away from both ends and each other
        val corners = ArrayList<Double>()
        val win = jsRound(9 / STEP)
        val ang = DoubleArray(m)
        for (i in 0 until m) {
            if (i < win || i > m - 1 - win) continue
            val pa = pts[i - win]
            val pb = pts[i]
            val pc = pts[i + win]
            val d1 = atan2(pb[1] - pa[1], pb[0] - pa[0])
            val d2 = atan2(pc[1] - pb[1], pc[0] - pb[0])
            ang[i] = abs(atan2(sin(d2 - d1), cos(d2 - d1)))
        }
        for (i in 1 until m - 1) {
            val s = i * STEP
            if (ang[i] > 50 * PI / 180 && ang[i] >= ang[i - 1] && ang[i] >= ang[i + 1] && s > 4 && s < len - 2.5) {
                if (corners.isEmpty() || s - corners.last() > 8) corners += s
            }
        }
        // the 捺 foot: the widest place in the last 45 %
        var sWide = len * 0.8
        var wm = 0.0
        for (i in 0 until m) {
            if (i * STEP >= len * 0.55 && w[i] > wm) {
                wm = w[i]
                sWide = i * STEP
            }
        }
        return StrokeGeom(poly, pts, w, p, len, corners, sWide)
    }

    /**
     * Builds the timeline of one character: off the rest, dip, every stroke in order (with a trip back to the pool
     * when the estimated ink would not last the stroke), back on the rest, then 3 s for the seal.
     *
     * [pool] / [rest] are where the ink pool and the brush rest sit in paper coordinates.
     */
    fun build(strokes: List<PerfStrokeInput>, ch: String, schoolId: String, pool: PerfAnchor = POOL, rest: PerfAnchor = REST): Timeline =
        Builder(school(schoolId), pool, rest).run(strokes, ch, schoolId)

    private class F(
        val t: Double, val x: Double, val z: Double, val h: Double, val p: Double, val lean: Double, val ang: Double, val side: Double,
        val seg: PerfSeg, val stroke: Int, val v: Double, val dip: Boolean, val refill: Boolean, val k: Double,
    ) {
        var s = Double.NaN
    }

    private class Builder(val sc: PerfSchool, val pool: PerfAnchor, val rest: PerfAnchor) {
        val frames = ArrayList<F>()
        var t = 0.0
        var curX = rest.x
        var curZ = rest.z
        var curH = rest.y
        var curAng = 0.0

        /** Estimated ink load. */
        var load = 0.0

        fun fr(
            x: Double, z: Double, h: Double, p: Double, lean: Double, ang: Double, side: Double, seg: PerfSeg, si: Int, v: Double,
            dip: Boolean = false, refill: Boolean = false, k: Double = Double.NaN,
        ) {
            frames += F(t, x, z, h, p, lean, ang, side, seg, si, v, dip, refill, k)
            t += DT
            curX = x
            curZ = z
            curH = h
            curAng = ang
        }

        fun nF(d: Double): Int = max(1, jsRound(d / DT))

        /** Flies in an arc to (x, z); [dur] <= 0 means "by distance". */
        fun airTo(x: Double, z: Double, si: Int, dur: Double = 0.0, seg: PerfSeg = PerfSeg.AIR) {
            val ax = curX
            val az = curZ
            val ah = curH
            val aAng = curAng
            val d = hypot(x - ax, z - az)
            val tt = if (dur > 0) dur else max(0.35, d / (if (d > 120) 320.0 else sc.air)) + 0.15
            val n = nF(tt)
            for (i in 1..n) {
                val k = i.toDouble() / n
                val m = ease(min(1.0, k * 1.15))
                val h = lerp(ah, sc.hover, ease(min(1.0, k * 3))) + (if (d > 20) 15 * sin(PI * m) else 0.0)
                fr(lerp(ax, x, m), lerp(az, z, m), h, 0.0, 4.0, aAng, 0.0, seg, si, d / tt)
            }
        }

        fun dip(si: Int) {
            airTo(pool.x, pool.z, si, 0.5, PerfSeg.DIP)
            var n = nF(0.4)
            val h0 = curH
            for (i in 1..n) {
                val k = i.toDouble() / n
                fr(pool.x, pool.z, lerp(h0, pool.y - 14, ease(k)), 0.2 * k, 4.0, curAng, 0.0, PerfSeg.DIP, si, 0.0, dip = true, refill = i == n)
            }
            n = nF(0.25)
            for (i in 1..n) {
                val k2 = i.toDouble() / n
                fr(pool.x - 4 * sin(PI * k2), pool.z + 6 * k2, lerp(pool.y - 14, pool.y + 6, ease(k2)), 0.2 * (1 - k2), 4.0, curAng, 0.0, PerfSeg.DIP, si, 0.0, dip = true)
            }
            load = 1.0
        }

        fun run(inputs: List<PerfStrokeInput>, ch: String, schoolId: String): Timeline {
            val infos = ArrayList<PerfStroke>()
            // the very first frame: lying on the rest (it does not move the "current" state)
            frames += F(0.0, rest.x, rest.z, rest.y, 0.0, 90.0, 0.0, 0.0, PerfSeg.FROM_REST, -1, 0.0, false, false, Double.NaN)
            t += DT
            val n0 = nF(0.5)
            for (i in 1 until n0) {
                val k = i.toDouble() / n0
                fr(rest.x, rest.z, rest.y + 20 * ease(k), 0.0, 90 * (1 - ease(k)), 0.0, 0.0, PerfSeg.FROM_REST, -1, 0.0, k = k)
            }
            dip(0)
            inputs.forEachIndexed { si, input -> infos += stroke(si, input) }
            airTo(rest.x, rest.z, inputs.size - 1, 0.5, PerfSeg.TO_REST)
            var n2 = nF(0.4)
            for (i in 1..n2) {
                val k = i.toDouble() / n2
                fr(rest.x, rest.z, lerp(sc.hover, rest.y, ease(k)), 0.0, 90 * ease(k), 0.0, 0.0, PerfSeg.TO_REST, -1, 0.0, k = k)
            }
            val sealFrom = frames.size
            n2 = nF(3.0)
            for (i in 1..n2) fr(rest.x, rest.z, rest.y, 0.0, 90.0, 0.0, 0.0, PerfSeg.SEAL, -1, 0.0, k = i.toDouble() / n2)
            return pack(ch, schoolId, infos, sealFrom)
        }

        private class Raw(val spec: StrokeSpec, val start: PerfStart, val from: Int, val to: Int, val g: StrokeGeom, val hook: Boolean)

        private val raws = ArrayList<Raw>()

        fun stroke(si: Int, input: PerfStrokeInput): PerfStroke {
            val g = strokeGeom(input.polys, input.median)
            val spec = input.spec
            var start = spec.start
            val end = spec.end
            if (start == PerfStart.CANG && sc.entry != PerfStart.CANG) start = sc.entry // 欧 cuts in, 赵 touches down
            var est = 0.0
            for (q in g.w.indices) est += g.w[q] * STEP / 14000
            if (load - est < 0.12 && si > 0) dip(si) // not enough ink for this stroke: back to the pool first
            val sStart = frames.size
            val a0 = g.at(0.0)
            val dirA = atan2(a0.tz, a0.tx)
            airTo(a0.x, a0.z, si)
            var s: Double
            val h = curH
            var lastAng = dirA + PI

            fun put(sv: Double, pv: Double, hv: Double, leanv: Double, sd: Double, seg: PerfSeg, v: Double) {
                val q = g.at(sv)
                val ang = atan2(-q.tz, -q.tx) + sd * 0.8
                lastAng = ang
                if (hv <= 0.3) load -= q.w * max(0.0, abs(v) * DT) / 14000
                fr(q.x, q.z, hv, pv, leanv, ang, sd, seg, si, v)
                frames.last().s = clamp(sv, 0.0, g.length)
            }

            val a = min(3 * (if (sc.tuck == 0.0) 1.0 else sc.tuck), 0.1 * g.length)
            var n: Int
            when (start) {
                PerfStart.CANG -> {
                    n = nF(0.2)
                    for (i in 1..n) {
                        val k = i.toDouble() / n
                        put(a, 0.15 * k, lerp(h, 0.0, ease(k)), 4.0, 0.7, PerfSeg.CANG, 0.0)
                    }
                    n = nF(0.2)
                    for (i in 1..n) {
                        val k = i.toDouble() / n
                        put(lerp(a, 0.0, ease(k)), lerp(0.15, 0.5, k), 0.0, 4.0, 0.7, PerfSeg.CANG, a / 0.2)
                    }
                    n = nF(0.15 * sc.dwell)
                    for (i in 1..n) {
                        val k = i.toDouble() / n
                        put(lerp(0.0, 0.6 * a, ease(k)), lerp(0.5, g.at(0.6 * a).p * 1.1, k), 0.0, 4.0, lerp(0.7, 0.2, k), PerfSeg.DUN, 0.6 * a / (0.15 * sc.dwell))
                    }
                    s = 0.6 * a
                }
                PerfStart.QIE -> {
                    n = nF(0.22)
                    for (i in 1..n) {
                        val k = i.toDouble() / n
                        put(lerp(0.0, 0.5 * a + 1, ease(k)), lerp(0.1, g.at(2.0).p * 1.05, k), lerp(h, 0.0, ease(min(1.0, k * 1.6))), 5.0, 0.5, PerfSeg.QIE, 10.0)
                    }
                    s = 0.5 * a + 1
                }
                PerfStart.LU -> {
                    val la = min(4.0, 0.12 * g.length)
                    n = nF(0.22)
                    for (i in 1..n) {
                        val k = i.toDouble() / n
                        put(lerp(0.0, la, ease(k)), lerp(0.05, g.at(la).p, k), lerp(h, 0.0, ease(min(1.0, k * 1.5))), 5.0, 0.15, PerfSeg.LU, la / 0.22)
                    }
                    s = la
                }
                PerfStart.DUN -> {
                    n = nF(0.15)
                    for (i in 1..n) {
                        val k = i.toDouble() / n
                        put(0.0, 0.15 * k, lerp(h, 0.0, ease(k)), 5.0, 0.3, PerfSeg.DUN, 0.0)
                    }
                    n = nF(0.2)
                    for (i in 1..n) {
                        val k = i.toDouble() / n
                        put(lerp(0.0, 0.8, k), lerp(0.15, g.at(0.8).p * 1.1, k), 0.0, 5.0, 0.3, PerfSeg.DUN, 4.0)
                    }
                    s = 0.8
                }
            }
            // travel to where the ending starts
            val len = g.length
            val sEnd = when (end) {
                PerfEnd.HUI -> max(s + 1, len - 2)
                PerfEnd.NA -> g.sWide
                PerfEnd.CHU -> len
            }
            val cs = g.corners.filter { it > s + 1 && it < sEnd - 0.5 }
            var ci = 0
            val hookAt = if (end == PerfEnd.CHU && cs.isNotEmpty() && cs.last() > 0.72 * len) cs.last() else -1.0
            var tw = 0.0
            var v = 0.0
            while (s < sEnd - 1e-6) {
                val q = g.at(s)
                var base = 140 * sc.v * (1.15 - 0.5 * q.p)
                val nextC = if (ci < cs.size) cs[ci] else 1e9
                var seg = PerfSeg.XING
                var leanv = lerp(3.0, 6.0, clamp(s / len, 0.0, 1.0))
                if (nextC - s < 4) {
                    base = lerp(25.0, base, (nextC - s) / 4)
                    seg = if (nextC == hookAt) PerfSeg.GOU else PerfSeg.ZHE
                }
                if (end == PerfEnd.CHU && s > 0.7 * len && (hookAt < 0 || s > hookAt)) {
                    base = lerp(base, 260.0, clamp((s - 0.7 * len) / (0.3 * len), 0.0, 1.0))
                    seg = if (hookAt >= 0) PerfSeg.GOU else PerfSeg.CHU
                    leanv = lerp(6.0, 15.0, clamp((s - 0.7 * len) / (0.3 * len), 0.0, 1.0))
                }
                if (end == PerfEnd.NA && s > 0.45 * len) {
                    base *= 0.8
                    leanv = lerp(4.0, 8.0, clamp((s - 0.45 * len) / (0.4 * len), 0.0, 1.0))
                }
                if (s < 6) base *= lerp(0.4, 1.0, s / 6) // ease into the travel
                v += (base - v) * 0.25
                tw += DT
                var pv = q.p * (1 + 0.03 * sin(2 * PI * tw))
                if (nextC - s < 4) pv *= lerp(0.8, 1.0, (nextC - s) / 4)
                put(s, clamp(pv, 0.04, 1.0), 0.0, leanv, 0.0, seg, v)
                s = min(sEnd, s + v * DT)
                if (ci < cs.size && s >= nextC) {
                    val isHook = nextC == hookAt
                    val dw = if (isHook) 0.15 else 0.12
                    val pc = g.at(nextC).p
                    n = nF(dw)
                    for (i in 1..n) {
                        val k = i.toDouble() / n
                        put(nextC, clamp(lerp(pc * 0.8, pc * 1.15, k), 0.05, 1.0), 0.0, 5.0, 0.5 * sin(PI * k), if (isHook) PerfSeg.GOU else PerfSeg.ZHE, 0.0)
                    }
                    ci++
                    v = if (isHook) 200.0 else 40.0
                }
            }
            // the ending
            val ee = g.at(len)
            when (end) {
                PerfEnd.HUI -> {
                    val pe = g.at(sEnd).p
                    val dw2 = (if (spec.dot) 0.45 else 0.15) * sc.dwell
                    n = nF(dw2)
                    for (i in 1..n) {
                        val k = i.toDouble() / n
                        put(sEnd, clamp(lerp(pe, pe * 1.1, k), 0.05, 1.0), 0.0, 4.0, 0.0, PerfSeg.HUI, 0.0)
                    }
                    if (sc.endBack) {
                        n = nF(0.08)
                        for (i in 1..n) {
                            val k = i.toDouble() / n
                            put(lerp(sEnd, len, ease(k)), pe * 1.1, 0.0, 4.0, 0.0, PerfSeg.HUI, 25.0)
                        }
                        n = nF(0.12)
                        for (i in 1..n) {
                            val k = i.toDouble() / n
                            put(lerp(len, len - 2.5, ease(k)), lerp(pe * 1.1, 0.25, k), 0.0, 4.0, 0.0, PerfSeg.HUI, 20.0)
                        }
                    } else {
                        n = nF(0.12)
                        for (i in 1..n) {
                            val k = i.toDouble() / n
                            put(lerp(sEnd, len, ease(k)), lerp(pe, 0.25, k), 0.0, 5.0, 0.0, PerfSeg.HUI, 20.0)
                        }
                    }
                    val lx = curX
                    val lz = curZ
                    n = nF(0.15)
                    for (i in 1..n) {
                        val k = i.toDouble() / n
                        fr(lx, lz, sc.hover * ease(k), 0.25 * (1 - k), 4.0, lastAng, 0.0, PerfSeg.LIFT, si, 0.0)
                    }
                }
                PerfEnd.NA -> {
                    val pw = g.at(sEnd).p
                    n = nF(sc.naStop)
                    for (i in 1..n) put(sEnd, pw, 0.0, 8.0, 0.0, PerfSeg.NA, 0.0)
                    s = sEnd
                    val vv = 60 * sc.v * 2
                    while (s < len) {
                        put(s, g.at(s).p, 0.0, lerp(8.0, 18.0, (s - sEnd) / max(1.0, len - sEnd)), 0.2, PerfSeg.NA, vv)
                        s += vv * DT
                    }
                    n = nF(0.18)
                    for (i in 1..n) {
                        val k = i.toDouble() / n
                        fr(ee.x + ee.tx * 8 * k, ee.z + ee.tz * 8 * k, sc.hover * ease(k), 0.0, 18.0, lastAng, 0.2, PerfSeg.LIFT, si, vv * (1 - k))
                    }
                }
                PerfEnd.CHU -> { // leaves the paper 6 mm past the end
                    val vx = max(v, 200.0)
                    n = nF(6 / vx + 0.12)
                    for (i in 1..n) {
                        val k = i.toDouble() / n
                        fr(
                            ee.x + ee.tx * 6 * k, ee.z + ee.tz * 6 * k, sc.hover * ease(max(0.0, k * 1.4 - 0.15)), lerp(min(0.12, ee.p), 0.0, k), lerp(15.0, 17.0, k),
                            lastAng, 0.2, PerfSeg.LIFT, si, vx * (1 - k),
                        )
                    }
                }
            }
            return info(si, spec, start, sStart, frames.size - 1, g, hookAt >= 0)
        }

        fun info(si: Int, spec: StrokeSpec, start: PerfStart, from: Int, to: Int, g: StrokeGeom, hook: Boolean): PerfStroke {
            val runs = ArrayList<SegRun>()
            var a = from
            for (j in from..to) {
                if (j == to || frames[j + 1].seg != frames[j].seg) {
                    runs += SegRun(frames[j].seg, a, j, frames[a].t, frames[j].t)
                    a = j + 1
                }
            }
            var c0 = from
            var c1 = to
            for (j in from..to) if (frames[j].h <= 0.3 && frames[j].seg != PerfSeg.AIR) { c0 = j; break }
            for (j in to downTo from) if (frames[j].h <= 0.3) { c1 = j; break }
            var pMin = Double.MAX_VALUE
            var pMax = -Double.MAX_VALUE
            var vMax = 0.0
            for (j in from..to) {
                val f = frames[j]
                if (f.h <= 0.3 && f.seg != PerfSeg.AIR) {
                    pMin = min(pMin, f.p)
                    pMax = max(pMax, f.p)
                    vMax = max(vMax, f.v)
                }
            }
            if (pMin > pMax) { pMin = 0.0; pMax = 0.0 }
            return PerfStroke(si, spec.zh, spec.en, start, spec.end, from, to, g.length, g.corners.size, hook, runs, c0, c1, pMin, pMax, vMax)
        }

        fun pack(ch: String, schoolId: String, infos: List<PerfStroke>, sealFrom: Int): Timeline {
            val n = frames.size
            val flags = ByteArray(n) { ((if (frames[it].dip) 1 else 0) or (if (frames[it].refill) 2 else 0)).toByte() }
            return Timeline(
                ch, schoolId, DT, n,
                FloatArray(n) { frames[it].t.toFloat() }, FloatArray(n) { frames[it].x.toFloat() }, FloatArray(n) { frames[it].z.toFloat() },
                FloatArray(n) { frames[it].h.toFloat() }, FloatArray(n) { frames[it].p.toFloat() }, FloatArray(n) { frames[it].lean.toFloat() },
                FloatArray(n) { frames[it].ang.toFloat() }, FloatArray(n) { frames[it].side.toFloat() }, FloatArray(n) { frames[it].v.toFloat() },
                IntArray(n) { frames[it].seg.ordinal }, IntArray(n) { frames[it].stroke }, flags, FloatArray(n) { frames[it].k.toFloat() },
                infos, sealFrom, t, FloatArray(n) { frames[it].s.toFloat() },
            )
        }
    }
}
