package io.embodit.brushtip.domain

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/*
 * The real sheet on the desk (design `spatialLayout.paper`), ported from the design's reference repo (its Paper.kt /
 * Surfaces.kt): the drop / four-corner alignment, the rigid fit, the re-align snap, the thumbstick turn and the desk
 * filter. Paper coordinates are millimetres, origin at the sheet centre, x to the user's right, y away from the user.
 */

/** Heading of a floor direction: atan2(x, z) (the reference repo's convention, used by [PaperPose]). */
fun yawOf(d: P2): Float = atan2(d.x, d.z)

/** Wraps an angle into (-PI, PI]. */
fun wrapAngle(a: Float): Float {
    var v = a
    val twoPi = (2 * Math.PI).toFloat()
    while (v > Math.PI) v -= twoPi
    while (v <= -Math.PI) v += twoPi
    return v
}

/** Smallest absolute difference of two headings (radians). */
fun angleBetween(a: Float, b: Float): Float = abs(wrapAngle(a - b))

/** A point on the paper in millimetres. */
data class Mm(val x: Float, val y: Float)

/** Where a sheet lies: [center] in Stage metres on the desk plane, [yaw] = heading of the sheet's "away" edge. */
data class PaperPose(val center: Vec3, val yaw: Float) {
    val away: P2
        get() = P2(sin(yaw), cos(yaw))

    val right: P2
        get() = P2(-cos(yaw), sin(yaw))

    fun toWorld(p: Mm, liftM: Float = 0f): Vec3 {
        val a = away
        val r = right
        return Vec3(center.x + r.x * p.x / 1000f + a.x * p.y / 1000f, center.y + liftM, center.z + r.z * p.x / 1000f + a.z * p.y / 1000f)
    }

    fun toPaper(w: P2): Mm {
        val d = w - P2(center.x, center.z)
        return Mm(d.dot(right) * 1000f, d.dot(away) * 1000f)
    }

    fun turned(dYaw: Float) = copy(yaw = wrapAngle(yaw + dYaw))
}

/** Sheet presets of the drop step (design S03 chips). */
enum class SheetPreset(val w: Float, val h: Float) {
    A4(210f, 297f),
    XUAN28(280f, 280f),
    XUAN34(340f, 340f),
    CUSTOM(210f, 297f);

    /** ① near left, ② near right, ③ far right, ④ far left. */
    val corners: List<Mm>
        get() = cornersOf(w, h)

    companion object {
        fun cornersOf(w: Float, h: Float) = listOf(Mm(-w / 2, -h / 2), Mm(w / 2, -h / 2), Mm(w / 2, h / 2), Mm(-w / 2, h / 2))
    }
}

/** The aligned sheet: pose, size (mm) and the height tweak (design S04 "线浮在纸上？▲▼", ±6 mm). */
data class PaperFrame(val pose: PaperPose, val widthMm: Float, val heightMm: Float, val liftMm: Float = 0f, val virtual: Boolean = false) {
    fun toWorld(p: Mm, upMm: Float = 0f): Vec3 = pose.toWorld(p, (liftMm + upMm) / 1000f)

    val corners: List<Mm>
        get() = SheetPreset.cornersOf(widthMm, heightMm)

    companion object {
        const val LIFT_MAX_MM = 6f
    }
}

/** The four dragged corner points (Stage floor coordinates on the desk plane) and which of them were moved. */
data class CornerDraft(val points: List<P2>, val y: Float, val moved: List<Boolean>) {
    init {
        require(points.size == 4 && moved.size == 4)
    }

    fun with(i: Int, p: P2) = copy(points = points.toMutableList().also { it[i] = p }, moved = moved.toMutableList().also { it[i] = true })

    /** Every point turned by [dYaw] about the centroid. */
    fun turned(dYaw: Float): CornerDraft {
        val c = centroid
        val cs = cos(dYaw)
        val sn = sin(dYaw)
        return copy(points = points.map { p -> val d = p - c; P2(c.x + d.x * cs + d.z * sn, c.z - d.x * sn + d.z * cs) })
    }

    fun shifted(d: P2): CornerDraft = copy(points = points.map { it + d })

    val centroid: P2
        get() = P2(points.sumOf { it.x.toDouble() }.toFloat() / 4f, points.sumOf { it.z.toDouble() }.toFloat() / 4f)

    /** The first corner not moved yet (the one the hint names), or null when all four were placed. */
    val nextCorner: Int?
        get() = moved.indexOfFirst { !it }.takeIf { it >= 0 }

    companion object {
        fun of(pose: PaperPose, w: Float, h: Float): CornerDraft = CornerDraft(SheetPreset.cornersOf(w, h).map { P2.of(pose.toWorld(it)) }, pose.center.y, List(4) { false })
    }
}

/**
 * Fit of the draft to a sheet: a preset size is fitted rigidly (2D Procrustes, translation + rotation), a custom size
 * takes the rectangle of the four points ([fitAnySize]). Always succeeds ("对好了" is always pressable, design S04).
 */
