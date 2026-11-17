package io.embodit.brushtip.domain

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The ghost brush's geometry (design `assets.brush`, `spatialLayout.ghostBrush`), millimetres, brush space = the demo
 * cell's frame: x right, y up from the paper, z towards the writer. Ported from the approved PoC (design/src/poc2.js):
 * the whole 45 mm tip is one deforming grid of [NR] rings x [NS] sides; the contact end flattens into an ellipse as wide
 * as the ink, trails behind the travel and bends flat on the paper; off the paper it is a cone again.
 *
 * Shaft (from the tip root up): ferrule 16 mm (r 5.4 -> 4.6), rod 209 mm (r 4.5), cap; total 270 mm with the tip.
 */
class BrushTip {
    val positions = FloatArray(NR * NS * 3)
    /** Shaft root (the tip's root ring centre) and the shaft's up axis (unit), in brush space. */
    var shaftRoot = doubleArrayOf(0.0, TIP, 0.0)
        private set
    var shaftUp = doubleArrayOf(0.0, 1.0, 0.0)
        private set

    private val cx = DoubleArray(NR)
    private val cy = DoubleArray(NR)
    private val cz = DoubleArray(NR)
    private val txa = DoubleArray(NR)
    private val tya = DoubleArray(NR)
    private val tza = DoubleArray(NR)
    private val qa = DoubleArray(NR)

    private fun integ(rx: Double, ry: Double, rz: Double, aD: DoubleArray, thx: Double, thz: Double, u1: Double): Double {
        val du = TIP / (NR - 1)
        var x = rx
        var y = ry
        var z = rz
        for (j in 0 until NR) {
            val u = j * du
            val q = if (u1 >= TIP) 0.0 else sstep((u - u1) / LB)
            var dx = aD[0] * (1 - q) + thx * q
            var dy = aD[1] * (1 - q)
            var dz = aD[2] * (1 - q) + thz * q
            val l = sqrt(dx * dx + dy * dy + dz * dz).takeIf { it > 0 } ?: 1.0
            dx /= l
            dy /= l
            dz /= l
            cx[j] = x
            cy[j] = y
            cz[j] = z
            txa[j] = dx
            tya[j] = dy
            tza[j] = dz
            qa[j] = q
            x += dx * du
            y += dy * du
            z += dz * du
        }
        return cy[NR - 1]
    }

    /**
     * [ax], [az]: where the tip touches (or hovers over) the paper; [h]: height above the paper; [d]: press depth;
     * [aD]: unit vector down the shaft; [ang]: heading the bristles trail to; [wC]: contact width; [baseY]: paper plane y.
     */
    fun setPose(ax: Double, az: Double, h: Double, d: Double, aD: DoubleArray, ang: Double, wC: Double, baseY: Double = 0.5) {
        val by = baseY
        val thx = cos(ang)
        val thz = sin(ang)
        val nx = ax + aD[0] * d
        val ny = by + h + aD[1] * d
        val nz = az + aD[2] * d
        val rx = nx - aD[0] * TIP
        var ry = ny - aD[1] * TIP
        val rz = nz - aD[2] * TIP
        ry -= by
        var u1 = TIP + 1
        if (ny - by < 0.2) {
            var lo = 0.0
            var hi = TIP
            repeat(14) {
                val mid = (lo + hi) / 2
                if (integ(rx, ry, rz, aD, thx, thz, mid) > 0.25) lo = mid else hi = mid
            }
            u1 = (lo + hi) / 2
        }
        integ(rx, ry, rz, aD, thx, thz, u1)
        val us = min(TIP, u1 + 0.75 * LB)
        val f = us / TIP * (NR - 1)
        val i0 = min(NR - 1, f.toInt())
        val i1 = min(NR - 1, i0 + 1)
        val kk = f - i0
        val sx = ax - (cx[i0] + (cx[i1] - cx[i0]) * kk)
        val sz = az - (cz[i0] + (cz[i1] - cz[i0]) * kk)
        val lx = sin(ang)
        val lz = -cos(ang)
        for (j in 0 until NR) {
            val u = TIP * j / (NR - 1)
            val tx = txa[j]
            val ty = tya[j]
            val tz = tza[j]
            val dt = tx * lx + tz * lz
            var e1x = lx - tx * dt
            var e1y = -ty * dt
            var e1z = lz - tz * dt
            val l = sqrt(e1x * e1x + e1y * e1y + e1z * e1z).takeIf { it > 0 } ?: 1.0
            e1x /= l
            e1y /= l
            e1z /= l
            val e2x = ty * e1z - tz * e1y
            val e2y = tz * e1x - tx * e1z
            val e2z = tx * e1y - ty * e1x
            val rr = r0(u)
            val q = qa[j]
            val v = if (u1 >= TIP) 0.0 else max(0.0, (u - u1) / (TIP - u1))
            val g = sqrt(max(0.0, 1 - v.pow(2.5)))
            var lat = rr + ((wC / 2) * g - rr) * q
            val th = rr * (1 - 0.6 * q)
            if (lat < 0.05) lat = 0.05
            for (k in 0 until NS) {
                val ph = k.toDouble() / NS * 2 * PI
                val c = cos(ph) * lat
                val s = sin(ph) * th
                val o = (j * NS + k) * 3
                val y = cy[j] + e1y * c + e2y * s
                positions[o] = (cx[j] + sx + e1x * c + e2x * s).toFloat()
                positions[o + 1] = (by + (if (u1 < TIP && y < 0.12) 0.12 else y)).toFloat()
                positions[o + 2] = (cz[j] + sz + e1z * c + e2z * s).toFloat()
            }
        }
        // ring 0 of the PoC is the root (u = 0); the shaft sits on it, pointing up = -aD
        shaftRoot = doubleArrayOf(rx + sx, by + ry, rz + sz)
        shaftUp = doubleArrayOf(-aD[0], -aD[1], -aD[2])
    }

