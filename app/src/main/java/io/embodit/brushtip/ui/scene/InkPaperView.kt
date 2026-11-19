package io.embodit.brushtip.ui.scene

import android.graphics.Bitmap
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import io.embodit.brushtip.domain.Vec3
import io.embodit.brushtip.domain.ink.InkCanvas
import io.embodit.brushtip.platform.BtLog

/**
 * Shows an [InkCanvas] as the sheet of the demo mode (ink-brush design `brushModel.render`): 4 × 4 tile quads, one
 * 242² texture each, only the dirty tiles rebuilt, at most two per call and twelve batches a second.
 *
 * Placement: the tiles lie flat on the parent's local XZ plane, facing +Y, centred on the parent's origin and lifted
 * by `liftM`. Local +X is the writer's right (canvas +x, texture u), local +Z points **towards the writer** (canvas
 * +z, the bottom of the character); the far edge of the sheet is at −Z and is row 0 of the canvas. This is the
 * `LayerQuad` convention of the paper overlays (v = 1 on bitmap row 0 at min Z), so a parent turned by `paperRotation`
 * shows the character the right way up for the writer.
 *
 * Seams: every tile texture carries a 1 px gutter of its neighbours' pixels and the quad's UVs stop on the line
 * between gutter and tile, so both tiles filter the same two texels at a seam and the filter never reaches the
 * texture's own border. (SDK 6.1.9 has no sampler setting on a material: `MaterialTextureSampler` / clamp-to-edge
 * only exist from 6.2, so the wrap mode is the runtime's default; with the gutter it only matters from the third mip
 * level on, i.e. looking at the sheet from well over a metre.)
 *
 * Threads: [attach], [update], [setVisible], [markAllDirty], [dispose] on the scene's frame thread (the main thread
 * in this app). [update] itself only picks tiles; the copy out of the canvas, the bitmap and `TextureResource.create`
 * (which waits for the renderer) run on [TexWorker], and the material swap comes back with `TexWorker.onMain`. One
 * batch is in flight at a time, so a slow renderer slows the paper down instead of queueing uploads.
 */
internal class InkPaperView(private val canvas: InkCanvas, private val tint: Float = 0.93f) {
    private class Tile(val entity: Entity, val material: UnlitMaterial) {
        var texture: TextureResource? = null
    }

    private var root: Entity? = null
    private var mesh: MeshResource? = null
    private val tiles = ArrayList<Tile>()
    private var visible = true
    private var next = 0
    private var lastBatchAt = Double.NEGATIVE_INFINITY

    @Volatile private var inFlight = false

    @Volatile private var disposed = false

    // worker-thread only
    private val buffer = IntArray(canvas.tileStride * canvas.tileStride)

    /** Uploads finished so far and the slowest worker batch (ms): for the frame log. */
    var uploads = 0
        private set
    var worstBatchMs = 0f
        private set

    /** True once every tile has shown a texture at least once. */
    val ready: Boolean
        get() = tiles.isNotEmpty() && tiles.all { it.texture != null }

