package io.embodit.brushtip.ui.scene

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.Material
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector3
import io.embodit.brushtip.domain.CellGrid
import io.embodit.brushtip.domain.InkLayer
import io.embodit.brushtip.domain.PaperFrame
import io.embodit.brushtip.domain.Quat4
import io.embodit.brushtip.domain.StrokePath
import io.embodit.brushtip.domain.Vec3
import io.embodit.brushtip.platform.BtLog
import io.embodit.brushtip.ui.theme.BtColors
import kotlin.math.max
import kotlin.math.min

/** The rotation of a paper frame's millimetre space: x = the sheet's right, y = up, z = towards the writer. */
internal fun paperRotation(f: PaperFrame): Quat4 {
    val r = f.pose.right
    val a = f.pose.away
    return Quat4.fromBasis(Vec3(r.x, 0f, r.z), Vec3.UP, Vec3(-a.x, 0f, -a.z))
}

/** One background thread for the overlay bitmaps and their textures (factory feedback: TextureResource.create blocks). */
internal object TexWorker {
    private val exec = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "bt-textures").apply { isDaemon = true } }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun run(task: () -> Unit) = exec.execute { runCatching(task).onFailure { BtLog.e("TEX task failed: $it", it) } }

    fun onMain(f: () -> Unit) = main.post(f)
}

/**
 * A bitmap on a flat quad lying on the paper (grid, outline, ink, imported page): a unit square scaled to [w] x [h] mm in
 * its parent's millimetre space. The bitmap is painted and its texture created on [TexWorker] (TextureResource.create
 * waits for the render thread: on the 1-2 fps emulator a few on the main thread mean an ANR, factory feedback
 * 2026-11-11); only the material swap happens on the main thread. A newer key supersedes a pending one.
 */
internal class PaperQuad(parent: Entity, meshes: BtMeshes, private val materials: BtMaterials, @Suppress("UNUSED_PARAMETER") queue: WorkQueue, name: String) {
    private val material: UnlitMaterial = materials.textured()
    private val part = Part(parent, meshes.square, material, name)
    private var texture: TextureResource? = null
    private var key: Any? = null
    @Volatile private var wanted: Any? = null
    private var destroyed = false
    var ready = false
        private set

    init {
        part.show(false)
    }

    fun content(key: Any, paint: () -> Bitmap?) {
        if (key == this.key) return
        this.key = key
        wanted = key
        TexWorker.run {
            if (wanted != key) return@run
            val bitmap = paint() ?: return@run
            val tex = runCatching { TextureResource.create(bitmap) }.onFailure { BtLog.e("FRAME overlay texture failed: $it", it) }.getOrNull()
            bitmap.recycle()
            TexWorker.onMain {
                if (destroyed || wanted != key || tex == null) {
                    tex?.let { runCatching { it.close() } }
                    return@onMain
                }
                val old = texture
                material.setBaseColorTexture(tex)
                texture = tex
                ready = true
                old?.let { runCatching { it.close() } }
            }
        }
    }

    fun place(center: Vec3, w: Float, h: Float) {
        part.place(center, Vec3(w, 1f, h))
        if (!ready) part.show(false)
    }

    fun opacity(o: Float) = material.setOpacity(o)

    fun show(v: Boolean) = part.show(v && ready)

    fun destroy() {
        destroyed = true
        wanted = null
        part.destroy()
        texture?.let { runCatching { it.close() } }
        texture = null
        materials.release(material)
    }
}

/** Bitmaps for the paper overlays. Bitmap row 0 is the far side, column 0 the left (LayerQuad mapping). */
internal object Overlays {
    private const val CELL_PX = 512

