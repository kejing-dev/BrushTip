package io.embodit.brushtip.domain

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The four regular-script schools (design `schools`, gate B user request 2026-11-12 / 11-14). The skeleton (each
 * stroke's median and the stroke order) comes from Make Me a Hanzi; every outline is regenerated from that median with
 * the school's stroke-shape rules. No font outline of any kind is used. Ported 1:1 from the approved sample's source
 * (apps/brush-tip/design/src/school1.js, school2.js): same parameters, same algorithm, glyph units (1024 per em).
 *
 * Coordinates: the glyph file's y points up (origin 900 below the top); internally y points down like the sample
 * (`yd = 900 - y`) and outlines come back with y up again.
 */

/** A 2D point in glyph units. */
data class Pt(val x: Double, val y: Double)

/** Motion parameters per school (design `brushKinematics.schoolVariants`). */
data class SchoolMotion(
    val entry: Entry,
    val tuck: Double,
    val v: Double,
    val dwell: Double,
    val hoverMm: Double,
    val airMmS: Double,
    val naStop: Double,
    val naOut: Double,
    val pieV: Double,
) {
    enum class Entry { CANG, QIE, LU }
}

enum class Cap { ROUND, SQUARE, POINT }

/**
 * A school's own structure (结体), v0.2 (q3-4: with one shared skeleton Liu / Ou / Zhao could not be told apart). Applied
 * to every segment after the stroke has been cut and classified, so the stroke kinds stay what they were:
 * [sx] / [sy] overall width / height, [gam] centre tightness (> 1 pulls the middle in and lets long strokes reach out),
 * [slant] extra rise of horizontals toward the right, [bow] verticals bulging out (+) or drawn in (-), [low] stretch of
 * the lower half (long legs), [lift] the whole character's centre of gravity moved up (glyph units).
 */
data class Structure(val sx: Double, val sy: Double, val gam: Double, val slant: Double, val bow: Double, val low: Double, val lift: Double) {
    fun apply(p: Pt): Pt {
        var dx = p.x - 512
        var dy = p.y - 512
        val r = max(0.05, hypot(dx, dy) / 400)
        val g = r.pow(gam - 1)
        dx *= g * sx
        dy *= g * sy
        if (dy > 0) dy *= low
        val x = 512 + dx + bow * (dx / 380) * max(0.0, 1 - (dy / 400) * (dy / 400))
        return Pt(x, 512 + dy - slant * dx - lift)
    }

    companion object {
        val NONE = Structure(1.0, 1.0, 1.0, 0.0, 0.0, 1.0, 0.0)
    }
}

/** One school's stroke-shape parameters (school1.js `window.SCHOOLS`). */
data class School(
    val id: String,
    val wH: Double, val wV: Double, val wP: Double, val wN: Double, val wD: Double, val wT: Double,
    val sx: Double, val sy: Double, val gam: Double, val slant: Double, val bow: Double,
    val cap: Cap, val cs: Double, val waist: Double, val vwaist: Double,
    val hs: DoubleArray, val he: DoubleArray, val heW: DoubleArray, val vs: Double, val tq: Double,
    val footU: Double, val footA: Double, val footB: Double, val smooth: Int, val joint: Double, val needle: Boolean,
    val k: SchoolMotion,
    /** The school's own structure on top of the classification transform (v0.2). */
    val st: Structure = Structure.NONE,
    /** Hook length factor and the dot's width factor (v0.2 stroke-shape accents). */
    val hookLen: Double = 1.0,
) {
    companion object {
        // v0.2.3 (user 2026-11-19 "字有点扁，不正宗"): Yan no longer widened (the Yan Qinli rubbing is upright, not broad) and
        // Zhao only slightly flatter (x1.04 / x0.96, was x1.14 / x0.82 after both transforms).
        val YAN = School("yan", 54.0, 118.0, 88.0, 132.0, 116.0, 86.0, 1.0, 1.0, 0.94, -0.03, 16.0, Cap.ROUND, 1.12, 0.84, 1.0,
            doubleArrayOf(0.1, 0.2), doubleArrayOf(0.14, 0.46), doubleArrayOf(0.55, 0.85), 0.14, 0.9, 0.82, 0.75, 1.6, 3, 1.14, false,
            SchoolMotion(SchoolMotion.Entry.CANG, 1.15, 0.82, 1.5, 25.0, 120.0, 0.16, 55.0, 75.0),
            Structure(1.0, 1.0, 0.9, -0.01, 14.0, 1.0, -8.0), 0.9)
        val LIU = School("liu", 42.0, 86.0, 78.0, 104.0, 88.0, 70.0, 0.96, 1.03, 1.1, 0.02, -3.0, Cap.SQUARE, 1.3, 0.82, 0.9,
            doubleArrayOf(0.12, 0.26), doubleArrayOf(0.3, 0.3), doubleArrayOf(0.32, 0.6), 0.24, 2.2, 0.8, 1.0, 1.0, 0, 0.98, true,
            SchoolMotion(SchoolMotion.Entry.CANG, 0.85, 1.05, 0.9, 25.0, 120.0, 0.08, 80.0, 95.0),
            Structure(1.0, 1.0, 1.22, 0.05, 0.0, 1.04, 6.0), 1.25)
        val OU = School("ou", 40.0, 54.0, 54.0, 76.0, 62.0, 52.0, 0.9, 1.05, 1.07, 0.05, -12.0, Cap.SQUARE, 0.7, 0.97, 0.98,
            doubleArrayOf(0.03, 0.08), doubleArrayOf(0.08, 0.12), doubleArrayOf(0.3, 0.55), 0.08, 1.5, 0.7, 1.3, 1.1, 1, 0.92, true,
            SchoolMotion(SchoolMotion.Entry.QIE, 0.3, 0.95, 0.8, 25.0, 120.0, 0.08, 65.0, 85.0),
            Structure(0.86, 1.04, 1.03, 0.08, -14.0, 1.1, 22.0), 0.8)
        val ZHAO = School("zhao", 58.0, 70.0, 70.0, 96.0, 84.0, 66.0, 1.0, 1.0, 1.0, 0.01, 4.0, Cap.POINT, 1.0, 0.8, 0.9,
            doubleArrayOf(0.0, 0.04), doubleArrayOf(0.02, 0.1), doubleArrayOf(0.5, 0.7), 0.06, 1.1, 0.7, 1.5, 1.25, 6, 1.1, false,
            SchoolMotion(SchoolMotion.Entry.LU, 0.0, 1.25, 0.5, 14.0, 170.0, 0.03, 75.0, 100.0),
            Structure(1.04, 0.96, 0.97, 0.06, 5.0, 0.96, -14.0), 1.1)

        val ALL = listOf(YAN, LIU, OU, ZHAO)

        fun byId(id: String?): School = ALL.firstOrNull { it.id == id } ?: YAN
    }
}

/** Segment kinds (school1.js `classify`): H 横, V 竖, P 撇, N 捺, T 提, D 点, K 钩. */
enum class SegKind { H, V, P, N, T, D, K }

/** One cut segment of a stroke in internal (y-down) glyph units. */
class Seg(val pts: List<Pt>, val len: Double) {
    var th = 0.0
    var te = 0.0
    var kind = SegKind.H
}

/** One stroke of a styled glyph: its outline polygons (y up), the transformed median (y up), segments and flags. */
data class StyledStroke(
    val polys: List<List<Pt>>,
    val median: List<Pt>,
    val kinds: List<SegKind>,
    /** Where each segment after the first starts, as a fraction of the median's length. */
    val joints: List<Double>,
    val needle: Boolean,
)

data class StyledGlyph(val schoolId: String, val strokes: List<StyledStroke>)

/** The outline generator (school1.js + school2.js `styleGlyph`). */
object SchoolShapes {
    private fun gb(s: Double, c: Double, sig: Double): Double {
        val d = (s - c) / sig
        return exp(-d * d)
    }

    fun resamp(pts: List<Pt>, step: Double): List<Pt> {
        if (pts.isEmpty()) return pts
        val out = ArrayList<Pt>()
        out += pts[0]
        var acc = 0.0
        for (i in 1 until pts.size) {
            val a = pts[i - 1]
            val b = pts[i]
            val d = hypot(b.x - a.x, b.y - a.y)
            var pos = 0.0
            if (d < 1e-9) continue
            while (acc + (d - pos) >= step) {
                pos += step - acc
                acc = 0.0
                out += Pt(a.x + (b.x - a.x) * pos / d, a.y + (b.y - a.y) * pos / d)
            }
            acc += d - pos
        }
        val last = pts.last()
        val e = out.last()
        if (hypot(last.x - e.x, last.y - e.y) > step * 0.3 || out.size < 2) out += last
        return out
    }

    fun plen(p: List<Pt>): Double {
        var l = 0.0
        for (i in 1 until p.size) l += hypot(p[i].x - p[i - 1].x, p[i].y - p[i - 1].y)
        return l
    }

    /** 结体: overall width / height, centre tightness, extra slant of horizontals, bow of verticals. */
    fun tf(p: Pt, sc: School): Pt {
        var dx = p.x - 512
        var dy = p.y - 512
        val r = max(0.05, hypot(dx, dy) / 400)
        val g = r.pow(sc.gam - 1)
        dx *= g * sc.sx
        dy *= g * sc.sy
        var x = 512 + dx
        val y = 512 + dy - sc.slant * dx
        x += sc.bow * (dx / 380) * max(0.0, 1 - (dy / 400) * (dy / 400))
        return Pt(x, y)
    }

    /** Cuts a stroke at its corners: direction change > 42 deg over +-7 samples, local maxima only. */
    fun split(p: List<Pt>): MutableList<Seg> {
        val n = p.size
        val ang = DoubleArray(n)
        for (i in 0 until n) {
            val k = min(7, min(i, n - 1 - i))
            if (k < 4) continue
            val ax = p[i].x - p[i - k].x
            val ay = p[i].y - p[i - k].y
            val bx = p[i + k].x - p[i].x
            val by = p[i + k].y - p[i].y
            ang[i] = abs(atan2(ax * by - ay * bx, ax * bx + ay * by)) * 57.2958
        }
        val cs = ArrayList<Int>()
        for (i in 4 until n - 4) {
            if (ang[i] <= 42) continue
            var mx = true
            for (j in max(0, i - 8)..min(n - 1, i + 8)) if (ang[j] > ang[i] || (ang[j] == ang[i] && j < i)) mx = false
            if (mx) cs += i
        }
        val segs = ArrayList<List<Pt>>()
        var st = 0
        for (c in cs) {
            segs += p.subList(st, c + 1)
            st = c
        }
        segs += p.subList(st, n)
        if (segs.size > 1 && plen(segs[0]) < 64) segs.removeAt(0)
        if (segs.size > 1 && plen(segs[segs.size - 1]) < 30) segs.removeAt(segs.size - 1)
        return segs.map { Seg(it, plen(it)) }.toMutableList()
    }

    private fun deg(a: Pt, b: Pt) = atan2(b.y - a.y, b.x - a.x) * 57.2958

    fun classify(segs: MutableList<Seg>) {
        for (sg in segs) {
            val p = sg.pts
            val n = p.size
            sg.th = deg(p[0], p[n - 1])
            sg.te = deg(p[max(0, (n * 0.7).toInt() - 1)], p[n - 1])
        }
        if (segs.size > 1 && segs[0].len < 120 && segs[0].len < 0.4 * segs[1].len && segs[0].th > 20 && segs[0].th < 80 && segs[1].th >= 62) segs.removeAt(0)
        for (j in segs.indices) {
            val sg = segs[j]
            val th = sg.th
            val last = j == segs.size - 1
            val prev = if (j > 0) segs[j - 1] else null
            sg.kind =
                if (prev != null && last && sg.len < 220 && sg.len < 0.5 * prev.len && (th > 112 || th < -17)) SegKind.K
                else if (segs.size == 1 && sg.len < 200 && ((th > 18 && th < 75) || (th > 105 && th < 165) || (th >= 75 && th <= 105 && sg.len < 90))) SegKind.D
                else if (th >= -17 && th <= 25) SegKind.H
                else if (th > 25 && th < 62) SegKind.N
                else if (th >= 62 && th <= 112) (if (th >= 92 && sg.te >= 118 && !(prev != null && prev.kind == SegKind.H)) SegKind.P else SegKind.V)
                else if (th > 112 || th < -150) SegKind.P
                else if (th > -75 && th < -17) SegKind.T
                else if (last) SegKind.K else SegKind.T
        }
    }

    // ------------------------------------------------------------------------------------------- caps

    private fun flip(c: List<DoubleArray>) = c.reversed().map { doubleArrayOf(it[0], -it[1]) }

    private fun l(vararg v: Double): List<DoubleArray> = v.toList().chunked(2).map { doubleArrayOf(it[0], it[1]) }

    private class Caps(val hs: List<DoubleArray>, val he: List<DoubleArray>, val vs: List<DoubleArray>, val ve: List<DoubleArray>, val sh: List<DoubleArray>, val de: List<DoubleArray>)

    private val RS = l(0.3, 0.92, 0.55, 0.55, 0.66, 0.05, 0.58, -0.45, 0.34, -0.88)
    private val SQ = l(0.06, 0.8, 0.44, -0.8, 0.52, -1.12, 0.3, -1.04)
    private val PTC = l(0.3, 0.7, 0.66, -0.2, 0.86, -0.9, 0.46, -0.9)
    private val TIP = l(0.07, 0.0)
    private val DOT0 = l(0.12, 0.7, 0.2, 0.0, 0.12, -0.7)

    private val CAPS = mapOf(
        Cap.ROUND to Caps(
            RS, l(0.28, -0.92, 0.56, -0.6, 0.7, -0.05, 0.62, 0.55, 0.36, 0.92),
            l(0.28, 0.9, 0.52, 0.5, 0.6, 0.0, 0.46, -0.55, 0.2, -0.92), l(0.26, -0.9, 0.5, -0.45, 0.56, 0.0, 0.5, 0.45, 0.26, 0.9),
            l(0.3, 0.7, 0.55, 0.1, 0.5, -0.55, 0.22, -0.95), l(0.25, -0.9, 0.5, -0.45, 0.55, 0.0, 0.5, 0.45, 0.25, 0.9),
        ),
        Cap.SQUARE to Caps(
            SQ, l(0.12, -1.0, 0.34, -0.82, 0.74, 0.1, 0.66, 0.62, 0.4, 0.96),
            flip(SQ), l(0.25, -0.92, 0.55, -0.3, 0.48, 0.3, 0.16, 0.9),
            l(0.25, 0.6, 0.5, -0.2, 0.44, -1.0, 0.1, -1.04), l(0.1, -1.0, 0.42, -0.7, 0.46, 0.3, 0.2, 0.95),
        ),
        Cap.POINT to Caps(
            PTC, l(0.25, -0.85, 0.5, -0.35, 0.5, 0.4, 0.26, 0.9),
            flip(PTC), l(0.26, -0.9, 0.5, -0.45, 0.56, 0.0, 0.5, 0.45, 0.26, 0.9),
            l(0.3, 0.7, 0.52, 0.1, 0.46, -0.55, 0.2, -0.95), l(0.25, -0.9, 0.5, -0.45, 0.55, 0.0, 0.5, 0.45, 0.25, 0.9),
        ),
    )

    // ------------------------------------------------------------------------------------------- shapes

    private fun smoothArr(a: DoubleArray, r: Int): DoubleArray {
        if (r == 0) return a
        return DoubleArray(a.size) { i ->
            var x = 0.0
            var c = 0
            for (j in max(0, i - r)..min(a.size - 1, i + r)) {
                x += a[j]
                c++
            }
            x / c
        }
    }

    private fun tanAt(p: List<Pt>, i: Int): Pt {
        val a = p[max(0, i - 2)]
        val b = p[min(p.size - 1, i + 2)]
        val dx = b.x - a.x
        val dy = b.y - a.y
        val l = hypot(dx, dy).takeIf { it > 0 } ?: 1.0
        return Pt(dx / l, dy / l)
    }

    private class Opt(val first: Boolean, val last: Boolean, val afterH: Boolean, val needle: Boolean)

    private class Profile(val a: DoubleArray, val b: DoubleArray, val cS: List<DoubleArray>?, val cE: List<DoubleArray>?)

    private fun profile(sg: Seg, sc: School, w: Double, o: Opt): Profile {
        val n = sg.pts.size
        val L = sg.len
        var a = DoubleArray(n)
        var b = DoubleArray(n)
        val k = sg.kind
        val cp = CAPS.getValue(sc.cap)
        for (i in 0 until n) {
            val u = if (n > 1) i.toDouble() / (n - 1) else 0.0
            val s = u * L
            var x: Double
            var y: Double
            when (k) {
                SegKind.H -> {
                    val wa = 0.5 * (1 - (1 - sc.waist) * sin(PI * u))
                    x = wa + (if (o.first) sc.hs[0] * gb(s, 0.0, 0.9 * w) else 0.0) + (if (o.last) sc.he[0] * gb(s, L, sc.heW[0] * w) else 0.0)
                    y = wa + (if (o.first) sc.hs[1] * gb(s, 0.0, 0.9 * w) else 0.0) + (if (o.last) sc.he[1] * gb(s, L, sc.heW[1] * w) else 0.0)
                }
                SegKind.V -> {
                    val wa = 0.5 * (1 - (1 - sc.vwaist) * sin(PI * u))
                    val tp = if (o.needle) (if (u < 0.55) 1.0 else 1 - ((u - 0.55) / 0.45).pow(1.7)) else 1.0
                    val v = if (o.last && !o.needle) gb(s, L, 0.5 * w) else 0.0
                    x = (wa + (if (o.first || o.afterH) (if (o.afterH) 1.4 else 1.0) * sc.vs * gb(s, 0.0, 0.85 * w) else 0.0) + 0.05 * v) * tp
                    y = (wa + 0.03 * v) * tp
                }
                SegKind.P -> {
                    val tp = if (o.last) 1 - u.pow(sc.tq) else 1 - 0.4 * u
                    x = 0.5 * tp + (if (o.first) sc.vs * gb(s, 0.0, 0.8 * w) else 0.0)
                    y = 0.5 * tp
                }
                SegKind.N -> {
                    val uf = sc.footU
                    val g0 = if (o.first) 0.17 else 0.32
                    if (u < uf) {
                        x = g0 + (0.5 - g0) * (u / uf).pow(1.5)
                        y = x
                    } else if (o.last) {
                        val v = (u - uf) / (1 - uf)
                        x = 0.5 * (1 - v).pow(sc.footA)
                        y = 0.5 * (1 - v).pow(sc.footB)
                    } else {
                        x = 0.5
                        y = 0.5
                    }
                }
                SegKind.T -> {
                    val tp = if (o.last) 1 - u.pow(1.15) else 1 - 0.3 * u
                    x = 0.5 * tp + (if (o.first) 0.04 * gb(s, 0.0, 0.8 * w) else 0.0)
                    y = 0.5 * tp + (if (o.first) 0.14 * gb(s, 0.0, 0.8 * w) else 0.0)
                }
                SegKind.D -> {
                    x = if (sc.cap == Cap.SQUARE) 0.5 * (0.1 + 0.9 * min(1.0, u / 0.85)) else 0.5 * (0.12 + 0.88 * sin(min(1.0, u / 0.8) * PI / 2).pow(1.2))
                    y = x
                }
                SegKind.K -> {
                    x = 0.5 * (1 - u).pow(0.85)
                    y = x
                }
            }
            a[i] = x * w
            b[i] = y * w
        }
        var cS: List<DoubleArray>? = null
        var cE: List<DoubleArray>? = null
        when (k) {
            SegKind.H -> {
                cS = if (o.first) cp.hs else null
                cE = if (o.last) cp.he else null
            }
            SegKind.V -> {
                cS = if (o.first) cp.vs else if (o.afterH) cp.sh else null
                cE = if (o.last) (if (o.needle) TIP else cp.ve) else null
            }
            SegKind.P -> {
                cS = if (o.first) cp.vs else null
                cE = if (o.last) TIP else null
            }
            SegKind.N -> {
                cS = if (o.first) DOT0 else null
                cE = if (o.last) TIP else null
                a = smoothArr(a, sc.smooth)
                b = smoothArr(b, sc.smooth)
            }
            SegKind.T -> {
                cS = if (o.first) (if (sc.cap == Cap.POINT) CAPS.getValue(Cap.ROUND).hs else cp.hs) else null
                cE = if (o.last) TIP else null
            }
            SegKind.D -> {
                cS = TIP
                cE = cp.de
            }
            SegKind.K -> cE = TIP
        }
        return Profile(a, b, cS, cE)
    }

    private class Shape(val poly: List<Pt>, val wS: Double, val wE: Double)

    private fun shape(sg: Seg, sc: School, w: Double, o: Opt): Shape {
        val pr = profile(sg, sc, w, o)
        val p = sg.pts
        val n = p.size
        val aSide = ArrayList<Pt>(n)
        val bSide = ArrayList<Pt>(n)
        for (i in 0 until n) {
            val t = tanAt(p, i)
            val nx = -t.y
            val ny = t.x
            aSide += Pt(p[i].x - nx * pr.a[i], p[i].y - ny * pr.a[i])
            bSide += Pt(p[i].x + nx * pr.b[i], p[i].y + ny * pr.b[i])
        }
        val poly = ArrayList<Pt>(aSide)
        fun cap(list: List<DoubleArray>, idx: Int, sgn: Double) {
            val t = tanAt(p, idx)
            val nx = -t.y
            val ny = t.x
            for (c in list) {
                val q = if (c[1] > 0) c[1] * pr.b[idx] else c[1] * pr.a[idx]
                val d = sgn * c[0] * w * sc.cs
                poly += Pt(p[idx].x + t.x * d + nx * q, p[idx].y + t.y * d + ny * q)
            }
        }
        pr.cE?.let { cap(it, n - 1, 1.0) }
        for (i in n - 1 downTo 0) poly += bSide[i]
        pr.cS?.let { cap(it, 0, -1.0) }
        return Shape(poly, pr.a[0] + pr.b[0], pr.a[n - 1] + pr.b[n - 1])
    }

    private fun disc(c: Pt, r: Double): List<Pt> = (0 until 14).map { i -> Pt(c.x + r * cos(i * 0.4488), c.y + r * sin(i * 0.4488)) }

    private fun segW(sg: Seg, sc: School, f: Double, j: Int, n: Int): Double {
        val k = sg.kind
        var w = when (k) {
            SegKind.H -> sc.wH
            SegKind.V -> sc.wV
            SegKind.P -> sc.wP
            SegKind.N -> sc.wN
            SegKind.D -> sc.wD
            else -> sc.wT
        }
        if (k == SegKind.H && j > 0) w *= 1.15
        if (k == SegKind.H && n <= 3) w *= if (n <= 2) 1.22 else 1.1
        if (k == SegKind.H && sg.len < 170) w *= 0.92
        if (k == SegKind.V && sg.len < 200) w *= 0.88
        if (k == SegKind.P && sg.len < 200) w *= 0.85
        if (k == SegKind.N && sg.len < 260) w *= 0.8
        w *= f
        return min(w, sg.len * (if (k == SegKind.D) 0.8 else 0.7))
    }

    /**
     * Styles one glyph: [medians] in the glyph file's coordinates (y up). [overrides] fixes the classifier per stroke
     * (the design's "人工校正字段"): stroke index -> kind string, applied when the segment count matches.
     */
    fun style(medians: List<List<Pt>>, sc: School, overrides: Map<Int, String> = emptyMap()): StyledGlyph {
        val n = medians.size
        val f = max(0.7, min(1.2, 1.25 - 0.045 * n))
        val strokes = ArrayList<StyledStroke>()
        medians.forEachIndexed { si, m ->
            var pts = resamp(m.map { Pt(it.x, 900 - it.y) }, 8.0).map { tf(it, sc) }
            pts = resamp(pts, 8.0)
            val segs = if (pts.size >= 2) split(pts) else mutableListOf(Seg(pts, plen(pts)))
            classify(segs)
            overrides[si]?.let { o -> applyOverride(segs, o) }
            // v0.2: the school's own structure, after the kinds are settled (they must not change with the structure)
            if (sc.st != Structure.NONE) {
                for (j in segs.indices) {
                    val a = segs[j]
                    var q = a.pts.map { sc.st.apply(it) }
                    // a longer / shorter hook (钩): scale the hook segment about its start
                    if (a.kind == SegKind.K && sc.hookLen != 1.0) { val o = q[0]; q = q.map { Pt(o.x + (it.x - o.x) * sc.hookLen, o.y + (it.y - o.y) * sc.hookLen) } }
                    val b = Seg(q, plen(q))
                    b.kind = a.kind
                    b.th = a.th
                    b.te = a.te
                    segs[j] = b
                }
            }
            val polys = ArrayList<List<Pt>>()
            var prevW = 0.0
            var needle = false
            val all = ArrayList<Pt>()
            val joints = ArrayList<Double>()
            var acc = 0.0
            segs.forEachIndexed { j, sg ->
                val first = j == 0
                val last = j == segs.size - 1
                val k = sg.kind
                val w = if (k == SegKind.K) prevW else segW(sg, sc, f, j, n)
                var nd = false
                if (sc.needle && k == SegKind.V && first && last && si == n - 1 && n > 1 && sg.len > 330) {
                    nd = true
                    needle = true
                }
                val o = Opt(first, last, j > 0 && k == SegKind.V && segs[j - 1].kind == SegKind.H, nd)
                val sh = shape(sg, sc, w, o)
                if (j > 0) polys += disc(sg.pts[0], 0.5 * (if (k == SegKind.K) prevW * 1.05 else min(prevW, sh.wS)) * sc.joint)
                polys += sh.poly
                prevW = sh.wE
                if (j > 0) joints += acc
                acc += sg.len
                sg.pts.forEachIndexed { i, q -> if (j == 0 || i > 0) all += q }
            }
            val total = max(acc, 1e-6)
            strokes += StyledStroke(
                polys = polys.map { poly -> orient(poly).map { Pt(it.x, 900 - it.y) } },
                median = all.map { Pt(it.x, 900 - it.y) },
                kinds = segs.map { it.kind },
                joints = joints.map { it / total },
                needle = needle,
            )
        }
        return StyledGlyph(sc.id, strokes)
    }

    private fun area(p: List<Pt>): Double {
        var a = 0.0
        for (i in p.indices) {
            val u = p[i]
            val v = p[(i + 1) % p.size]
            a += u.x * v.y - u.y * v.x
        }
        return a
    }

    /** Every polygon wound the same way, so a non-zero fill unions them (school2.js `dstr`). */
    private fun orient(p: List<Pt>): List<Pt> = if (area(p) < 0) p.reversed() else p

    /**
     * A human correction (design "人工校正字段"): the stroke's kinds as they should be. Applied when the segment count
     * matches, or when the classifier found one extra trailing hook (it is relabelled as the last kind); then equal
     * neighbours are merged into one segment (a 横折 with a spurious hook becomes 横 + 竖).
     */
    fun applyOverride(segs: MutableList<Seg>, o: String) {
        val want = o.map { SegKind.valueOf(it.toString()) }
        when {
            want.size == segs.size -> want.forEachIndexed { i, k -> segs[i].kind = k }
            segs.size == want.size + 1 && segs.last().kind == SegKind.K -> {
                want.forEachIndexed { i, k -> segs[i].kind = k }
                segs.last().kind = want.last()
            }
            else -> return
        }
        var i = 1
        while (i < segs.size) {
            val a = segs[i - 1]
            val b = segs[i]
            if (a.kind == b.kind && a.kind != SegKind.K && a.kind != SegKind.D) {
                val pts = a.pts + b.pts.drop(1)
                val m = Seg(pts, plen(pts))
                m.kind = a.kind
                m.th = a.th
                m.te = b.te
                segs[i - 1] = m
                segs.removeAt(i)
            } else i++
        }
    }

    /** Debug / tests: the kind string per stroke, e.g. ["H", "HVK"]. */
    /**
     * v0.3: a rubbing character ([RubbingGlyph]). The outlines are the rubbing's own ink, untouched; the median is the
     * skeleton fitted onto that ink. The stroke kinds, joints and the 悬针 flag come from [skeleton] (the same item
     * styled from its Make Me a Hanzi medians, with the hand corrections): they are properties of the character, and
     * reading them off a hand-written line that wavers would mislabel a quarter of the strokes. Joints are fractions of
     * the stroke's length, so they carry over to the fitted median.
     */
    fun fromRubbing(r: RubbingGlyph, skeleton: StyledGlyph): StyledGlyph {
        val strokes = r.strokes.mapIndexed { si, rs ->
            val k = skeleton.strokes.getOrNull(si)
            StyledStroke(
                polys = rs.polys.map { poly -> orient(poly.map { Pt(it.x, 900 - it.y) }).map { Pt(it.x, 900 - it.y) } },
                median = rs.median,
                kinds = k?.kinds ?: listOf(SegKind.H),
                joints = k?.joints ?: emptyList(),
                needle = k?.needle ?: false,
            )
        }
        return StyledGlyph(skeleton.schoolId, strokes)
    }

    fun kindStrings(g: StyledGlyph): List<String> = g.strokes.map { s -> s.kinds.joinToString("") { it.name } }

    /** Width of the stroke at an outline polygon set crossing (for tests): the longest horizontal / vertical chord. */
    fun chord(polys: List<List<Pt>>, at: Pt, horizontal: Boolean): Double {
        val ts = ArrayList<Double>()
        for (poly in polys) {
            val nn = poly.size
            for (i in 0 until nn) {
                val a = poly[i]
                val b = poly[(i + 1) % nn]
                if (horizontal) {
                    if ((a.y > at.y) != (b.y > at.y)) ts += a.x + (at.y - a.y) / (b.y - a.y) * (b.x - a.x)
                } else if ((a.x > at.x) != (b.x > at.x)) ts += a.y + (at.x - a.x) / (b.x - a.x) * (b.y - a.y)
            }
        }
        if (ts.size < 2) return 0.0
        ts.sort()
        val c = if (horizontal) at.x else at.y
        var best = 0.0
        var i = 0
        while (i + 1 < ts.size) {
            if (c >= ts[i] - 1 && c <= ts[i + 1] + 1) best = max(best, ts[i + 1] - ts[i])
            i += 2
        }
        return best
    }

    @Suppress("unused")
    private fun len(p: Pt) = sqrt(p.x * p.x + p.y * p.y)
}