object PaperFit {
    fun fitRigid(draft: CornerDraft, w: Float, h: Float): PaperPose {
        val c = draft.centroid
        val t = SheetPreset.cornersOf(w, h)
        var a = 0.0
        var b = 0.0
        for (i in 0 until 4) {
            val d = draft.points[i] - c
            val u = t[i].x / 1000.0
            val v = t[i].y / 1000.0
            a += d.z * v - d.x * u
            b += d.x * v + d.z * u
        }
        return PaperPose(Vec3(c.x, draft.y, c.z), atan2(b, a).toFloat())
    }

    /** Residual per corner (mm) of a rigid fit. */
    fun residualsMm(draft: CornerDraft, pose: PaperPose, w: Float, h: Float): List<Float> {
        val t = SheetPreset.cornersOf(w, h)
        return (0 until 4).map { i -> val p = P2.of(pose.toWorld(t[i])); hypot((p.x - draft.points[i].x).toDouble(), (p.z - draft.points[i].z).toDouble()).toFloat() * 1000f }
    }

    /** Rectangle of four points in corner order ① near left … ④ far left: sides from the averaged opposite edges. */
    fun fitAnySize(draft: CornerDraft): Triple<PaperPose, Float, Float> {
        val p = draft.points
        val c = draft.centroid
        val widthDir = ((p[1] - p[0]) + (p[2] - p[3])) * 0.5f
        val awayDir = ((p[3] - p[0]) + (p[2] - p[1])) * 0.5f
        val w = widthDir.length * 1000f
        val h = awayDir.length * 1000f
        val away = if (awayDir.length < 1e-4f) P2(0f, -1f) else awayDir.normalized()
        return Triple(PaperPose(c.at(draft.y), yawOf(away)), w.coerceAtLeast(MIN_SIDE_MM), h.coerceAtLeast(MIN_SIDE_MM))
    }

    fun fit(draft: CornerDraft, preset: SheetPreset, liftMm: Float): PaperFrame =
        if (preset == SheetPreset.CUSTOM) {
            val (pose, w, h) = fitAnySize(draft)
            PaperFrame(pose, w, h, liftMm)
        } else PaperFrame(fitRigid(draft, preset.w, preset.h), preset.w, preset.h, liftMm)

    const val MIN_SIDE_MM = 60f
}

/** Snap of a re-aligned frame onto the previous one within 15 mm / 5 deg (design S19, reference repo FrameSnap). */
object FrameSnap {
    const val SNAP_M = 0.015f
    const val SNAP_DEG = 5f

    fun snap(pose: PaperPose, target: PaperPose?): PaperPose? {
        val t = target ?: return null
        val d = hypot((pose.center.x - t.center.x).toDouble(), (pose.center.z - t.center.z).toDouble())
        if (d > SNAP_M) return null
        var dy = angleBetween(pose.yaw, t.yaw)
        val flipped = angleBetween(pose.yaw, t.yaw + PI.toFloat())
        if (flipped < dy) dy = flipped
        if (Math.toDegrees(dy.toDouble()) > SNAP_DEG) return null
        return t.copy(center = Vec3(t.center.x, pose.center.y, t.center.z))
    }
}

/** Thumbstick X -> turn rate (deg/s): 0.15 dead zone, square curve, 45 deg/s at full tilt. */
object Stick {
    const val DEAD = 0.15f
    const val MAX_DEG_S = 45f

    fun rateDeg(x: Float): Float {
        val a = abs(x)
        if (a < DEAD) return 0f
        val k = (a - DEAD) / (1f - DEAD)
        return MAX_DEG_S * k * k * if (x < 0) -1f else 1f
    }
}

/** The nearest plane hit along a ray (analytic, no colliders on planes: D24). */
fun raycast(planes: Collection<PlaneSurface>, origin: Vec3, dir: Vec3, maxM: Float = 8f): SurfaceHit? {
    var best: SurfaceHit? = null
    for (p in planes) {
        val h = p.hit(origin, dir, maxM) ?: continue
        if (best == null || h.distance < best.distance) best = h
    }
    return best
}

/**
 * Which planes count as a desk (design `container.mrCapabilities`): horizontal (|n.y| > 0.95), 0.45 - 1.15 m above
 * the floor; TABLE first, CABINET / UNKNOWN horizontal planes too. Without a floor: 0.25 - 1.0 m below the eyes.
 */
object Desks {
    const val MIN_NY = 0.95f
    const val MIN_ABOVE_FLOOR_M = 0.45f
    const val MAX_ABOVE_FLOOR_M = 1.15f
    const val MIN_AREA_M2 = 0.06f
    private val ACCEPTED = setOf("TABLE", "CABINET", "UNKNOWN", "DESK", "COUCH", "BED")

    fun floorY(planes: Collection<PlaneSurface>): Float? {
        val floors = planes.filter { it.semantic == "FLOOR" && abs(it.normal.y) > MIN_NY }
        return floors.maxByOrNull { it.area }?.centroid?.y
    }

