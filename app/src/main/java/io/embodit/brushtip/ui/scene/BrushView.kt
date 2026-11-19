package io.embodit.brushtip.ui.scene

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import io.embodit.brushtip.domain.BrushDriver
import io.embodit.brushtip.domain.BrushTip
import io.embodit.brushtip.domain.Quat4
import io.embodit.brushtip.domain.Vec3
import io.embodit.brushtip.platform.BtLog
import io.embodit.brushtip.ui.theme.BtColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Procedural meshes of the brush (design `assets.brush`: modelled, not a primitive; 24 sides, smooth normals). */
internal object BrushMeshes {
    /** A tube along +Y from 0 to [len], radius [r0] at the bottom, [r1] at the top; UV u around, v along. */
    fun tube(name: String, r0: Float, r1: Float, len: Float, seg: Int = 24, rings: Int = 2): MeshResource {
        val pos = ArrayList<Vector3>()
        val nor = ArrayList<Vector3>()
        val uv = ArrayList<Vector2>()
        val idx = ArrayList<Int>()
        val slope = (r0 - r1) / len
        for (j in 0..rings) {
            val t = j.toFloat() / rings
            val r = r0 + (r1 - r0) * t
            for (k in 0..seg) {
                val a = 2 * PI * k / seg
                val c = cos(a).toFloat()
                val s = sin(a).toFloat()
                pos += Vector3(c * r, len * t, s * r)
                val n = Vec3(c, slope, s).normalized()
                nor += Vector3(n.x, n.y, n.z)
                uv += Vector2(k.toFloat() / seg, t)
            }
        }
        val w = seg + 1
        for (j in 0 until rings) for (k in 0 until seg) {
            val a = j * w + k
            val b = a + 1
            val c = a + w
            val d = c + 1
            idx += listOf(a, c, b, b, c, d)
        }
        val r = maxOf(r0, r1)
        return MeshResource.createWithMeshModel(MeshModel(positions = pos, triangleIndices = idx, normals = nor, uv0 = uv), BoundingBox(Vector3(0f, len / 2, 0f), Vector3(r, len / 2, r)), name)
    }

    /** A dome (half sphere, +Y up) of radius [r] at the origin. */
    fun dome(name: String, r: Float, seg: Int = 24, rings: Int = 8): MeshResource {
        val pos = ArrayList<Vector3>()
        val nor = ArrayList<Vector3>()
        val uv = ArrayList<Vector2>()
        val idx = ArrayList<Int>()
        for (j in 0..rings) {
            val phi = (PI / 2) * j / rings
            for (k in 0..seg) {
                val a = 2 * PI * k / seg
                val n = Vec3((cos(phi) * cos(a)).toFloat(), sin(phi).toFloat(), (cos(phi) * sin(a)).toFloat())
                pos += Vector3(n.x * r, n.y * r, n.z * r)
                nor += Vector3(n.x, n.y, n.z)
                uv += Vector2(k.toFloat() / seg, j.toFloat() / rings)
            }
        }
        val w = seg + 1
        for (j in 0 until rings) for (k in 0 until seg) {
            val a = j * w + k
            idx += listOf(a, a + w, a + 1, a + 1, a + w, a + w + 1)
        }
        return MeshResource.createWithMeshModel(MeshModel(positions = pos, triangleIndices = idx, normals = nor, uv0 = uv), BoundingBox(Vector3(0f, r / 2, 0f), Vector3(r, r / 2, r)), name)
    }

    /** A torus around +Y: ring radius [big], tube radius [small] (bamboo nodes, the hanging cord). */
    fun torus(name: String, big: Float, small: Float, segU: Int = 32, segV: Int = 10): MeshResource {
        val pos = ArrayList<Vector3>()
        val nor = ArrayList<Vector3>()
        val idx = ArrayList<Int>()
        for (i in 0..segU) {
            val u = 2 * PI * i / segU
            val cu = cos(u).toFloat()
            val su = sin(u).toFloat()
            for (j in 0..segV) {
                val v = 2 * PI * j / segV
                val cv = cos(v).toFloat()
                val sv = sin(v).toFloat()
                pos += Vector3((big + small * cv) * cu, small * sv, (big + small * cv) * su)
                nor += Vector3(cv * cu, sv, cv * su)
            }
        }
        val w = segV + 1
        for (i in 0 until segU) for (j in 0 until segV) {
            val a = i * w + j
            idx += listOf(a, a + 1, a + w, a + 1, a + w + 1, a + w)
        }
        val e = big + small
        return MeshResource.createWithMeshModel(MeshModel(positions = pos, triangleIndices = idx, normals = nor), BoundingBox(Vector3(0f, 0f, 0f), Vector3(e, small, e)), name)
    }
}

