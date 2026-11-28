package io.embodit.brushtip.ui.scene

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.ui.foundation.gesture.SpatialDragValue
import com.pico.spatial.ui.geometry.Offset3D
import io.embodit.brushtip.domain.Compass
import io.embodit.brushtip.domain.Hand
import io.embodit.brushtip.domain.HeadPose
import io.embodit.brushtip.domain.Item
import io.embodit.brushtip.domain.P2
import io.embodit.brushtip.domain.PaperFrame
import io.embodit.brushtip.domain.PerfAnchor
import io.embodit.brushtip.domain.PerfCurve
import io.embodit.brushtip.domain.PerfFrame
import io.embodit.brushtip.domain.Performer
import io.embodit.brushtip.domain.Quat4
import io.embodit.brushtip.domain.School
import io.embodit.brushtip.domain.ScrubAxis
import io.embodit.brushtip.domain.SheetBase
import io.embodit.brushtip.domain.Vec3
import io.embodit.brushtip.domain.WatchNumbers
import io.embodit.brushtip.domain.WatchProgress
import io.embodit.brushtip.domain.WatchSession
import io.embodit.brushtip.domain.WatchView
import io.embodit.brushtip.domain.WatchViews
import io.embodit.brushtip.domain.ink.InkCanvas
import io.embodit.brushtip.domain.ink.SealName
import io.embodit.brushtip.platform.BtLog
import io.embodit.brushtip.ui.BtController
import io.embodit.brushtip.ui.BtUiState
import io.embodit.brushtip.ui.Content
import io.embodit.brushtip.ui.theme.BtColors
import io.embodit.brushtip.ui.window.WindowCtl
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Compose state of the Watch window's chart: written by the scene a few times a second, never per frame. */
object WatchUi {
    /** Pressure and speed of the current stroke; null while there is none. */
    var curve by mutableStateOf<PerfCurve?>(null)

    /** The play head within the current stroke, 0..1. */
    var fraction by mutableFloatStateOf(0f)
}

/**
 * Watch mode (S21, v0.2): a 240 mm virtual sheet with one 200 mm cell where the paper frame is, the solid brush
 * writing the character by itself with real-looking ink, the inkstone and the brush rest next to the sheet.
 *
 * Owned by [BtScene] and stepped from its `render`. Everything here is created when Watch is entered and released
 * when it is left; another item / school / hand is a full release and rebuild. The timeline and the canvas are built
 * off the main thread, the entities over a few frames, the two models load asynchronously. High-rate work (play head,
 * ink, tip mesh, view transform) stays in the ECS frame loop; the window only gets the read-outs when they change.
 *
 * Head pose: only the eye position sampled once when a view is chosen (a placement) and the fixed right axis of a
 * scrub taken at the press; nothing here aims or follows with the head.
 */