    fun desks(planes: Collection<PlaneSurface>, headY: Float?): List<PlaneSurface> {
        val floor = floorY(planes)
        return planes
            .filter { p ->
                if (abs(p.normal.y) <= MIN_NY || p.area < MIN_AREA_M2) return@filter false
                if (p.semantic !in ACCEPTED) return@filter false
                val y = p.centroid.y
                when {
                    floor != null -> y - floor in MIN_ABOVE_FLOOR_M..MAX_ABOVE_FLOOR_M
                    headY != null -> headY - y in 0.25f..1.0f
                    else -> true
                }
            }
            .sortedWith(compareBy<PlaneSurface> { if (it.semantic == "TABLE") 0 else 1 }.thenByDescending { it.area })
    }
}

enum class Hand { RIGHT, LEFT }

/** One grid cell on the sheet: [row] 0 = farthest row, [col] 0 = leftmost; [center] in paper mm. */
data class Cell(val row: Int, val col: Int, val center: Mm)

/**
 * The 米字格 grid (design `spatialLayout.cells`): square cells of [cellMm], 12 mm margins, the array centred. The demo
 * cell is the far row's corner on the non-writing side; practice cells follow reading order from the demo cell
 * towards the writing hand (mirrored for the left hand), skipping the demo cell.
 */
data class CellGrid(val cellMm: Float, val cols: Int, val rows: Int, val hand: Hand, val shrunk: Boolean) {
    fun cell(row: Int, col: Int): Cell {
        val x = (col - (cols - 1) / 2f) * cellMm
        val y = ((rows - 1) / 2f - row) * cellMm
        return Cell(row, col, Mm(x, y))
    }

    val demo: Cell
        get() = cell(0, if (hand == Hand.RIGHT) 0 else cols - 1)

    /** Practice cells in the order they are used. */
    val practice: List<Cell>
        get() {
            val out = ArrayList<Cell>()
            for (r in 0 until rows) {
                val order = if (hand == Hand.RIGHT) (0 until cols) else (cols - 1 downTo 0)
                for (c in order) if (!(r == 0 && c == demo.col)) out += cell(r, c)
            }
            return out
        }

    val all: List<Cell>
        get() = (0 until rows).flatMap { r -> (0 until cols).map { c -> cell(r, c) } }

    companion object {
        const val MARGIN_MM = 12f
        const val MIN_CELL_MM = 50f
        const val MAX_CELL_MM = 120f
        const val DEFAULT_CELL_MM = 80f

        /** Lays out cells of [wantMm]; when fewer than two fit, shrinks the cell (down to 50 mm) so two do. */
        fun layout(widthMm: Float, heightMm: Float, wantMm: Float, hand: Hand): CellGrid {
            val w = widthMm - 2 * MARGIN_MM
            val h = heightMm - 2 * MARGIN_MM
            fun fit(c: Float) = floor(w / c).toInt().coerceAtLeast(0) to floor(h / c).toInt().coerceAtLeast(0)
            var cell = wantMm.coerceIn(MIN_CELL_MM, MAX_CELL_MM)
            var (cols, rows) = fit(cell)
            var shrunk = false
            if (cols * rows < 2) {
                // two side by side, or two stacked: the larger of the two fits
                val two = maxOf(minOf(w / 2f, h), minOf(w, h / 2f))
                cell = two.coerceAtMost(cell).coerceAtLeast(MIN_CELL_MM)
                val f = fit(cell)
                cols = f.first
                rows = f.second
                shrunk = true
            }
            return CellGrid(cell, cols.coerceAtLeast(1), rows.coerceAtLeast(1), hand, shrunk)
        }
    }
}

/**
 * The practice cell pointer against the sheet it points into (QA #2 q2-3: a 3 x 3 virtual desk practised to cell 7,
 * then an A4 sheet of 5 practice cells read "7 / 5" and the first character already said the sheet was full).
 */
object PracticeCell {
    /** The pointer is only valid on this grid when it falls inside it; otherwise the sheet changed under it: cell 1. */
    fun fit(index: Int, cells: Int): Int = if (cells <= 0 || index !in 0 until cells) 0 else index

    /**
     * After [对好了]: a new sheet (first alignment, [我有真纸], a different size or the virtual paper swapped for a real
     * one) starts at cell 1; re-aligning the same sheet keeps the place, clamped to the grid.
     */
    fun afterAlign(index: Int, cells: Int, previous: PaperFrame?, next: PaperFrame, realign: Boolean): Int {
        val same = realign && previous != null && !previous.virtual &&
            kotlin.math.abs(previous.widthMm - next.widthMm) < 2f && kotlin.math.abs(previous.heightMm - next.heightMm) < 2f
        return if (same) fit(index, cells) else 0
    }

    /** "N / M" with N always within 1..M. */
    fun reading(index: Int, cells: Int): Pair<Int, Int> = (fit(index, cells) + 1) to cells.coerceAtLeast(1)
}