    /** The whole sheet: frame line, every cell's 米字格, corner marks (朱砂 demo cell, 琥珀 practice cell). */
    fun grid(f: PaperFrame, g: CellGrid?, practice: Int?, showPractice: Boolean, showGrid: Boolean): Bitmap {
        val k = min(4f, 1400f / max(f.widthMm, f.heightMm))
        val w = (f.widthMm * k).toInt().coerceAtLeast(8)
        val h = (f.heightMm * k).toInt().coerceAtLeast(8)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        fun px(x: Float) = (x + f.widthMm / 2) * k
        fun py(y: Float) = (f.heightMm / 2 - y) * k
        val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * k; color = withAlpha(BtColors.GridLine.argb(), 0.45f) }
        c.drawRect(k * 0.5f, k * 0.5f, w - k * 0.5f, h - k * 0.5f, frame)
        if (g == null) return bmp
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * k; color = withAlpha(BtColors.GridLine.argb(), 0.6f) }
        val dash = Paint(line).apply { strokeWidth = 0.8f * k; pathEffect = DashPathEffect(floatArrayOf(3f * k, 2.5f * k), 0f) }
        for (cell in g.all) {
            val cx = cell.center.x
            val cy = cell.center.y
            val half = g.cellMm / 2
            val l = px(cx - half)
            val r = px(cx + half)
            val t = py(cy + half)
            val b = py(cy - half)
            if (showGrid) {
                c.drawRect(l, t, r, b, line)
                c.drawLine(l, t, r, b, dash)
                c.drawLine(r, t, l, b, dash)
                c.drawLine((l + r) / 2, t, (l + r) / 2, b, dash)
                c.drawLine(l, (t + b) / 2, r, (t + b) / 2, dash)
            }
        }
        fun marks(cx: Float, cy: Float, color: Int) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f * k; this.color = color; strokeCap = Paint.Cap.SQUARE }
            val half = g.cellMm / 2
            val m = 6f
            for ((sx, sy) in listOf(-1 to 1, 1 to 1, 1 to -1, -1 to -1)) {
                val x = px(cx + sx * half)
                val y = py(cy + sy * half)
                c.drawLine(x, y, x - sx * m * k, y, p)
                c.drawLine(x, y, x, y + sy * m * k, p)
            }
        }
        marks(g.demo.center.x, g.demo.center.y, BtColors.Accent.argb())
        if (showPractice && practice != null) g.practice.getOrNull(practice)?.let { marks(it.center.x, it.center.y, BtColors.Warning.argb()) }
        return bmp
    }

    /** One cell: the outlines of [paths] (cell mm). Strokes < [current] at [before] alpha, [current] at [now], later ones hidden. */
    fun outline(paths: List<StrokePath>, cellMm: Float, current: Int, before: Float, now: Float, after: Float = 0f): Bitmap {
        val bmp = Bitmap.createBitmap(CELL_PX, CELL_PX, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val k = CELL_PX / cellMm
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        paths.forEachIndexed { i, sp ->
            val a = if (i < current) before else if (i == current) now else after
            if (a <= 0f) return@forEachIndexed
            p.color = android.graphics.Color.argb((a * 255).toInt(), 0, 0, 0)
            c.drawPath(path(sp, k, cellMm), p)
        }
        return bmp
    }

    /** One cell: the finished strokes filled with ink (the PoC fills the outline when a stroke ends). */
    fun ink(paths: List<StrokePath>, cellMm: Float, done: BooleanArray): Bitmap {
        val bmp = Bitmap.createBitmap(CELL_PX, CELL_PX, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val k = CELL_PX / cellMm
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = withAlpha(BtColors.Ink.argb(), 0.92f) }
        paths.forEachIndexed { i, sp -> if (done.getOrElse(i) { false }) c.drawPath(path(sp, k, cellMm), p) }
        return bmp
    }

    /** The imported copybook page over the whole sheet at 40 %, scaled to the sheet width x [scale] (design S12). */
    fun imported(context: Context, f: PaperFrame, uri: String?, sample: Boolean, scale: Float): Bitmap? {
        val k = min(3f, 1200f / max(f.widthMm, f.heightMm))
        val w = (f.widthMm * k).toInt()
        val h = (f.heightMm * k).toInt()
        val src = if (sample || uri == null) sampleSheet() else runCatching {
            context.contentResolver.openInputStream(Uri.parse(uri))?.use { s ->
                val o = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeStream(s, null, o)
            }
        }.onFailure { BtLog.w("IMPORT decode failed: $it") }.getOrNull() ?: return null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val dw = w * scale
        val dh = dw * src.height / src.width
        val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (0.4f * 255).toInt() }
        c.drawBitmap(src, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), p)
        src.recycle()
        return bmp
    }

    /** Debug `import`: a stand-in copybook page (grid of the lesson strokes drawn as plain bars). */
    private fun sampleSheet(): Bitmap {
        val bmp = Bitmap.createBitmap(420, 594, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(android.graphics.Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(200, 40, 30); style = Paint.Style.STROKE; strokeWidth = 3f }
        for (r in 0 until 3) for (col in 0 until 2) c.drawRect(30f + col * 190, 40f + r * 180, 200f + col * 190, 210f + r * 180, p)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK; strokeWidth = 14f; strokeCap = Paint.Cap.ROUND }
        c.drawLine(60f, 125f, 170f, 120f, ink)
        c.drawLine(305f, 60f, 305f, 190f, ink)
        c.drawLine(115f, 240f, 70f, 370f, ink)
        c.drawLine(115f, 240f, 175f, 370f, ink)
        return bmp
    }

    private fun path(sp: StrokePath, k: Float, cellMm: Float): Path {
        val path = Path()
        path.fillType = Path.FillType.WINDING
        val half = cellMm / 2
        for (poly in sp.polys) {
            poly.forEachIndexed { i, q ->
                // cell mm: x right, z towards the writer -> bitmap x right, y down (row 0 = far side)
                val x = (q.x.toFloat() + half) * k
                val y = (q.y.toFloat() + half) * k
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
        }
        return path
    }

    private fun withAlpha(argb: Int, a: Float): Int = (argb and 0x00FFFFFF) or ((a * 255).toInt() shl 24)

    private fun androidx.compose.ui.graphics.Color.argb(): Int = android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())
}

