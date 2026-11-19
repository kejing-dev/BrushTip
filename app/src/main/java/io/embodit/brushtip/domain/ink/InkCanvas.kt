package io.embodit.brushtip.domain.ink

import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One frame of the brush timeline (1/120 s): tip position on the paper in mm (origin = paper centre, +x = the
 * writer's right, +z = towards the writer), pressure [p] 0..1, tip speed [vMmS], tip height above the paper [hMm]
 * (≤ 0 = pressed in, > 0.3 mm = in the air), the timeline time this frame covers [dtSec] and the stroke it belongs to.
 */
data class InkSample(
    val xMm: Float,
    val zMm: Float,
    val p: Float,
    val vMmS: Float,
    val hMm: Float,
    val dtSec: Float,
    val strokeIndex: Int,
)

/**
 * The paper canvas of the demo mode (ink-brush design `brushModel.render`): [paperMm] square at [pxPerMm] (240 mm × 4 =
 * 960²) with the copybook cell of [cellMm] centred. Ink, bleed, flying white and the seal are all drawn here; the
 * display tiles and the saved work read this one canvas.
 *
 * Pixel (0, 0) is the paper corner at (−paperMm/2, −paperMm/2): column = +x (the writer's right), row = +z (towards
 * the writer), so row 0 is the far edge and the snapshot reads the right way up.
 *
 * Layers: `committed` (finished strokes, multiplied together: ink over ink is blacker), `stroke` (the stroke being
 * written, darkest wins, so its own stamps do not pile up), `wet` (the bleed ring of the last dwell, still setting) and
 * one seal print.
 *
 * Threads: one writer at a time ([clear], [deposit], [refill], [settle], [stampSeal], [clearSeal]: they share a writer
 * lock, normally the 120 Hz timeline thread). Any other thread may call [dirtyTiles], [copyTile], [snapshotArgb] and
 * the pixel counts meanwhile: the sheet is cut into 4 × 4 tiles with one lock each, a writer holds the locks of the
 * tiles a mark touches while it draws it, a reader those of the tile it copies and its neighbours, so a copy never
 * holds half a stamp.
 */
class InkCanvas(
    val paperMm: Float = 240f,
    val pxPerMm: Int = 4,
    val cellMm: Float = 200f,
    showGrid: Boolean = true,
) {
    /** Canvas edge in pixels (960). */
    val sizePx: Int = (paperMm * pxPerMm).roundToInt()

    /** Tile edge without the gutter (240) and with it (242): [copyTile] fills `tileStride × tileStride`. */
    val tilePx: Int = sizePx / TILES
    val tileStride: Int = tilePx + 2 * GUTTER
    val tileCount: Int = TILES * TILES

    init {
        require(sizePx % TILES == 0 && tilePx > 2 * GUTTER) { "canvas of $sizePx px does not cut into $TILES tiles" }
    }

    private val n = sizePx
    private val px = pxPerMm.toFloat()
    private val half = paperMm / 2

    private val paper = IntArray(n * n)
    private val gridded = IntArray(n * n)
    private val committed = IntArray(n * n) { Rgb.WHITE }
    private val stroke = IntArray(n * n) { Rgb.WHITE }
    private val wet = ByteArray(n * n)

    private val locks = Array(tileCount) { ReentrantLock() }
    private val dirty = AtomicIntegerArray(tileCount)
    private val writer = Any()

    /** Draws the red 米字格 of the cell under the ink (display and, by default, the snapshot). */
    @Volatile
    var showGrid: Boolean = showGrid
        set(value) {
            if (field == value) return
            field = value
            markAllDirty()
        }

    /** Ink load L 0..1 (1 after [refill]); every stamp uses area / 14000. */
    @Volatile
    var inkLoad: Float = 1f
        private set

    /** Ink shade c (1 = thick ink; the demo only uses thick ink, pale shades bleed wider and print lighter). */
    @Volatile
    var shade: Float = 1f

    /** Timeline time fed so far (sum of [InkSample.dtSec]): the clock of the bleed and of the drying. */
    @Volatile
    var timeSec: Double = 0.0
        private set

    /** Width of the last stamp (mm), 0 while the tip is in the air. */
    @Volatile
    var lastWidthMm: Float = 0f
        private set

    /** Radius of the bleed ring of the current dwell (mm), 0 when nothing bled. */
    @Volatile
    var bleedRadiusMm: Float = 0f
        private set

    /** Stamps drawn so far, and those of them drawn with white streaks (flying white). */
    @Volatile
    var stampCount: Int = 0
        private set

    @Volatile
    var streakStampCount: Int = 0
        private set

    /** True while a stroke is on the paper (between the first contact sample and the lift). */
    val inContact: Boolean
        get() = down

    // writer state (writer lock)
    @Volatile private var down = false
    private var curStroke = 0
    private var lastX = 0f
    private var lastZ = 0f
    private var lastW = 0f
    private var lastA = 0f
    private var pathMm = 0f
    private var dwell = 0f
    private var bleedDrawnMm = 0f
    private val strokeBox = intArrayOf(n, n, -1, -1)

    // wet layer (tile locks of wetBox)
    private val wetBox = intArrayOf(n, n, -1, -1)
    private var wetStrength = 1f
    private var wetLiftAt = -1.0
    private var wetStep = 0
    private var wetRgb = Rgb.lighten(InkModel.INK_RGB, BLEED_LIGHTER)

    private class SealPrint(val ox: Int, val oy: Int, val n: Int, val mask: ByteArray)

    @Volatile private var seal: SealPrint? = null

    init {
        PaperBase.paper(paper, n, px)
        paper.copyInto(gridded)
        PaperBase.grid(gridded, n, px, (paperMm - cellMm) / 2, cellMm)
        markAllDirty()
    }

    // ------------------------------------------------------------------------------------------------ writer

    /** A fresh sheet: ink, bleed and seal gone, every tile dirty. The ink load is kept (see [refill]). */
    fun clear() = synchronized(writer) {
        tiles(0, 0, n - 1, n - 1, true) {
            committed.fill(Rgb.WHITE)
            stroke.fill(Rgb.WHITE)
            wet.fill(0)
            seal = null
            resetBox(strokeBox)
            resetBox(wetBox)
            wetStrength = 1f
            wetLiftAt = -1.0
            wetStep = 0
        }
        down = false
        dwell = 0f
        pathMm = 0f
        lastWidthMm = 0f
        bleedRadiusMm = 0f
        stampCount = 0
        streakStampCount = 0
        timeSec = 0.0
    }

    /** The brush dipped into the inkstone: load back to 1 (or [load]). */
    fun refill(load: Float = 1f) = synchronized(writer) { inkLoad = InkModel.clamp01(load) }

    /**
     * Feeds one timeline frame; call it for every frame, air frames included (they run the drying clock and end the
     * stroke). In contact the canvas stamps every 0.5 mm from the previous contact sample of the same stroke, so the
     * ink depends on the path only, never on how the frames were batched. A new [InkSample.strokeIndex] or a height
     * above 0.3 mm ends the stroke (no ink is drawn across the gap).
     */
    fun deposit(sample: InkSample) = synchronized(writer) {
        timeSec += max(0f, sample.dtSec)
        if (sample.hMm > InkModel.LIFT_MM) {
            endStroke()
            advanceDrying()
            return@synchronized
        }
        if (down && sample.strokeIndex != curStroke) endStroke()
        val first = !down
        if (first) {
            // a ring still setting from the stroke before is fixed as it is: the new stroke may bleed again
            bakeWet(wetStrength)
            down = true
            curStroke = sample.strokeIndex
            dwell = 0f
            pathMm = 0f
            lastA = 0f
            bleedRadiusMm = 0f
            bleedDrawnMm = 0f
        }
        val limit = half - EDGE_MM
        val x = InkModel.clamp(sample.xMm, -limit, limit)
        val z = InkModel.clamp(sample.zMm, -limit, limit)
        val w = InkModel.width(sample.p)
        val seg = if (first) 0f else hypot(x - lastX, z - lastZ)
        val a = if (!first && seg > 0.01f) atan2(z - lastZ, x - lastX) else lastA
        var load = inkLoad
        val empty = load < InkModel.EMPTY_LOAD
        val f = if (empty) InkModel.MAX_STREAKS else min(InkModel.MAX_STREAKS, InkModel.dryFraction(load, sample.vMmS))
        val rgb = if (empty) InkModel.SCRATCH_RGB else InkModel.inkRgb(shade)
        // standing still at the same width adds nothing (the bleed clock still runs); pressing harder in place widens
        val still = !first && seg < 1e-4f && w <= lastW + 0.05f
        val steps = if (still) 0 else if (first) 1 else max(1, ceil(seg / InkModel.STEP_MM).toInt())
        val stepLen = if (first || steps == 0) 0f else seg / steps
        for (k in 1..steps) {
            val t = k / steps.toFloat()
            val sx = if (first) x else lastX + (x - lastX) * t
            val sz = if (first) z else lastZ + (z - lastZ) * t
            val sw = if (first) w else lastW + (w - lastW) * t
            pathMm += stepLen
            // the first touch has no direction yet: a plain dot, the streaks start with the movement
            stamp(sx, sz, sw, a, if (first) 0f else f, rgb)
            load = max(0f, load - InkModel.inkUse(sw * stepLen))
        }
        inkLoad = load
        lastWidthMm = w
        if (sample.vMmS < InkModel.BLEED_SPEED) {
            if (!first) dwell += max(0f, sample.dtSec)
        } else {
            dwell = 0f
            bleedRadiusMm = 0f
            bleedDrawnMm = 0f
        }
        if (dwell > InkModel.BLEED_DELAY && load > InkModel.EMPTY_LOAD) {
            val r = InkModel.bleedRadius(w, shade, load, dwell)
            if (r > bleedDrawnMm + BLEED_REDRAW_MM) {
                bleed(x, z, r, w)
                bleedDrawnMm = r
            }
            bleedRadiusMm = max(bleedRadiusMm, r)
        }
        lastX = x
        lastZ = z
        lastW = w
        lastA = a
    }

    /** Ends the stroke and fixes the wet ring at once (before a save when no air frames follow). */
    fun settle() = synchronized(writer) {
        endStroke()
        bakeWet(1f - InkModel.DRY_FADE)
    }

    private fun endStroke() {
        if (!down) return
        down = false
        lastWidthMm = 0f
        val b = strokeBox
        if (b[2] >= 0) {
            tiles(b[0], b[1], b[2], b[3], true) {
                for (y in b[1]..b[3]) {
                    val row = y * n
                    for (x in b[0]..b[2]) {
                        val s = stroke[row + x]
                        if (s != Rgb.WHITE) {
                            committed[row + x] = Rgb.mul(committed[row + x], s)
                            stroke[row + x] = Rgb.WHITE
                        }
                    }
                }
            }
            resetBox(b)
        }
        if (wetBox[2] >= 0) {
            wetLiftAt = timeSec
            wetStep = 0
        }
    }

    /** The ring sets over 1.5 s of timeline time after the lift: 10 % lighter in a few steps, then part of the ink. */
    private fun advanceDrying() {
        if (wetBox[2] < 0 || wetLiftAt < 0) return
        val e = (timeSec - wetLiftAt).toFloat()
        if (e >= InkModel.DRY_SECONDS) {
            bakeWet(1f - InkModel.DRY_FADE)
            return
        }
        val step = floor(e / InkModel.DRY_SECONDS * DRY_STEPS).toInt()
        if (step == wetStep) return
        wetStep = step
        val b = wetBox
        tiles(b[0], b[1], b[2], b[3], true) { wetStrength = 1f - InkModel.DRY_FADE * step / DRY_STEPS }
    }

    private fun bakeWet(strength: Float) {
        val b = wetBox
        if (b[2] < 0) return
        tiles(b[0], b[1], b[2], b[3], true) {
            for (y in b[1]..b[3]) {
                val row = y * n
                for (x in b[0]..b[2]) {
                    val a = wet[row + x].toInt() and 0xFF
                    if (a != 0) {
                        committed[row + x] = Rgb.blendDarken(committed[row + x], wetRgb, a / 255f * strength)
                        wet[row + x] = 0
                    }
                }
            }
            wetStrength = 1f
        }
        resetBox(b)
        wetLiftAt = -1.0
        wetStep = 0
    }

    // ------------------------------------------------------------------------------------------------ marks

    private fun toPx(mm: Float) = (mm + half) * px

    /** One stamp: a disc of the stroke width, or, with flying white, only the bristles that still carry ink. */
    private fun stamp(xMm: Float, zMm: Float, wMm: Float, angle: Float, f: Float, rgb: Int) {
        val w = wMm * px
        val cx = toPx(xMm)
        val cy = toPx(zMm)
        val r = max(0.5f, w / 2)
        stampCount++
        val x0 = floor(cx - r).toInt() - 1
        val y0 = floor(cy - r).toInt() - 1
        val x1 = ceil(cx + r).toInt() + 1
        val y1 = ceil(cy + r).toInt() + 1
        tiles(x0, y0, x1, y1, true) {
            if (f < SOLID_BELOW) {
                disc(cx, cy, r, rgb)
            } else {
                streakStampCount++
                val nx = -sin(angle)
                val ny = cos(angle)
                val br = max(0.7f, w / BRISTLES * 0.75f)
                for (k in 0 until BRISTLES) {
                    // each bristle runs dry and catches again along the path: broken streaks, not ruled lines
                    val thr = BRISTLE_T[k] + 0.15f * sin(pathMm * 0.9f + k * 2.4f)
                    if (thr < f) continue
                    val o = BRISTLE_O[k]
                    disc(cx + nx * o * w, cy + ny * o * w, br, rgb)
                }
            }
            grow(strokeBox, x0, y0, x1, y1)
        }
    }

    /** Darkest-wins disc into the stroke layer (pixel centres inside the radius). */
    private fun disc(cx: Float, cy: Float, r: Float, rgb: Int) {
        val y0 = max(0, floor(cy - r).toInt())
        val y1 = min(n - 1, ceil(cy + r).toInt())
        val rr = r * r
        for (y in y0..y1) {
            val dy = y + 0.5f - cy
            val h = rr - dy * dy
            if (h < 0f) continue
            val s = sqrt(h)
            val x0 = max(0, ceil(cx - s - 0.5f).toInt())
            val x1 = min(n - 1, floor(cx + s - 0.5f).toInt())
            val row = y * n
            for (x in x0..x1) stroke[row + x] = Rgb.darken(stroke[row + x], rgb)
        }
    }

    /** Bleed ring into the wet layer: 40 % lighter than the ink, fading to nothing at [rMm], fibre hairs at the rim. */
    private fun bleed(xMm: Float, zMm: Float, rMm: Float, wMm: Float) {
        val cx = toPx(xMm)
        val cy = toPx(zMm)
        val rad = rMm * px
        val reach = rad * 1.45f
        val bx0 = floor(cx - reach).toInt() - 1
        val by0 = floor(cy - reach).toInt() - 1
        val bx1 = ceil(cx + reach).toInt() + 1
        val by1 = ceil(cy + reach).toInt() + 1
        tiles(bx0, by0, bx1, by1, true) {
            wetRgb = Rgb.lighten(InkModel.inkRgb(shade), BLEED_LIGHTER)
            wetStrength = 1f
            wetLiftAt = -1.0
            val y0 = max(0, floor(cy - rad).toInt())
            val y1 = min(n - 1, ceil(cy + rad).toInt())
            val x0 = max(0, floor(cx - rad).toInt())
            val x1 = min(n - 1, ceil(cx + rad).toInt())
            for (y in y0..y1) for (x in x0..x1) {
                val d = hypot(x + 0.5f - cx, y + 0.5f - cy) / rad
                if (d > 1f) continue
                val a = when {
                    d < 0.2f -> 1f
                    d < 0.75f -> 1f - (d - 0.2f) / 0.55f * 0.15f
                    else -> 0.85f * (1f - (d - 0.75f) / 0.25f)
                }
                wetMax(y * n + x, a)
            }
            // the same hairs for one dwell (they grow with the ring instead of flickering)
            val rnd = Lcg((xMm * 1000 + zMm * 7 + wMm * 13).toInt())
            for (k in 0 until 26) {
                val ang = rnd.next() * 6.283f
                val r0 = rad * (0.75f + rnd.next() * 0.25f)
                val l = rad * (0.1f + rnd.next() * 0.3f)
                val a2 = ang + 0.15f * (rnd.next() - 0.5f)
                hair(cx + cos(ang) * r0, cy + sin(ang) * r0, cx + cos(a2) * (r0 + l), cy + sin(a2) * (r0 + l), 0.55f)
            }
            grow(wetBox, bx0, by0, bx1, by1)
        }
    }

    private fun hair(ax: Float, ay: Float, bx: Float, by: Float, a: Float) {
        val steps = max(1, hypot(bx - ax, by - ay).toInt())
        for (s in 0..steps) {
            val t = s / steps.toFloat()
            val x = (ax + (bx - ax) * t).toInt()
            val y = (ay + (by - ay) * t).toInt()
            if (x in 0 until n && y in 0 until n) wetMax(y * n + x, a)
        }
    }

    private fun wetMax(i: Int, a: Float) {
        val v = (a * 255f).roundToInt()
        if (v > (wet[i].toInt() and 0xFF)) wet[i] = v.toByte()
    }

    // ------------------------------------------------------------------------------------------------ seal

    /**
     * Prints the seal: a [sizeMm] square of cinnabar centred on ([centreXMm], [centreZMm]) with [polys] left white
     * (白文), a white line inside the rim. [polys] are closed outlines as x, z pairs in mm about their own centre, +x
     * right, +z towards the writer (down on the print); the square [polyExtentMm] they live in (a glyph cell) is scaled
     * to [glyphFill] of the face. They are drawn as given: pass the outline the way it should read on the paper.
     *
     * [progress] 0..1 is how far the stone is pressed in: the print comes up in blotches and is whole at 1. One seal a
     * sheet: each call replaces the print before it, so call it every frame of the press; 0 removes it.
     * Returns whether a print is on the paper.
     */
    fun stampSeal(
        polys: List<FloatArray>,
        centreXMm: Float,
        centreZMm: Float,
        sizeMm: Float = SEAL_MM,
        progress: Float = 1f,
        polyExtentMm: Float = cellMm,
        glyphFill: Float = 0.78f,
    ): Boolean = synchronized(writer) {
        val p = InkModel.clamp01(progress)
        val old = seal
        if (p <= 0f || sizeMm <= 0f) {
            if (old != null) tiles(old.ox, old.oy, old.ox + old.n - 1, old.oy + old.n - 1, true) { seal = null }
            return@synchronized false
        }
        val s = (sizeMm * px).roundToInt()
        val ox = (toPx(centreXMm) - s / 2f).roundToInt()
        val oy = (toPx(centreZMm) - s / 2f).roundToInt()
        val next = SealPrint(ox, oy, s, sealMask(polys, s, p, polyExtentMm, glyphFill))
        val x0 = min(ox, old?.ox ?: ox)
        val y0 = min(oy, old?.oy ?: oy)
        val x1 = max(ox + s - 1, old?.let { it.ox + it.n - 1 } ?: 0)
        val y1 = max(oy + s - 1, old?.let { it.oy + it.n - 1 } ?: 0)
        tiles(x0, y0, x1, y1, true) { seal = next }
        true
    }

    fun clearSeal() = synchronized(writer) {
        val old = seal ?: return@synchronized
        tiles(old.ox, old.oy, old.ox + old.n - 1, old.oy + old.n - 1, true) { seal = null }
    }

    private fun sealMask(polys: List<FloatArray>, s: Int, progress: Float, extentMm: Float, fill: Float): ByteArray {
        val mask = ByteArray(s * s) { 1 }
        val k = s * fill / extentMm
        val glyph = ByteArray(s * s)
        InkRaster.fill(polys.map { q -> FloatArray(q.size) { i -> s / 2f + q[i] * k } }, s, glyph)
        val b0 = max(1, (0.75f * px).toInt())
        val b1 = max(b0 + 1, (1.6f * px).toInt())
        // blotches: coarse value noise (1.5 mm cells) decides which parts of the face touch the paper first
        val cell = max(2, (1.5f * px).roundToInt())
        val gn = s / cell + 2
        val rnd = Lcg(SEAL_SEED)
        val coarse = FloatArray(gn * gn) { rnd.next() }
        for (y in 0 until s) for (x in 0 until s) {
            val i = y * s + x
            val e = min(min(x, y), min(s - 1 - x, s - 1 - y))
            if (glyph[i].toInt() != 0 || e in b0 until b1) {
                mask[i] = 0
                rnd.next()
                continue
            }
            val gx = x / cell.toFloat()
            val gy = y / cell.toFloat()
            val ix = gx.toInt()
            val iy = gy.toInt()
            val fx = gx - ix
            val fy = gy - iy
            val top = coarse[iy * gn + ix] * (1 - fx) + coarse[iy * gn + ix + 1] * fx
            val bottom = coarse[(iy + 1) * gn + ix] * (1 - fx) + coarse[(iy + 1) * gn + ix + 1] * fx
            val v = 0.7f * (top * (1 - fy) + bottom * fy) + 0.3f * rnd.next()
            if (v >= progress * 1.02f) mask[i] = 0
        }
        // a seal never prints perfectly: a few pinholes stay
        val holes = Lcg(SEAL_SEED + 1)
        repeat(10) {
            val cx = holes.next() * s
            val cy = holes.next() * s
            val r = (0.15f + holes.next() * 0.25f) * px
            for (y in max(0, floor(cy - r).toInt())..min(s - 1, ceil(cy + r).toInt())) {
                for (x in max(0, floor(cx - r).toInt())..min(s - 1, ceil(cx + r).toInt())) {
                    val dx = x + 0.5f - cx
                    val dy = y + 0.5f - cy
                    if (dx * dx + dy * dy <= r * r) mask[y * s + x] = 0
                }
            }
        }
        return mask
    }

    // ------------------------------------------------------------------------------------------------ readers

    /** Indices (row × 4 + column; row 0 = the far edge, column 0 = the left) of the tiles changed since their last [copyTile]. */
    fun dirtyTiles(): IntArray {
        var cnt = 0
        for (i in 0 until tileCount) if (dirty.get(i) != 0) cnt++
        val out = IntArray(cnt)
        var k = 0
        for (i in 0 until tileCount) if (dirty.get(i) != 0 && k < cnt) out[k++] = i
        return if (k == cnt) out else out.copyOf(k)
    }

    fun isDirty(index: Int): Boolean = dirty.get(index) != 0

    fun markDirty(index: Int) = dirty.set(index, 1)

    fun markAllDirty() {
        for (i in 0 until tileCount) dirty.set(i, 1)
    }

    /**
     * Copies tile [index] as opaque ARGB into [out] (`tileStride × tileStride`, row 0 = the far side) and clears its
     * dirty mark. The outer ring of 1 px is the gutter: the neighbouring tiles' edge pixels (the tile's own edge at the
     * paper border), so bilinear sampling across two tiles meets the same texels and shows no seam.
     */
    fun copyTile(index: Int, out: IntArray): IntArray {
        require(index in 0 until tileCount) { "tile $index" }
        require(out.size >= tileStride * tileStride) { "tile buffer of ${out.size}" }
        val tx = (index % TILES) * tilePx
        val ty = (index / TILES) * tilePx
        val base = if (showGrid) gridded else paper
        tiles(tx - GUTTER, ty - GUTTER, tx + tilePx - 1 + GUTTER, ty + tilePx - 1 + GUTTER, false) {
            dirty.set(index, 0)
            for (r in 0 until tileStride) {
                val y = (ty - GUTTER + r).coerceIn(0, n - 1)
                for (c in 0 until tileStride) {
                    val x = (tx - GUTTER + c).coerceIn(0, n - 1)
                    out[r * tileStride + c] = pixel(x, y, base)
                }
            }
        }
        return out
    }

    /** The whole sheet as opaque ARGB (`sizePx × sizePx`, row 0 = the far side): paper, grid if [withGrid], ink, seal. */
    fun snapshotArgb(withGrid: Boolean = showGrid): IntArray {
        val out = IntArray(n * n)
        val base = if (withGrid) gridded else paper
        tiles(0, 0, n - 1, n - 1, false) {
            for (y in 0 until n) for (x in 0 until n) out[y * n + x] = pixel(x, y, base)
        }
        return out
    }

    /** Pixels clearly darker than the paper (ink and bleed, not the seal): the ink-area metric of the tests. */
    fun inkPixelCount(): Int {
        var cnt = 0
        tiles(0, 0, n - 1, n - 1, false) {
            for (i in 0 until n * n) if (((inkAt(i) shr 8) and 0xFF) < 200) cnt++
        }
        return cnt
    }

    /** Pixels of the seal print. */
    fun sealPixelCount(): Int = seal?.mask?.count { it.toInt() != 0 } ?: 0

    private fun inkAt(i: Int): Int {
        var k = Rgb.mul(committed[i], stroke[i])
        val a = wet[i].toInt() and 0xFF
        if (a != 0) k = Rgb.blendDarken(k, wetRgb, a / 255f * wetStrength)
        return k
    }

    private fun pixel(x: Int, y: Int, base: IntArray): Int {
        val i = y * n + x
        var c = Rgb.mul(base[i], inkAt(i))
        val s = seal
        if (s != null) {
            val sx = x - s.ox
            val sy = y - s.oy
            if (sx >= 0 && sy >= 0 && sx < s.n && sy < s.n && s.mask[sy * s.n + sx].toInt() != 0) c = Rgb.mul(c, InkModel.SEAL_RGB)
        }
        return c or Rgb.OPAQUE
    }

    // ------------------------------------------------------------------------------------------------ tiles

    /**
     * Runs [block] holding the locks of every tile the pixel rectangle touches (ascending, so two threads never wait
     * on each other); with [mark] the tiles within the gutter of the rectangle become dirty before the locks go.
     */
    private inline fun tiles(x0: Int, y0: Int, x1: Int, y1: Int, mark: Boolean, block: () -> Unit) {
        val g = if (mark) GUTTER else 0
        val c0 = (x0 - g).coerceIn(0, n - 1) / tilePx
        val c1 = (x1 + g).coerceIn(0, n - 1) / tilePx
        val r0 = (y0 - g).coerceIn(0, n - 1) / tilePx
        val r1 = (y1 + g).coerceIn(0, n - 1) / tilePx
        for (r in r0..r1) for (c in c0..c1) locks[r * TILES + c].lock()
        try {
            block()
            if (mark) for (r in r0..r1) for (c in c0..c1) dirty.set(r * TILES + c, 1)
        } finally {
            for (r in r1 downTo r0) for (c in c1 downTo c0) locks[r * TILES + c].unlock()
        }
    }

    private fun grow(b: IntArray, x0: Int, y0: Int, x1: Int, y1: Int) {
        if (x0 < b[0]) b[0] = max(0, x0)
        if (y0 < b[1]) b[1] = max(0, y0)
        if (x1 > b[2]) b[2] = min(n - 1, x1)
        if (y1 > b[3]) b[3] = min(n - 1, y1)
    }

    private fun resetBox(b: IntArray) {
        b[0] = n
        b[1] = n
        b[2] = -1
        b[3] = -1
    }

    companion object {
        /** The sheet is cut into 4 × 4 display tiles. */
        const val TILES = 4

        /** Pixels of the neighbouring tile copied round each tile. */
        const val GUTTER = 1

        /** The seal face: 36 mm square. */
        const val SEAL_MM = 36f

        /** Strokes stop this far from the paper edge. */
        const val EDGE_MM = 5f

        private const val BRISTLES = 24
        private const val SOLID_BELOW = 0.04f
        private const val BLEED_LIGHTER = 0.4f
        private const val BLEED_REDRAW_MM = 0.25f
        private const val DRY_STEPS = 6
        private const val SEAL_SEED = 7
        private val BRISTLE_O = FloatArray(BRISTLES) { (it + 0.5f) / BRISTLES - 0.5f }
        private val BRISTLE_T = Lcg(5).let { r -> FloatArray(BRISTLES) { r.next() } }
    }
}

/** Rice paper fibres and the vermilion 米字格 of the cell, drawn once per canvas. */
internal object PaperBase {
    fun paper(out: IntArray, n: Int, px: Float) {
        out.fill(InkModel.PAPER_RGB)
        val r = Lcg(11)
        val scale = px / 4f
        repeat((2600 * (n / (240f * px)) * (n / (240f * px))).toInt()) {
            val a0 = 0.04f + r.next() * 0.08f
            val wpx = (0.5f + r.next() * 0.8f) * scale
            val x = r.next() * n
            val y = r.next() * n
            val ang = r.next() * 6.283f
            val l = (4f + r.next() * 22f) * scale
            val steps = max(2, l.toInt())
            for (s in 0..steps) {
                val t = s / steps.toFloat()
                val bend = 0.5f * sin(t * 3.1416f)
                val ix = (x + cos(ang + bend * 0.5f) * l * t).toInt()
                val iy = (y + sin(ang + bend * 0.5f) * l * t).toInt()
                if (ix in 0 until n && iy in 0 until n) out[iy * n + ix] = Rgb.over(out[iy * n + ix], 0x96876E, a0 * min(1f, wpx))
            }
        }
        repeat((5000 * scale * scale).toInt()) {
            val a0 = r.next() * 0.25f
            val ix = (r.next() * n).toInt()
            val iy = (r.next() * n).toInt()
            if (ix in 0 until n && iy in 0 until n) out[iy * n + ix] = Rgb.over(out[iy * n + ix], 0xFFFFFF, a0)
        }
    }

    /** Solid frame 0.6 mm, dashed centre lines and diagonals 0.4 mm, of a cell [cellMm] wide starting [offMm] from the paper corner. */
    fun grid(out: IntArray, n: Int, px: Float, offMm: Float, cellMm: Float) {
        val a = offMm * px
        val b = (offMm + cellMm) * px
        val m = (a + b) / 2
        val mask = BooleanArray(n * n)
        val plain = out.copyOf()
        // into a mask first, so the crossing lines do not add up
        fun mark(x0: Float, y0: Float, x1: Float, y1: Float, wMm: Float, dash: Boolean) {
            val len = hypot(x1 - x0, y1 - y0)
            val cnt = (len / 0.5f).toInt()
            val r = wMm * px / 2
            for (s in 0..cnt) {
                val d = s * 0.5f
                if (dash && (d / px) % 5.5f > 3f) continue
                val t = d / len
                val x = x0 + (x1 - x0) * t
                val y = y0 + (y1 - y0) * t
                for (yy in max(0, floor(y - r).toInt())..min(n - 1, ceil(y + r).toInt())) {
                    for (xx in max(0, floor(x - r).toInt())..min(n - 1, ceil(x + r).toInt())) {
                        val dx = xx + 0.5f - x
                        val dy = yy + 0.5f - y
                        if (dx * dx + dy * dy <= r * r) mask[yy * n + xx] = true
                    }
                }
            }
        }
        mark(a, a, b, a, 0.6f, false)
        mark(b, a, b, b, 0.6f, false)
        mark(b, b, a, b, 0.6f, false)
        mark(a, b, a, a, 0.6f, false)
        mark(a, m, b, m, 0.4f, true)
        mark(m, a, m, b, 0.4f, true)
        mark(a, a, b, b, 0.4f, true)
        mark(b, a, a, b, 0.4f, true)
        for (i in mask.indices) if (mask[i]) out[i] = Rgb.over(plain[i], InkModel.SEAL_RGB, 0.55f)
    }
}