    /**
     * Builds the 16 quads under [parent]: a sheet of [paperSizeM] metres square (0.24 for the 240 mm canvas) in the
     * parent's XZ plane, [liftM] above it. Each tile stays hidden until its first texture arrives. Makes one mesh and
     * 16 materials at once: call it from a paced build step, not in a frame that already creates resources.
     */
    fun attach(parent: Entity, paperSizeM: Float, liftM: Float) {
        if (disposed || root != null) return
        val n = InkCanvas.TILES
        val edge = paperSizeM / n
        val holder = Entity()
        runCatching { holder.setName("inkPaper") }
        parent.addChild(holder)
        holder.setLocal(position = Vec3(0f, liftM, 0f))
        val quad = tileMesh(edge)
        runCatching { quad.toGlobal() }
        for (i in 0 until n * n) {
            val material = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(tint, tint, tint, 1f))
                runCatching { setApplyToneMapping(false) }
                setCullingMode(MaterialCullingMode.NONE)
            }
            runCatching { material.toGlobal() }
            val entity = ModelEntity(quad, material)
            runCatching { entity.setName("inkPaper:${i / n}:${i % n}") }
            holder.addChild(entity)
            // row 0 = the far edge (−Z), column 0 = the left (−X)
            entity.setLocal(position = Vec3((i % n + 0.5f - n / 2f) * edge, 0f, (i / n + 0.5f - n / 2f) * edge))
            entity.enabled = false
            tiles += Tile(entity, material)
        }
        mesh = quad
        root = holder
        holder.on(visible)
        canvas.markAllDirty()
        BtLog.i("FRAME inkPaper attached size=${BtLog.f("%.3f", paperSizeM)} lift=${BtLog.f("%.4f", liftM)} tile=${canvas.tileStride}px")
    }

    /**
     * Call every frame with a monotonic clock in seconds. Starts at most one batch of up to [TILES_PER_BATCH] dirty
     * tiles, not sooner than 1/12 s after the batch before and never while one is still on the worker.
     */
    fun update(nowSeconds: Double) {
        if (disposed || !visible || root == null || inFlight) return
        if (nowSeconds - lastBatchAt < MIN_PERIOD_S) return
        // round robin from the tile after the last one served, so a busy tile cannot starve the others
        val picks = ArrayList<Int>(TILES_PER_BATCH)
        for (k in 0 until canvas.tileCount) {
            val t = (next + k) % canvas.tileCount
            if (canvas.isDirty(t)) {
                picks += t
                if (picks.size == TILES_PER_BATCH) break
            }
        }
        if (picks.isEmpty()) return
        next = (picks.last() + 1) % canvas.tileCount
        lastBatchAt = nowSeconds
        inFlight = true
        TexWorker.run {
            val t0 = System.nanoTime()
            val made = ArrayList<Pair<Int, TextureResource?>>(picks.size)
            try {
                for (t in picks) {
                    if (disposed) break
                    made += t to makeTexture(t)
                }
            } finally {
                val ms = (System.nanoTime() - t0) / 1e6f
                TexWorker.onMain { apply(made, picks, ms) }
            }
        }
    }

    /** Every tile is uploaded again (after the view was hidden while the canvas changed, or a new sheet). */
    fun markAllDirty() = canvas.markAllDirty()

    /** Hides / shows the sheet; while hidden nothing is uploaded and the canvas keeps its dirty marks. */
    fun setVisible(visible: Boolean) {
        this.visible = visible
        root?.on(visible)
    }

    /** Destroys the entities and closes every texture, material and the mesh; a batch still on the worker is closed when it lands. */
    fun dispose() {
        if (disposed) return
        disposed = true
        runCatching { root?.destroy(true) }
        root = null
        for (t in tiles) {
            t.texture?.let { runCatching { it.close() } }
            t.texture = null
            runCatching { t.material.close() }
        }
        tiles.clear()
        mesh?.let { runCatching { it.close() } }
        mesh = null
    }

    private fun makeTexture(t: Int): TextureResource? {
        canvas.copyTile(t, buffer)
        val s = canvas.tileStride
        val bitmap = Bitmap.createBitmap(buffer, s, s, Bitmap.Config.ARGB_8888)
        val tex = runCatching { TextureResource.create(bitmap) }.onFailure { BtLog.e("FRAME inkPaper texture failed: $it", it) }.getOrNull()
        bitmap.recycle()
        tex?.let { runCatching { it.toGlobal() } }
        return tex
    }

    private fun apply(made: List<Pair<Int, TextureResource?>>, picks: List<Int>, workerMs: Float) {
        inFlight = false
        if (disposed) {
            made.forEach { (_, tex) -> tex?.let { runCatching { it.close() } } }
            return
        }
        // a tile that was picked but got no texture (failure, or the batch was cut short) stays to be done
        val done = made.filter { it.second != null }.map { it.first }.toSet()
        picks.filterNot { it in done }.forEach { canvas.markDirty(it) }
        for ((t, tex) in made) {
            if (tex == null) continue
            val tile = tiles.getOrNull(t)
            if (tile == null) {
                runCatching { tex.close() }
                continue
            }
            tile.material.setBaseColorTexture(tex)
            val old = tile.texture
            tile.texture = tex
            old?.let { runCatching { it.close() } }
            tile.entity.on(true)
            uploads++
        }
        if (workerMs > worstBatchMs) {
            worstBatchMs = workerMs
            BtLog.i("FRAME inkPaper batch tiles=${made.size} worker=${BtLog.f("%.1f", workerMs)}ms uploads=$uploads")
        }
    }

    /**
     * One tile quad of [edge] metres in the XZ plane facing +Y. u runs with +X, v = 1 − row, so bitmap row 0 is at −Z;
     * the UVs leave out the gutter texel on every side.
     */
    private fun tileMesh(edge: Float): MeshResource {
        val h = edge / 2
        val g = InkCanvas.GUTTER.toFloat() / canvas.tileStride
        val positions = listOf(Vector3(-h, 0f, -h), Vector3(h, 0f, -h), Vector3(h, 0f, h), Vector3(-h, 0f, h))
        val uv = listOf(Vector2(g, 1f - g), Vector2(1f - g, 1f - g), Vector2(1f - g, g), Vector2(g, g))
        val up = Vector3(0f, 1f, 0f)
        val model = MeshModel(positions = positions, triangleIndices = listOf(0, 2, 1, 0, 3, 2), normals = List(4) { up }, uv0 = uv)
        return MeshResource.createWithMeshModel(model = model, bounds = BoundingBox(center = Vector3(0f, 0f, 0f), halfExtent = Vector3(h, 0.001f, h)), name = "inkPaperTile")
    }

    companion object {
        /** Design: dirty tiles at most 12 Hz; N1 spike: two tiles a frame stay under 3 ms. */
        const val MIN_PERIOD_S = 1.0 / 12.0
        const val TILES_PER_BATCH = 2
    }
}