/**
 * The live stroke's ink in the demo cell (design `inkOnPaper`; N3 fallback "带状网格代替贴图"): a ribbon along the
 * stroke path, as wide at each 0.5 mm as the widest stamp laid there ([InkLayer]), never wider than the outline. Rebuilt
 * only when the ink changed; the finished stroke goes into the ink bitmap and the ribbon is hidden.
 */
internal class InkRibbon(parent: Entity, private val shared: SharedResources, material: Material) {
    private val mesh: MeshResource = shared.keep(MeshResource.createWithMeshModel(empty(), BoundingBox(Vector3(0f, 0f, 0f), Vector3(60f, 1f, 60f)), "ink:ribbon"))
    private val entity: Entity = ModelEntity(mesh, material)
    private var shownVersion = -1
    private var on = true

    init {
        runCatching { entity.setName("ink:ribbon") }
        parent.addChild(entity)
        show(false)
    }

    private fun empty() = MeshModel(positions = listOf(Vector3(0f, 0f, 0f), Vector3(0.01f, 0f, 0f), Vector3(0f, 0f, 0.01f)), triangleIndices = listOf(0, 1, 2), normals = List(3) { Vector3(0f, 1f, 0f) })

    /** [y] = mm above the sheet. */
    fun update(path: StrokePath?, widths: DoubleArray?, version: Int, y: Float) {
        if (path == null || widths == null) {
            show(false)
            return
        }
        if (version == shownVersion) return
        shownVersion = version
        val pos = ArrayList<Vector3>()
        val idx = ArrayList<Int>()
        val stride = 2
        var prevOk = false
        var i = 0
        while (i < widths.size) {
            val w = widths[i]
            val ok = w > 0.05
            if (ok) {
                val p = path.pts[i]
                val t = StrokePath.tan(path.pts, i)
                val nx = -t.y
                val nz = t.x
                val h = w / 2
                val base = pos.size
                pos += Vector3((p.x + nx * h).toFloat(), y, (p.y + nz * h).toFloat())
                pos += Vector3((p.x - nx * h).toFloat(), y, (p.y - nz * h).toFloat())
                if (prevOk) idx += listOf(base - 2, base - 1, base, base - 1, base + 1, base)
            }
            prevOk = ok
            i += stride
        }
        if (idx.isEmpty()) {
            show(false)
            return
        }
        runCatching { mesh.replaceWithMeshModel(MeshModel(positions = pos, triangleIndices = idx, normals = List(pos.size) { Vector3(0f, 1f, 0f) }), BoundingBox(Vector3(0f, y, 0f), Vector3(60f, 1f, 60f))) }
            .onFailure { BtLog.w("INK ribbon update failed: $it") }
        show(true)
    }

    fun show(v: Boolean) {
        if (v != on) {
            entity.enabled = v
            on = v
        }
        if (!v) shownVersion = -1
    }

    fun destroy() {
        runCatching { entity.destroy(true) }
        shared.drop(mesh)
    }
}

/** One draggable corner handle (design S04: 14 mm ring + cross look, 30 mm sphere collider) in Stage metres. */
internal class CornerHandle(parent: Entity, meshes: BtMeshes, private val materials: BtMaterials, val index: Int) {
    val entity = Entity()
    private val ring = Part(entity, meshes.ring, materials.cornerTodo, "corner:$index:ring")
    private val dot = Part(entity, meshes.disc, materials.cornerTodo, "corner:$index:dot")