/**
 * The ghost brush (design `spatialLayout.ghostBrush`, R3 procedural model A 竹杆羊毫): a 26 x 16 tip grid rebuilt every
 * frame (`replaceWithMeshModel`) and the shaft (ferrule, bamboo rod with two nodes, cap, red cord) on one entity that
 * follows the tip's root. Lives in the demo cell's millimetre frame. PBR, see-through: tip 85 %, shaft 55 % of the
 * opacity setting (65 % default), all at 25 % while it would cover a panel (design `panelGeometryCheck`).
 */
internal class BrushView(parent: Entity, private val shared: SharedResources, private val materials: BtMaterials, private val solid: Boolean = false) {
    val root = Entity()

    /** Up the shaft (unit, brush-space) after the last [pose]. */
    val shaftUp: Vec3
        get() = tip.shaftUp.let { Vec3(it[0].toFloat(), it[1].toFloat(), it[2].toFloat()).normalized() }
    private val tip = BrushTip()
    private val normals = FloatArray(BrushTip.NR * BrushTip.NS * 3)
    private val uvs: List<Vector2> = List(BrushTip.NR * BrushTip.NS) { i -> Vector2((i % BrushTip.NS).toFloat() / BrushTip.NS, (i / BrushTip.NS).toFloat() / (BrushTip.NR - 1)) }
    private var tipMesh: MeshResource? = null
    private var tipEntity: Entity? = null
    private val shaft = Entity()
    // [solid] = the Watch mode's brush (v0.2): the same model, opaque
    private fun mat(color: androidx.compose.ui.graphics.Color, roughness: Float, opacity: Float): PhysicallyBasedMaterial = if (solid) materials.pbrSolid(color, roughness, 0f) else materials.pbr(color, roughness, 0f, opacity)
    private val tipMat: PhysicallyBasedMaterial = mat(BtColors.Hair, 0.85f, 0.55f)
    private val shaftMat: PhysicallyBasedMaterial = mat(BtColors.Bamboo, 0.6f, 0.36f)
    private val ferruleMat: PhysicallyBasedMaterial = mat(BtColors.Ferrule, 0.5f, 0.45f)
    private val nodeMat: PhysicallyBasedMaterial = mat(BtColors.Node, 0.6f, 0.4f)
    private val cordMat: PhysicallyBasedMaterial = mat(BtColors.Cord, 0.7f, 0.45f)
    private var textures = ArrayList<TextureResource>()
    private var opacity = -1f
    private var built = false
    var lastPose: BrushDriver.Pose? = null
        private set
    var lastUpdateMs = 0L
        private set

    init {
        runCatching { root.setName("ghostBrush") }
        parent.addChild(root)
        root.addChild(shaft)
        runCatching { shaft.setName("brush:shaft") }
    }

    /** Builds the meshes (call from the scene's paced build). */
    fun build() {
        if (built) return
        built = true
        // textures off the main thread (TextureResource.create waits for the render thread)
        TexWorker.run {
            val tipTex = runCatching { TextureResource.create(tipGradient()) }.getOrNull()
            val bamboo = runCatching { TextureResource.create(bambooBitmap()) }.getOrNull()
            TexWorker.onMain {
                if (!built) {
                    tipTex?.close()
                    bamboo?.close()
                    return@onMain
                }
                tipTex?.let { textures += it; tipMat.setBaseColorTexture(it) }
                bamboo?.let { textures += it; shaftMat.setBaseColorTexture(it) }
                if (tipTex == null || bamboo == null) BtLog.w("BRUSH textures failed")
            }
        }
        tip.setPose(0.0, 0.0, 25.0, 0.0, doubleArrayOf(0.0, -1.0, 0.0), 0.0, 0.6)
        val m = MeshResource.createWithMeshModel(tipModel(), tipBounds(), "brush:tip")
        shared.keep(m)
        tipMesh = m
        val te = ModelEntity(m, tipMat)
        runCatching { te.setName("brush:tip") }
        root.addChild(te)
        tipEntity = te
        fun part(mesh: MeshResource, mat: PhysicallyBasedMaterial, name: String, y: Float) {
            shared.keep(mesh)
            val e = ModelEntity(mesh, mat)
            runCatching { e.setName(name) }
            shaft.addChild(e)
            e.setLocal(position = Vec3(0f, y, 0f))
        }
        // ferrule 16 mm (r 5.4 -> 4.6), rod 209 mm (r 4.5), cap, nodes at 80 / 160 mm, cord at 233 mm
        part(BrushMeshes.tube("brush:ferrule", 5.4f, 4.6f, 16f), ferruleMat, "brush:ferrule", 0f)
        part(BrushMeshes.tube("brush:rod", 4.5f, 4.5f, 209f, rings = 6), shaftMat, "brush:rod", 16f)
        part(BrushMeshes.dome("brush:cap", 4.5f), ferruleMat, "brush:cap", 225f)
        part(BrushMeshes.torus("brush:node1", 4.6f, 0.5f), nodeMat, "brush:node1", 80f)
        part(BrushMeshes.torus("brush:node2", 4.6f, 0.5f), nodeMat, "brush:node2", 160f)
        part(BrushMeshes.torus("brush:cord", 7f, 0.7f), cordMat, "brush:cord", 233f)
    }