internal class WatchScene(
    private val stageRoot: Entity,
    private val scope: CoroutineScope,
    private val meshes: BtMeshes,
    private val work: WorkQueue,
    private val toStage: (Float, Float, Float) -> Vec3?,
) {
    private var key: String? = null
    private var root: Entity? = null
    private var own: SharedResources? = null
    private var paper: Part? = null
    private var inkView: InkPaperView? = null
    private var session: WatchSession? = null
    private var brush: BrushView? = null
    private var numbers: PaperQuad? = null
    private var labels: List<P2> = emptyList()
    private var grab: Entity? = null
    private var stoneHolder: Entity? = null
    private var restHolder: Entity? = null
    private var job: Job? = null
    private var hand = Hand.RIGHT

    private val views = WatchViews()
    private var viewFor: WatchView? = null
    private var viewEye: Vec3? = null
    private var windowDir: P2? = null

    private val frame = PerfFrame()
    private var shownFrame = -1
    private var lastProgress: WatchProgress? = null
    private var curveStroke = -1
    private var fractionAtMs = 0L
    private var clockMs = 0L

    private class ScrubDrag(val axis: ScrubAxis, val startPx: Offset3D?) {
        var total = Vec3.ZERO
        var metres = 0f
    }

    private var scrub: ScrubDrag? = null

    // first-use timings (ms) for the dump
    private var timelineMs = 0L
    private var canvasMs = 0L
    private var buildMs = 0L
    private var readyMs = 0L
    private var propsMs = 0L
    private var propsLoaded = 0
    @Volatile private var worstDepositMs = 0f
    @Volatile private var depositMsSum = 0.0
    @Volatile private var depositFrames = 0L
    private val inkBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private val inkThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "bt-ink").apply { isDaemon = true } }
    private var sheets = 0

    val active: Boolean
        get() = key != null

    // ------------------------------------------------------------------------------------------------ per frame

    /** One render frame. True while Watch owns the paper (the caller then hides the write-along visuals). */
    fun frame(s: BtUiState, head: HeadPose?, now: Long, dt: Double, frozen: Boolean): Boolean {
        val item = s.item
        val f = s.frame
        if (!s.watching || item == null || f == null) {
            if (key != null) release("left")
            return false
        }
        val k = "${item.id}|${s.school.id}|${s.prefs.hand}"
        if (k != key) {
            if (key != null) release("switch")
            start(k, item, s.school, s.prefs.hand, now)
        }
        val r = root ?: return true
        val se = session
        var tip = P2(0f, 0f)
        if (se != null) {
            for (c in BtController.takeWatchCmds()) {
                se.apply(c)
                BtLog.i("WATCH cmd ${c.javaClass.simpleName} -> head=${se.player.head} playing=${se.player.playing}")
            }
            se.player.speed = s.watch.speed
            // the play head follows the wall clock, not the scene's dt (which is capped at 0.1 s): at 10 fps and below
            // the timeline keeps its speed; the player itself passes at most 0.25 s a call and catches up to 1 s
            val wall = if (clockMs == 0L) dt else ((now - clockMs) / 1000.0).coerceIn(0.0, 1.0)
            clockMs = now
            if (!frozen) se.advance(wall)
            // every newly passed frame goes into the canvas once; after a backward move the re-deposit runs in slices
            layInk(se)
            if (se.takeSaveRequest()) sheetDone(se, item, s.school)
            se.player.sample(frame)
            tip = P2(frame.x / 1000f, frame.z / 1000f)
            val b = brush
            if (b != null && frame.index != shownFrame) {
                shownFrame = frame.index
                b.pose(WatchSession.pose(frame, hand))
                b.show(true)
                grab?.let { g ->
                    val up = b.shaftUp
                    g.setLocal(position = Vec3(tip.x, frame.h.coerceAtLeast(0f) / 1000f, tip.z) + up * GRAB_UP_M, rotation = Quat4.fromTo(Vec3.UP, up))
                }
            }
            report(se, now)
        }
        // the view: the eye is sampled once per view change (a placement), then the content eases there
        if (viewFor != s.watch.view || (viewEye == null && head != null)) {
            viewFor = s.watch.view
            viewEye = head?.position
            val wh = WindowCtl.openedHead
            val wy = WindowCtl.openedYaw
            val eye = viewEye
            windowDir = if (WindowCtl.open && wh != null && wy != null && eye != null) {
                val c = wh + Compass.dirOfYaw(wy) * WINDOW_DIST_M
                P2(c.x - eye.x, c.z - eye.z).let { if (it.length < 0.2f) null else it.normalized() }
            } else null
            BtLog.i("WATCH view=${s.watch.view.id} eye=${BtLog.pos(viewEye)} windowDir=${windowDir?.let { BtLog.f("%.2f,%.2f", it.x, it.z) }}")
        }
        val p = views.step(s.watch.view, SheetBase.of(f, SHEET_UP_MM), viewEye, windowDir, tip, dt, hand == Hand.RIGHT)
        r.setLocal(position = p.position, rotation = p.rotation, scale = Vec3(p.scale, p.scale, p.scale))
        r.on(true)
        inkView?.update(now / 1000.0)
        // the close-up is 2.5x: the props would be furniture. Only the inkstone comes back while the brush dips
        val close = s.watch.view == WatchView.CLOSE
        restHolder?.on(!close)
        stoneHolder?.on(!close || se?.player?.phase == io.embodit.brushtip.domain.PerformerPlayer.Phase.DIP)
        numbers?.let { q ->
            if (s.watch.numbers && se != null && labels.isNotEmpty()) {
                val cur = if (se.player.done) -1 else se.player.currentStroke
                val ls = labels
                q.content(listOf(k, cur)) { numbersBitmap(ls, cur) }
                q.place(Vec3(0f, NUMBERS_UP_M, 0f), CELL_M, CELL_M)
                q.show(true)
            } else q.show(false)
        }
        return true
    }

    /**
     * Ink off the main thread (a dwell's bleed ring costs milliseconds per timeline frame): the frame loop only reads
     * the player's epoch and head and hands them to the ink thread, one job at a time; a job lays slices until it
     * has caught up or 40 ms have passed, the next render frame continues.
     */
    private fun layInk(se: WatchSession) {
        if (se.pending <= 0 || !inkBusy.compareAndSet(false, true)) return
        val epoch = se.player.inkEpoch
        val head = se.player.head
        se.player.inkTaken()
        inkThread.execute {
            val t0 = System.nanoTime()
            var frames = 0
            try {
                var left: Int
                do {
                    val before = se.deposited
                    left = se.deposit(epoch, head, WatchSession.SLICE)
                    frames += (se.deposited - before).coerceAtLeast(0)
                } while (left > 0 && System.nanoTime() - t0 < INK_JOB_NS)
            } catch (t: Throwable) {
                BtLog.e("WATCH ink job failed: $t", t)
            } finally {
                val ms = (System.nanoTime() - t0) / 1e6f
                depositMsSum += ms
                depositFrames += frames
                if (ms > worstDepositMs) worstDepositMs = ms
                inkBusy.set(false)
            }
        }
    }

    /** The read-outs go to the controller only when one changed; the chart's play head at most ~6 times a second. */
    private fun report(se: WatchSession, now: Long) {
        val p = se.progress()
        if (p != lastProgress) {
            lastProgress = p
            BtController.onWatchProgress(p)
        }
        if (p.stroke != curveStroke) {
            curveStroke = p.stroke
            WatchUi.curve = se.player.curve(p.stroke, 48)
        }
        if (now - fractionAtMs > 160) {
            val fr = if (se.player.phase == io.embodit.brushtip.domain.PerformerPlayer.Phase.WRITING) se.player.strokeFraction else if (se.player.done) 1f else 0f
            if (abs(fr - WatchUi.fraction) > 0.012f) {
                fractionAtMs = now
                WatchUi.fraction = fr
            }
        }
    }

    /** The seal is whole: snapshot off the main thread, then the controller plays the tick and saves the work. */
    private fun sheetDone(se: WatchSession, item: Item, school: School) {
        sheets++
        if (item.isStroke) {
            BtLog.i("WATCH sheet done ${item.id}: a single stroke is not kept as a work")
            return
        }
        val epoch = se.player.inkEpoch
        val canvas = se.canvas
        scope.launch {
            val t0 = SystemClock.elapsedRealtime()
            val (argb, plain) = withContext(Dispatchers.Default) { canvas.snapshotArgb() to canvas.snapshotArgb(withSeal = false) }
            // a replay in between cleared the sheet: that picture is not the finished work any more
            if (se.player.inkEpoch != epoch) return@launch BtLog.i("WATCH sheet done ${item.id}: replayed before the snapshot, not saved")
            BtLog.i("WATCH sheet done ${item.id} school=${school.id} snapshot=${SystemClock.elapsedRealtime() - t0} ms ink=${canvas.inkPixelCount()} seal=${canvas.sealPixelCount()}")
            BtController.onWatchSheetDone(item.ch, school.id, item.id, argb, canvas.sizePx, plain)
        }
    }

    // ------------------------------------------------------------------------------------------------ build / release

    private fun start(k: String, item: Item, school: School, hand: Hand, now: Long) {
        key = k
        this.hand = hand
        val t0 = SystemClock.elapsedRealtime()
        val r = Entity()
        runCatching { r.setName("watchRoot") }
        stageRoot.addChild(r)
        r.enabled = false
        root = r
        val o = SharedResources()
        own = o
        views.reset()
        viewFor = null
        viewEye = null
        shownFrame = -1
        worstDepositMs = 0f
        depositMsSum = 0.0
        depositFrames = 0L
        clockMs = 0L
        lastProgress = null
        curveStroke = -1
        propsLoaded = 0
        WatchUi.curve = null
        WatchUi.fraction = 0f
        BtLog.i("WATCH start $k")
        job = scope.launch {
            // off the main thread: the outlines, the 120 Hz timeline and the 960 px canvas with its paper fibres
            class Made(val tl: io.embodit.brushtip.domain.Timeline, val canvas: InkCanvas, val seal: List<FloatArray>, val shapes: List<io.embodit.brushtip.domain.ink.StrokeTemplate?>, val tlMs: Long, val cvMs: Long)
            val sx = if (hand == Hand.LEFT) -1.0 else 1.0
            val pool = PerfAnchor(POOL_X_MM * sx, POOL_Z_MM, Performer.POOL.y)
            val rest = PerfAnchor(REST_TIP_X_MM, REST_Z_MM, REST_Y_MM)
            val made = withContext(Dispatchers.Default) {
                val a = SystemClock.elapsedRealtime()
                val styled = Content.styled(item, school) ?: return@withContext null
                val ch = if (item.isStroke) item.id else item.ch
                val inputs = Performer.fromStyled(styled, Performer.specsFor(ch, styled))
                val tl = Performer.build(inputs, ch, school.id, pool, rest)
                val b = SystemClock.elapsedRealtime()
                val canvas = InkCanvas()
                val seal = io.embodit.brushtip.ui.SealMaker.face()
                // the ink is the copybook character itself: each stroke's outline, shown as the tip passes (v0.3.1)
                val shapes = WatchSession.templates(canvas, inputs)
                Made(tl, canvas, seal, shapes, b - a, SystemClock.elapsedRealtime() - b)
            }
            if (made == null) {
                BtLog.w("WATCH $k: no outline, nothing to show")
                return@launch
            }
            if (key != k) return@launch
            timelineMs = made.tlMs
            canvasMs = made.cvMs
            // on the main thread, a step per frame: each creates GPU-side resources
            val b0 = SystemClock.elapsedRealtime()
            val m = BtMaterials(o)
            paper = Part(r, meshes.square, m.paper, "watch:paper").also { it.place(Vec3.ZERO, Vec3(WatchViews.SHEET_M, 1f, WatchViews.SHEET_M)) }
            delay(16)
            inkView = InkPaperView(made.canvas).also { it.attach(r, WatchViews.SHEET_M, TILES_UP_M) }
            delay(16)
            val mm = Entity()
            runCatching { mm.setName("watch:mm") }
            r.addChild(mm)
            mm.setLocal(scale = Vec3(0.001f, 0.001f, 0.001f))
            brush = BrushView(mm, o, m, solid = true).also {
                it.build()
                it.show(false)
            }
            delay(16)
            numbers = PaperQuad(r, meshes, m, work, "watch:numbers")
            labels = WatchNumbers.labels(made.tl)
            val g = Entity()
            runCatching { g.setName(GRAB) }
            // gate:allow geometry invisible collider around the brush shaft for the drag-scrub and the tap (no mesh)
            g.components.set(boxCollision(Vec3(0.045f, 0.30f, 0.045f)))
            g.components.set(InteractableComponent())
            r.addChild(g)
            grab = g
            buildMs = SystemClock.elapsedRealtime() - b0
            session = WatchSession(made.tl, made.canvas, made.seal, templates = made.shapes, sealExtentMm = SealName.EXTENT, sealFill = SealName.FILL)
            readyMs = SystemClock.elapsedRealtime() - t0
            BtLog.i("WATCH ready $k frames=${made.tl.size} strokes=${made.tl.strokes.size} timeline=${timelineMs}ms canvas=${canvasMs}ms entities=${buildMs}ms total=${readyMs}ms")
            loadProps(r, k, sx.toFloat())
        }
    }

    /**
     * A generated prop of the old Ink Down desk (GLB, PBR): [raw] is the model's bounding box after [yawDeg] (the
     * file's own units), [size] the real size in metres, [min] / [max] the box in the file for the centring.
     */
    private class Calib(val file: String, val yawDeg: Float, val raw: Vec3, val size: Vec3, val min: Vec3, val max: Vec3)

    private val stone = Calib("inkstone", 90f, Vec3(0.98f, 0.381f, 0.82f), Vec3(0.14f, 0.025f, 0.10f), Vec3(-0.409f, 0f, -0.490f), Vec3(0.411f, 0.381f, 0.490f))
    private val restProp = Calib("brushRest", 0f, Vec3(0.984f, 0.514f, 0.496f), Vec3(0.14f, 0.045f, 0.03f), Vec3(-0.494f, 0f, -0.248f), Vec3(0.490f, 0.514f, 0.248f))

    /** The inkstone at the pool and the brush rest under the lying brush. A model that does not load stays away (no stand-in). */
    private suspend fun loadProps(r: Entity, k: String, sx: Float) {
        val t0 = SystemClock.elapsedRealtime()
        val places = listOf(
            stone to Vec3(POOL_X_MM.toFloat() * sx / 1000f, 0f, (POOL_Z_MM.toFloat() + STONE_POOL_BACK_MM) / 1000f),
            restProp to Vec3((REST_TIP_X_MM.toFloat() - REST_UNDER_MM) / 1000f, 0f, REST_Z_MM.toFloat() / 1000f),
        )
        for ((c, at) in places) {
            val a = SystemClock.elapsedRealtime()
            val model = runCatching { Entity.loadSuspend("asset://models/${c.file}.glb") }.onFailure { BtLog.e("WATCH model ${c.file} failed to load: hidden. $it", it) }.getOrNull()
            if (model == null) continue
            if (key != k) {
                runCatching { model.destroy(true) }
                return
            }
            val holder = Entity()
            runCatching { holder.setName("watch:prop:${c.file}") }
            val scaleNode = Entity()
            val rotNode = Entity()
            val centre = Entity()
            holder.addChild(scaleNode)
            scaleNode.addChild(rotNode)
            rotNode.addChild(centre)
            centre.addChild(model)
            // bounding box: centred in x / z, the bottom on the desk, each axis to its real size
            var lo = c.min
            var hi = c.max
            runCatching { model.getVisualBounds(centre, true, false) }.getOrNull()?.takeIf { !it.isEmpty() }?.let { vb ->
                val mn = vb.min.domain()
                val mx = vb.max.domain()
                val sane = abs((mx.x - mn.x) - (c.max.x - c.min.x)) < 0.2f && abs((mx.y - mn.y) - (c.max.y - c.min.y)) < 0.2f && abs((mx.z - mn.z) - (c.max.z - c.min.z)) < 0.2f
                BtLog.i("WATCH model ${c.file} bounds min=${BtLog.pos(mn)} max=${BtLog.pos(mx)} sane=$sane")
                if (sane) {
                    lo = mn
                    hi = mx
                }
            }
            centre.setLocal(position = Vec3(-(lo.x + hi.x) / 2, -lo.y, -(lo.z + hi.z) / 2))
            rotNode.setLocal(rotation = Quat4.axisAngle(Vec3.UP, Math.toRadians(c.yawDeg.toDouble()).toFloat()))
            scaleNode.setLocal(scale = Vec3(c.size.x / c.raw.x, c.size.y / c.raw.y, c.size.z / c.raw.z))
            opaque(model)
            holder.setLocal(position = at)
            r.addChild(holder)
            if (c === stone) stoneHolder = holder else restHolder = holder
            propsLoaded++
            BtLog.i("WATCH model ${c.file} loaded in ${SystemClock.elapsedRealtime() - a} ms at ${BtLog.pos(at)}")
            delay(16)
        }
        propsMs = SystemClock.elapsedRealtime() - t0
    }

    /** The props are solid: an opacity controller left on a model (alpha 1) would only put it in the blended pass. */
    private fun opaque(e: Entity, depth: Int = 0) {
        runCatching { if (e.components.has(OpacityControllerComponent::class.java)) e.components.remove(OpacityControllerComponent::class.java) }
        if (depth < 6) runCatching { e.getChildren() }.getOrNull()?.forEach { opaque(it, depth + 1) }
    }

    /** The scene goes away: the ink thread too. */
    fun close() {
        release("close")
        inkThread.shutdown()
    }

    fun release(why: String) {
        if (key == null) return
        val k = key
        key = null
        job?.cancel()
        job = null
        scrub = null
        runCatching { inkView?.dispose() }
        runCatching { brush?.destroy() }
        runCatching { numbers?.destroy() }
        runCatching { paper?.destroy() }
        runCatching { root?.destroy(true) }
        runCatching { own?.close() }
        inkView = null
        brush = null
        numbers = null
        paper = null
        grab = null
        stoneHolder = null
        restHolder = null
        root = null
        own = null
        session = null
        labels = emptyList()
        WatchUi.curve = null
        BtLog.i("WATCH released $k ($why)")
    }

    // ------------------------------------------------------------------------------------------------ gestures

    fun owns(e: Entity?): Boolean = e != null && key != null && runCatching { e.getName() }.getOrNull() == GRAB

    /**
     * Pinch and drag the brush = scrub through the current stroke (controller ray + trigger, eye-hand pinch and
     * direct pinch all arrive as this spatial drag). The head only gives the fixed right axis at the press.
     * Returns true when the drag belongs to the brush.
     */
    fun onDrag(phase: String, start: Offset3D?, value: SpatialDragValue, head: HeadPose?): Boolean {
        when (phase) {
            "start" -> {
                if (!owns(value.targetEntity)) return false
                val se = session ?: return true
                if (!se.player.scrubBegin()) {
                    BtLog.i("DRAG brush: nothing to scrub in phase ${se.player.phase}")
                    return true
                }
                scrub = ScrubDrag(ScrubAxis(head?.right ?: Vec3.RIGHT), start)
                BtLog.i("DRAG start brush stroke=${se.player.currentStroke + 1}")
                return true
            }
            "move" -> {
                val d = scrub ?: return false
                val a = value.dragAmount
                // dragAmount is a per-event delta (SDK 6.1.9, D53): accumulate since the press
                // gate:allow drag-delta accumulated: the next line adds every event's dragAmount into d.total (zeroed at the press)
                d.total += Vec3(a.x, a.y, a.z)
                val sp = d.startPx ?: return true
                val p0 = toStage(sp.x, sp.y, sp.z) ?: return true
                val p1 = toStage(sp.x + d.total.x, sp.y + d.total.y, sp.z + d.total.z) ?: return true
                d.metres = d.axis.along(p1 - p0)
                session?.player?.scrubBy(d.metres)
                return true
            }
            else -> {
                val d = scrub ?: return false
                session?.player?.scrubEnd()
                scrub = null
                BtLog.i(BtLog.f("DRAG end brush moved=%.3f m", d.metres))
                return true
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ overlays / dump

    /** ①②③ at each stroke's start, above the ink, the current one in cinnabar (not part of the saved work). */
    private fun numbersBitmap(labels: List<P2>, current: Int): Bitmap {
        val px = 800
        val k = px / 200f
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.5f * k }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD; textSize = 6.4f * k }
        labels.forEachIndexed { i, p ->
            val cur = i == current
            val ink = if (cur) argb(BtColors.Accent, 1f) else argb(BtColors.Ink, 0.85f)
            val x = (p.x + 100f) * k
            val y = (p.z + 100f) * k
            disc.color = if (cur) argb(BtColors.Accent, 1f) else argb(BtColors.Paper, 0.92f)
            ring.color = ink
            text.color = if (cur) android.graphics.Color.WHITE else ink
            c.drawCircle(x, y, 4.6f * k, disc)
            c.drawCircle(x, y, 4.6f * k, ring)
            c.drawText((i + 1).toString(), x, y - (text.descent() + text.ascent()) / 2, text)
        }
        return bmp
    }

    private fun argb(c: androidx.compose.ui.graphics.Color, a: Float) = android.graphics.Color.argb((a * 255).toInt(), (c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt())

    fun dumpLines(): List<String> {
        val se = session ?: return listOf("DUMP watch key=$key building=${job?.isActive}")
        val p = se.player
        val iv = inkView
        val vp = views.pose
        fun n(v: Float, d: Int = 2) = String.format(java.util.Locale.US, "%.${d}f", v)
        return listOf(
            "DUMP watch key=$key phase=${p.phase} stroke=${p.currentStroke + 1}/${se.timeline.strokes.size} seg=${se.timeline.segAt(p.currentIndex).id} frame=${p.head}/${se.timeline.size} playing=${p.playing} speed=${p.speed} scrubbing=${p.scrubbing} done=${p.done} sealed=${se.sealed} pending=${se.pending}",
            "DUMP watch ink load=${n(se.canvas.inkLoad)} inkPx=${se.canvas.inkPixelCount()} sealPx=${se.canvas.sealPixelCount()} stamps=${se.canvas.stampCount} uploads=${iv?.uploads ?: 0} worstBatch=${n(iv?.worstBatchMs ?: 0f, 1)}ms worstInkJob=${n(worstDepositMs, 1)}ms (ink thread) inkPerTimelineFrame=${n(if (depositFrames > 0) (depositMsSum / depositFrames).toFloat() else 0f, 3)}ms tilesReady=${iv?.ready} saves=${se.saveRequests}",
            "DUMP watch view=${views.view.id} t=${n(views.progress)} root=${BtLog.pos(vp?.position)} scale=${n(vp?.scale ?: 1f)} tip=(${n(frame.x, 1)}, ${n(frame.z, 1)}) h=${n(frame.h, 1)} p=${n(frame.p)} lean=${n(frame.lean, 0)} props=$propsLoaded/2",
            "DUMP watch firstUse timeline=${timelineMs}ms canvas=${canvasMs}ms entities=${buildMs}ms ready=${readyMs}ms props=${propsMs}ms sheets=$sheets",
        )
    }

    companion object {
        const val GRAB = "watch:grab"
        private const val CELL_M = 0.2f
        private const val SHEET_UP_MM = 1f
        private const val TILES_UP_M = 0.0004f
        private const val NUMBERS_UP_M = 0.0012f
        private const val GRAB_UP_M = 0.16f
        private const val INK_JOB_NS = 40_000_000L
        private const val WINDOW_DIST_M = 1.75f

        /** The ink pool right of the sheet (paper mm; mirrored for the left hand) and the tip of the brush lying on its rest. */
        const val POOL_X_MM = 215.0
        const val POOL_Z_MM = -126.0
        const val REST_TIP_X_MM = 40.0
        const val REST_Z_MM = -165.0
        const val REST_Y_MM = 50.0

        /** This model's hollow is in the middle of the stone: the tip dips a little behind its centre. */
        private const val STONE_POOL_BACK_MM = 8f

        /** The rest sits under the shaft, this far from the tip. */
        private const val REST_UNDER_MM = 95f
    }
}