    init {
        runCatching { entity.setName("corner:$index") }
        parent.addChild(entity)
        // gate:allow geometry invisible 30 mm sphere collider of the corner handle (design S04), no mesh
        entity.components.set(sphereCollision(0.03f))
        entity.components.set(InteractableComponent())
        ring.place(Vec3(0f, 0.001f, 0f), Vec3(0.028f, 1f, 0.028f))
        dot.place(Vec3(0f, 0.0012f, 0f), Vec3(0.005f, 1f, 0.005f))
        entity.enabled = false
    }

    fun owns(e: Entity?): Boolean = runCatching { e?.getName() }.getOrNull()?.startsWith("corner:$index") == true

    fun place(p: Vec3, state: Int, pulse: Float) {
        entity.setLocal(position = p)
        val m = when (state) { 2 -> materials.cornerOk; 1 -> materials.cornerNow; else -> materials.cornerTodo }
        ring.material(m)
        dot.material(m)
        val s = if (state == 1) 0.028f * (1f + 0.15f * pulse) else 0.028f
        ring.place(Vec3(0f, 0.001f, 0f), Vec3(s, 1f, s))
        entity.on(true)
    }

    fun hide() = entity.on(false)

    fun destroy() = runCatching { entity.destroy(true) }
}

/** The virtual desk (design `virtualDesk.what`): a 0.70 x 0.50 x 0.02 m light-wood slab with a dark edge line. */
internal class DeskView(parent: Entity, meshes: BtMeshes, materials: BtMaterials) {
    val root = Entity()
    // gate:allow geometry the design's virtual desk is a plain slab (design `assets.procedural` "盒子 + 平面"), not a prop
    private val slab = Part(root, meshes.cube, materials.deskTop, "desk:slab")
    private val edges = LinePool(root, meshes.band, materials.deskEdge, "desk:edge")

    init {
        runCatching { root.setName("virtualDesk") }
        parent.addChild(root)
        slab.place(Vec3(0f, -0.01f, 0f), Vec3(0.70f, 0.02f, 0.50f))
        edges.begin()
        val c = listOf(Vec3(-0.35f, 0.0005f, -0.25f), Vec3(0.35f, 0.0005f, -0.25f), Vec3(0.35f, 0.0005f, 0.25f), Vec3(-0.35f, 0.0005f, 0.25f))
        for (i in 0 until 4) edges.draw(c[i], c[(i + 1) % 4], 0.002f, Vec3.UP)
        edges.end()
        root.enabled = false
    }

    fun place(top: Vec3, rotation: Quat4) {
        root.setLocal(position = top, rotation = rotation)
        root.on(true)
    }

    fun hide() = root.on(false)

    fun destroy() = runCatching { root.destroy(true) }
}

/** The invisible catch-all collider shell for a pinch on the desk (S03 drop, S04 corner): only while aligning. */
internal class TapCatcher(root: Entity) {
    private val shell = Entity()
    private var on = false

    init {
        runCatching { shell.setName("tapCatcher") }
        root.addChild(shell)
        val h = 9f
        val t = 0.2f
        val slabs = listOf(
            Vec3(h, 0f, 0f) to Vec3(t, 2 * h, 2 * h), Vec3(-h, 0f, 0f) to Vec3(t, 2 * h, 2 * h),
            Vec3(0f, 0f, h) to Vec3(2 * h, 2 * h, t), Vec3(0f, 0f, -h) to Vec3(2 * h, 2 * h, t),
            Vec3(0f, h, 0f) to Vec3(2 * h, t, 2 * h), Vec3(0f, -h, 0f) to Vec3(2 * h, t, 2 * h),
        )
        for ((i, s) in slabs.withIndex()) {
            val slab = Entity()
            runCatching { slab.setName("tapCatcher:$i") }
            // gate:allow geometry invisible catch-all collider shell (no mesh), active only while aligning
            slab.components.set(boxCollision(s.second))
            slab.components.set(InteractableComponent())
            shell.addChild(slab)
            slab.setLocal(position = s.first)
        }
        shell.enabled = false
    }

    fun set(active: Boolean, center: Vec3) {
        if (active) shell.setLocal(position = center)
        if (active != on) {
            on = active
            shell.enabled = active
        }
    }

    fun destroy() {
        runCatching { shell.destroy(true) }
    }
}