    private fun tipBounds() = BoundingBox(Vector3(0f, 25f, 0f), Vector3(40f, 50f, 40f))

    private fun tipModel(): MeshModel {
        tip.normals(normals)
        val p = tip.positions
        val pos = List(BrushTip.NR * BrushTip.NS) { i -> Vector3(p[i * 3], p[i * 3 + 1], p[i * 3 + 2]) }
        val nor = List(BrushTip.NR * BrushTip.NS) { i -> Vector3(-normals[i * 3], -normals[i * 3 + 1], -normals[i * 3 + 2]) }
        return MeshModel(positions = pos, triangleIndices = BrushTip.INDICES, normals = nor, uv0 = uvs)
    }

    /** One frame: deform the tip, move the shaft (brush-space millimetres). */
    fun pose(p: BrushDriver.Pose) {
        if (!built) return
        lastPose = p
        tip.setPose(p.ax, p.az, p.h, p.d, p.aD, p.ang, p.wC)
        val t0 = android.os.SystemClock.elapsedRealtime()
        runCatching { tipMesh?.replaceWithMeshModel(tipModel(), tipBounds()) }.onFailure { BtLog.w("BRUSH tip update failed: $it") }
        lastUpdateMs = android.os.SystemClock.elapsedRealtime() - t0
        val r = tip.shaftRoot
        val up = tip.shaftUp
        shaft.setLocal(position = Vec3(r[0].toFloat(), r[1].toFloat(), r[2].toFloat()), rotation = Quat4.fromTo(Vec3.UP, Vec3(up[0].toFloat(), up[1].toFloat(), up[2].toFloat()).normalized()))
    }

    /** [o] = the opacity setting 0..1 (default 0.65 = tip 85 %, shaft 55 %, design `ghostBrush.opacity`); 0.25 inside a panel's sight cone. */
    fun opacity(o: Float) {
        if (solid || kotlin.math.abs(o - opacity) < 0.005f) return
        opacity = o
        tipMat.setOpacity((0.85f * o / 0.65f).coerceIn(0.1f, 1f))
        val s = (0.55f * o / 0.65f).coerceIn(0.08f, 0.95f)
        shaftMat.setOpacity(s)
        ferruleMat.setOpacity((s + 0.1f).coerceAtMost(0.95f))
        nodeMat.setOpacity(s)
        cordMat.setOpacity((s + 0.1f).coerceAtMost(0.95f))
    }

    fun show(v: Boolean) {
        root.on(v)
    }

    fun destroy() {
        built = false
        runCatching { root.destroy(true) }
        textures.forEach { runCatching { it.close() } }
        textures.clear()
    }

    /** Tip colour along its length: hair white at the root, the dipped ink over the lower two thirds (design R1-3). */
    private fun tipGradient(): Bitmap {
        val h = 64
        val bmp = Bitmap.createBitmap(4, h, Bitmap.Config.ARGB_8888)
        val hair = BtColors.Hair
        val ink = BtColors.TipInk
        for (y in 0 until h) {
            // measured on the emulator (v0.1.0): this mesh samples row 0 at v = 0, so row y is ring y / (h - 1) x (NR - 1)
            val v = y.toFloat() / (h - 1)
            val m = BrushTip.inkShare(Math.round(v * (BrushTip.NR - 1)))
            val r = hair.red + (ink.red - hair.red) * m
            val g = hair.green + (ink.green - hair.green) * m
            val b = hair.blue + (ink.blue - hair.blue) * m
            val c = android.graphics.Color.argb(255, (r * 255).toInt(), (g * 255).toInt(), (b * 255).toInt())
            for (x in 0 until 4) bmp.setPixel(x, y, c)
        }
        return bmp
    }

    /** Bamboo grain (the approved sample's `bambooTex`): base colour with fine vertical streaks. */
    private fun bambooBitmap(): Bitmap {
        val w = 64
        val h = 512
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(android.graphics.Color.rgb(0xB9, 0x8A, 0x52))
        val p = Paint()
        val rnd = Random(3)
        repeat(90) {
            p.color = android.graphics.Color.argb((255 * (0.05f + rnd.nextFloat() * 0.1f)).toInt(), 0x7A, 0x55, 0x28)
            val x = rnd.nextFloat() * w
            c.drawRect(x, 0f, x + 1 + rnd.nextFloat() * 2, h.toFloat(), p)
        }
        return bmp
    }
}
