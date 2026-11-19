package io.embodit.brushtip.domain.ink

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The brush rules of the demo mode (ink-brush design `brushModel`), pure so the unit tests pin every number.
 * Units: millimetres, seconds; pressure p, ink load L and shade c are 0..1.
 */
object InkModel {
    /** Tip height above the paper beyond which nothing is deposited (design `contact`). */
    const val LIFT_MM = 0.3f

    /** One stamp every 0.5 mm of path: distance based, so the frame rate does not change the ink (design `lowFps`). */
    const val STEP_MM = 0.5f

    /** Ink used per mm² of track (design `inkLoad`: a full brush writes about two 「永」). */
    const val INK_PER_MM2 = 1f / 14000f

    /** Below this load only a pale grey scratch is left (design `dryBrush`). */
    const val EMPTY_LOAD = 0.03f

    /** Bleed: the tip stays slower than 15 mm/s for more than 0.35 s (design `bleed`). */
    const val BLEED_SPEED = 15f
    const val BLEED_DELAY = 0.35f
    const val BLEED_RATE = 5.5f
    const val BLEED_CAP = 7f
    const val BLEED_CAP_PALE = 3f

    /** A bled ring sets over 1.5 s after the lift, ending 10 % lighter (design `bleed`). */
    const val DRY_SECONDS = 1.5f
    const val DRY_FADE = 0.1f

    /** Share of the stamp width left white at most; the bristle rule needs a few bristles to stay inked. */
    const val MAX_STREAKS = 0.92f

    /** Thick ink #141414, the bleed rim 40 % lighter, the dry scratch, cinnabar seal paste #C2362B, rice paper. */
    const val INK_RGB = 0x141414
    const val SCRATCH_RGB = 0xCDC8BE
    const val SEAL_RGB = 0xC2362B
    const val PAPER_RGB = 0xF4EFE4

    fun clamp(v: Float, lo: Float, hi: Float): Float = if (v < lo) lo else if (v > hi) hi else v

    fun clamp01(v: Float): Float = clamp(v, 0f, 1f)

    /** Stroke width w = 1.0 + 17.0 × p^1.3 mm (p 0.5 → 7.9 mm, p 1 → 18 mm). */
    fun width(p: Float): Float = 1f + 17f * clamp01(p).pow(1.3f)

    /** Inverse of [width]: p = ((w − 1) / 17)^(1 / 1.3). */
    fun pressureOfWidth(wMm: Float): Float = clamp01((max(0f, wMm - 1f) / 17f).pow(1f / 1.3f))

    /** Ink load used by [areaMm2] of track: L −= area / 14000. */
    fun inkUse(areaMm2: Float): Float = max(0f, areaMm2) * INK_PER_MM2

    /** Load left after a straight line of [lengthMm] at constant pressure [p] (what the timeline's dip estimate uses). */
    fun loadAfterLine(load: Float, p: Float, lengthMm: Float): Float = max(0f, load - inkUse(width(p) * lengthMm))

    /**
     * Dry brush (flying white): share of the stroke width that stays white,
     * clamp((0.35 − L) / 0.3, 0, 0.8) + clamp((v − 220) / 400, 0, 0.4).
     */
    fun dryFraction(load: Float, speedMmS: Float): Float =
        clamp((0.35f - load) / 0.3f, 0f, 0.8f) + clamp((speedMmS - 220f) / 400f, 0f, 0.4f)

    /**
     * Bleed ring radius after the tip stayed put for [dwellSec]:
     * w/2 + 5.5 mm × c × L × sqrt(t − 0.35 s), at most w/2 + 7 mm (pale ink, c < 0.6: + 3 mm).
     */
    fun bleedRadius(widthMm: Float, shade: Float, load: Float, dwellSec: Float): Float {
        if (dwellSec <= BLEED_DELAY) return widthMm / 2
        val cap = widthMm / 2 + BLEED_CAP + (if (shade < 0.6f) BLEED_CAP_PALE else 0f)
        return min(cap, widthMm / 2 + BLEED_RATE * clamp01(shade) * clamp01(load) * sqrt(dwellSec - BLEED_DELAY))
    }

    /** Ink of shade [shade] on white: 1 = thick ink #141414, paler shades mix towards white. */
    fun inkRgb(shade: Float): Int {
        val k = clamp01(shade)
        val v = (255 - (255 - 0x14) * k).roundToInt()
        return (v shl 16) or (v shl 8) or v
    }
}