    /** Lowest point of the tip mesh (mm above brush-space y = 0). */
    fun lowestY(): Float {
        var m = Float.MAX_VALUE
        var i = 1
        while (i < positions.size) {
            if (positions[i] < m) m = positions[i]
            i += 3
        }
        return m
    }

    /** Per-vertex normals of the grid (central differences around the ring and along it). */
    fun normals(out: FloatArray = FloatArray(NR * NS * 3)): FloatArray {
        for (j in 0 until NR) for (k in 0 until NS) {
            val a = (j * NS + (k + 1) % NS) * 3
            val b = (j * NS + (k + NS - 1) % NS) * 3
            val c = (min(NR - 1, j + 1) * NS + k) * 3
            val d = (max(0, j - 1) * NS + k) * 3
            val ux = positions[a] - positions[b]
            val uy = positions[a + 1] - positions[b + 1]
            val uz = positions[a + 2] - positions[b + 2]
            val vx = positions[c] - positions[d]
            val vy = positions[c + 1] - positions[d + 1]
            val vz = positions[c + 2] - positions[d + 2]
            var nx = uy * vz - uz * vy
            var ny = uz * vx - ux * vz
            var nz = ux * vy - uy * vx
            val l = sqrt(nx * nx + ny * ny + nz * nz).takeIf { it > 1e-9f } ?: 1f
            nx /= l
            ny /= l
            nz /= l
            val o = (j * NS + k) * 3
            out[o] = nx
            out[o + 1] = ny
            out[o + 2] = nz
        }
        return out
    }

    companion object {
        const val NR = 26
        const val NS = 16
        const val TIP = 45.0
        const val LB = 12.0
        const val SHAFT_LEN = 225.0
        const val TOTAL_LEN = TIP + SHAFT_LEN

        /** Rest radius of the tip at u mm from its root. */
        fun r0(u: Double): Double {
            val t = u / TIP
            return 5 * (1 + 0.10 * sin(PI * min(1.0, t / 0.45))) * max(0.0, 1 - t.pow(2.4)).pow(0.8)
        }

        fun sstep(x0: Double): Double {
            val x = x0.coerceIn(0.0, 1.0)
            return x * x * (3 - 2 * x)
        }

        /** Triangle indices of the grid (two per quad, 25 x 16 quads). */
        val INDICES: List<Int> by lazy {
            val idx = ArrayList<Int>()
            for (j in 0 until NR - 1) for (k in 0 until NS) {
                val a = j * NS + k
                val b = j * NS + (k + 1) % NS
                val c = a + NS
                val d = b + NS
                idx += listOf(a, b, c, b, d, c)
            }
            idx
        }

        /** Ink share of ring j (0 = root): the lower two thirds are dipped (#2A2A30), blending back 10 - 20 mm from the point. */
        fun inkShare(j: Int): Float {
            val u = TIP * j / (NR - 1)
            return sstep((u - 10) / 10).toFloat()
        }

        @Suppress("unused")
        private fun len(x: Double, z: Double) = hypot(x, z)
    }
}
