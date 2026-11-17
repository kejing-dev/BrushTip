package io.embodit.brushtip.domain

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * One stroke laid out in a cell (design `brushKinematics.principle`, ported from the approved PoC design/src/poc1.js
 * `buildStroke`): the median resampled and smoothed, pulled to the middle of the outline, extended to the outline's
 * ends, and the outline's local width W(s) measured across it every 0.25 mm. Pressure is read from that width, so the
 * press / lift is the glyph's own, not a guess.
 *
 * Cell coordinates, millimetres: origin at the cell centre, x to the right, z towards the writer (paper y = -z).
 */
class StrokePath(
    /** The outline polygons in cell mm. */
    val polys: List<List<Pt>>,
    /** Path samples every [STEP] mm. */
    val pts: List<Pt>,
    /** Outline width at each sample (mm). */
    val w: DoubleArray,
    val len: Double,
    /** Where the widest point of the second half lies (the 捺 foot), mm along the path. */
    val sWide: Double,
    val kinds: List<SegKind>,
    /** Arc length (mm) where segments after the first start. */
    val jointsMm: List<Double>,
    val needle: Boolean,
) {
    data class At(val x: Double, val z: Double, val w: Double, val tx: Double, val tz: Double)

    fun at(s: Double): At {
        val f = (s / STEP).coerceIn(0.0, (pts.size - 1).toDouble())
        val i0 = f.toInt()
        val i1 = min(pts.size - 1, i0 + 1)
        val k = f - i0
        val t = tan(pts, i0)
        return At(lerp(pts[i0].x, pts[i1].x, k), lerp(pts[i0].y, pts[i1].y, k), lerp(w[i0], w[i1], k), t.x, t.y)
    }

    val maxW: Double
        get() = w.maxOrNull() ?: 0.0

    companion object {
        const val STEP = 0.25

        fun lerp(a: Double, b: Double, k: Double) = a + (b - a) * k

        /** Glyph units (y up) -> cell mm with [s] mm per unit; the em box centre (512, 388) is the cell centre. */
        fun toCell(p: Pt, s: Double): Pt = Pt((p.x - 512) * s, -(p.y - 388) * s)

        fun build(stroke: StyledStroke, mmPerUnit: Double): StrokePath {
            val polys = stroke.polys.map { poly -> poly.map { toCell(it, mmPerUnit) } }
            var pts = stroke.median.map { toCell(it, mmPerUnit) }
            if (pts.size < 2) pts = listOf(pts.firstOrNull() ?: Pt(0.0, 0.0), (pts.firstOrNull() ?: Pt(0.0, 0.0)).let { Pt(it.x + 0.5, it.y) })
            pts = resample(pts, 1.0)
            pts = chaikin(chaikin(pts))
            pts = resample(pts, STEP)
            val medianLen = SchoolShapes.plen(pts)
            fun ext(p: Pt, q: Pt): Pt? {
                var dx = p.x - q.x
                var dz = p.y - q.y
                val l = hypot(dx, dz).takeIf { it > 0 } ?: 1.0
                dx /= l
                dz /= l
                val sp = span(polys, p.x, p.y, dx, dz) ?: return null
                val e = min(14.0, sp.second - 0.35)
                return if (e > 0.3) Pt(p.x + dx * e, p.y + dz * e) else null
            }
            val n = pts.size
            val a = ext(pts[0], pts[min(8, n - 1)])
            val b = ext(pts[n - 1], pts[max(0, n - 9)])
            val head = if (a != null) hypot(a.x - pts[0].x, a.y - pts[0].y) else 0.0
            val m = ArrayList<Pt>()
            if (a != null) m += a
            m += pts
            if (b != null) m += b
            pts = resample(m, STEP)
            val src = pts
            pts = src.mapIndexed { i, p ->
                val t = tan(src, i)
                val nx = -t.y
                val nz = t.x
                val sp = span(polys, p.x, p.y, nx, nz) ?: return@mapIndexed p
                val mid = ((sp.first + sp.second) / 2).coerceIn(-1.5, 1.5) * 0.8
                Pt(p.x + nx * mid, p.y + nz * mid)
            }
            pts = smooth(pts, 6)
            pts = resample(pts, STEP)
            var w = DoubleArray(pts.size) { i ->
                val t = tan(pts, i)
                val sp = span(polys, pts[i].x, pts[i].y, -t.y, t.x)
                if (sp != null) min(13.0, sp.second - sp.first) else 0.0
            }
            w = DoubleArray(w.size) { i ->
                var x = 0.0
                var c = 0
                for (j in max(0, i - 4)..min(w.size - 1, i + 4)) {
                    x += w[j]
                    c++
                }
                x / c
            }
            val len = (pts.size - 1) * STEP
            var sWide = len * 0.7
            var wm = 0.0
            for (i in pts.indices) if (i * STEP >= len * 0.45 && w[i] > wm) {
                wm = w[i]
                sWide = i * STEP
            }
            val joints = stroke.joints.map { (head + it * medianLen).coerceIn(0.0, len) }
            return StrokePath(polys, pts, w, len, sWide, stroke.kinds, joints, stroke.needle)
        }

        fun tan(p: List<Pt>, i: Int): Pt {
            val a = p[max(0, i - 2)]
            val b = p[min(p.size - 1, i + 2)]
            val dx = b.x - a.x
            val dz = b.y - a.y
            val l = hypot(dx, dz).takeIf { it > 0 } ?: 1.0
            return Pt(dx / l, dz / l)
        }

        fun resample(pts: List<Pt>, step: Double): List<Pt> = SchoolShapes.resamp(pts, step)

        fun chaikin(p: List<Pt>): List<Pt> {
            if (p.size < 3) return p
            val o = ArrayList<Pt>()
            o += p[0]
            for (i in 0 until p.size - 1) {
                val a = p[i]
                val b = p[i + 1]
                o += Pt(a.x * 0.75 + b.x * 0.25, a.y * 0.75 + b.y * 0.25)
                o += Pt(a.x * 0.25 + b.x * 0.75, a.y * 0.25 + b.y * 0.75)
            }
            o += p.last()
            return o
        }

        fun smooth(p: List<Pt>, r: Int): List<Pt> =
            p.mapIndexed { i, q ->
                if (i == 0 || i == p.size - 1) return@mapIndexed q
                val a = max(0, i - r)
                val b = min(p.size - 1, i + r)
                var x = 0.0
                var z = 0.0
                for (j in a..b) {
                    x += p[j].x
                    z += p[j].y
                }
                Pt(x / (b - a + 1), z / (b - a + 1))
            }

        /**
         * The line through (px, pz) along (nx, nz) crosses the outline polygons; returns the merged interval [lo, hi]
         * (in mm along the line) that contains 0, or the nearest one. Each polygon is crossed on its own (even-odd
         * pairs per polygon), the intervals of overlapping polygons are merged.
         */
        fun span(polys: List<List<Pt>>, px: Double, pz: Double, nx: Double, nz: Double): Pair<Double, Double>? {
            val iv = ArrayList<Pair<Double, Double>>()
            for (poly in polys) {
                val ts = ArrayList<Double>()
                val n = poly.size
                for (i in 0 until n) {
                    val a = poly[i]
                    val b = poly[(i + 1) % n]
                    val ex = b.x - a.x
                    val ez = b.y - a.y
                    val ax = a.x - px
                    val az = a.y - pz
                    val den = nx * ez - nz * ex
                    if (abs(den) < 1e-9) continue
                    val t = (ax * ez - az * ex) / den
                    val u = (ax * nz - az * nx) / den
                    if (u >= 0 && u < 1) ts += t
                }
                ts.sort()
                var i = 0
                while (i + 1 < ts.size) {
                    iv += ts[i] to ts[i + 1]
                    i += 2
                }
            }
            if (iv.isEmpty()) return null
            iv.sortBy { it.first }
            val merged = ArrayList<Pair<Double, Double>>()
            for (v in iv) {
                val last = merged.lastOrNull()
                if (last != null && v.first <= last.second + 0.05) merged[merged.size - 1] = last.first to max(last.second, v.second) else merged += v
            }
            var best: Pair<Double, Double>? = null
            var bd = 1e9
            for (v in merged) {
                val d = if (v.first <= 0 && v.second >= 0) 0.0 else min(abs(v.first), abs(v.second))
                if (d < bd) {
                    bd = d
                    best = v
                }
            }
            return best
        }
    }
}