/** 0xRRGGBB arithmetic of the canvas layers. */
internal object Rgb {
    const val WHITE = 0xFFFFFF
    const val OPAQUE = -0x1000000

    fun mul(a: Int, b: Int): Int {
        if (a == WHITE) return b
        if (b == WHITE) return a
        val r = ((a shr 16) and 0xFF) * ((b shr 16) and 0xFF) / 255
        val g = ((a shr 8) and 0xFF) * ((b shr 8) and 0xFF) / 255
        val bl = (a and 0xFF) * (b and 0xFF) / 255
        return (r shl 16) or (g shl 8) or bl
    }

    fun darken(a: Int, b: Int): Int =
        (min((a shr 16) and 0xFF, (b shr 16) and 0xFF) shl 16) or (min((a shr 8) and 0xFF, (b shr 8) and 0xFF) shl 8) or min(a and 0xFF, b and 0xFF)

    /** [dst] moved the share [a] of the way to min(dst, src) per channel. */
    fun blendDarken(dst: Int, src: Int, a: Float): Int {
        fun ch(s: Int): Int {
            val d = (dst shr s) and 0xFF
            val m = min(d, (src shr s) and 0xFF)
            return (d + (m - d) * a).roundToInt()
        }
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    fun over(dst: Int, src: Int, a: Float): Int {
        fun ch(s: Int): Int {
            val d = (dst shr s) and 0xFF
            val v = (src shr s) and 0xFF
            return (d + (v - d) * a).roundToInt()
        }
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    fun lighten(c: Int, k: Float): Int {
        fun ch(s: Int): Int {
            val v = (c shr s) and 0xFF
            return (v + (255 - v) * k).roundToInt()
        }
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}

/** Deterministic random, so replays and tests draw the same bristles, fibres and seal mottling. */
internal class Lcg(seed: Int) {
    private var s: Long = (seed.toLong() and 0xFFFFFFFFL).let { if (it == 0L) 1L else it }

    fun next(): Float {
        s = (s * 1664525L + 1013904223L) and 0xFFFFFFFFL
        return (s / 4294967296.0).toFloat()
    }
}

/** Pure-Kotlin polygon fill (no android.graphics, so the canvas runs on a plain JVM). */
internal object InkRaster {
    /** Non-zero winding fill of closed polygons in pixel coordinates (x, y pairs) into an [n] × [n] mask, sampling pixel centres. */
    fun fill(polys: List<FloatArray>, n: Int, out: ByteArray, value: Byte = 1) {
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var edges = 0
        for (p in polys) {
            edges += p.size / 2
            for (k in 1 until p.size step 2) {
                val y = p[k]
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
        if (minY > maxY) return
        val xs = FloatArray(max(16, edges))
        val ws = IntArray(max(16, edges))
        val y0 = max(0, floor(minY).toInt())
        val y1 = min(n - 1, ceil(maxY).toInt())
        for (row in y0..y1) {
            val sy = row + 0.5f
            var cnt = 0
            for (p in polys) {
                val m = p.size / 2
                for (i in 0 until m) {
                    val j = (i + 1) % m
                    val ax = p[i * 2]
                    val ay = p[i * 2 + 1]
                    val bx = p[j * 2]
                    val by = p[j * 2 + 1]
                    if ((ay <= sy && by > sy) || (by <= sy && ay > sy)) {
                        xs[cnt] = ax + (sy - ay) / (by - ay) * (bx - ax)
                        ws[cnt] = if (by > ay) 1 else -1
                        cnt++
                    }
                }
            }
            if (cnt < 2) continue
            for (a in 1 until cnt) {
                val x = xs[a]
                val w = ws[a]
                var b = a - 1
                while (b >= 0 && xs[b] > x) {
                    xs[b + 1] = xs[b]
                    ws[b + 1] = ws[b]
                    b--
                }
                xs[b + 1] = x
                ws[b + 1] = w
            }
            var wind = 0
            for (a in 0 until cnt - 1) {
                wind += ws[a]
                if (wind != 0) {
                    val c0 = max(0, ceil(xs[a] - 0.5f).toInt())
                    val c1 = min(n - 1, ceil(xs[a + 1] - 0.5f).toInt() - 1)
                    for (c in c0..c1) out[row * n + c] = value
                }
            }
        }
    }
}
