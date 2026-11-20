package io.embodit.brushtip.ui.scene

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.DirectionalLightComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.SceneUpdateContext
import com.pico.spatial.core.ecs.System
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialViewAttachments
import com.pico.spatial.ui.foundation.gesture.SpatialDragValue
import com.pico.spatial.ui.foundation.gesture.SpatialTapValue
import com.pico.spatial.ui.geometry.Offset3D
import io.embodit.brushtip.domain.BrushDriver
import io.embodit.brushtip.domain.CellGrid
import io.embodit.brushtip.domain.Compass
import io.embodit.brushtip.domain.WindowFootprint
import io.embodit.brushtip.domain.Desks
import io.embodit.brushtip.domain.Hand
import io.embodit.brushtip.domain.HeadPose
import io.embodit.brushtip.domain.HeadSampler
import io.embodit.brushtip.domain.InkLayer
import io.embodit.brushtip.domain.Item
import io.embodit.brushtip.domain.Mm
import io.embodit.brushtip.domain.P2
import io.embodit.brushtip.domain.PanelRect
import io.embodit.brushtip.domain.PanelToggle
import io.embodit.brushtip.domain.PaperFrame
import io.embodit.brushtip.domain.PaperPose
import io.embodit.brushtip.domain.PlatePlacement
import io.embodit.brushtip.domain.Player
import io.embodit.brushtip.domain.Quat4
import io.embodit.brushtip.domain.School
import io.embodit.brushtip.domain.Speed
import io.embodit.brushtip.domain.Stick
import io.embodit.brushtip.domain.StrokePath
import io.embodit.brushtip.domain.Vec3
import io.embodit.brushtip.domain.raycast
import io.embodit.brushtip.domain.yawOf
import io.embodit.brushtip.platform.BtLog
import io.embodit.brushtip.platform.input.Controllers
import io.embodit.brushtip.platform.input.Ray
import io.embodit.brushtip.platform.tracking.HeadTracker
import io.embodit.brushtip.ui.BtController
import io.embodit.brushtip.ui.BtUiState
import io.embodit.brushtip.ui.Content
import io.embodit.brushtip.ui.Screen
import io.embodit.brushtip.ui.components.PanelSizes
import io.embodit.brushtip.ui.window.WindowCtl
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The scene of the open Stage (debug hooks and the frame system talk to it). Main thread only. */
internal object ActiveScene {
    var current: BtScene? = null
}

/** The one per-frame ECS system of the app (`registerSystem` in BtScreen). */
class BtFrameSystem : System() {
    override fun update(context: SceneUpdateContext) {
        ActiveScene.current?.onFrame(context)
    }
}

/** What the hint plate shows (design `stagePlate`). */
enum class HintMode { NONE, LOADING, FIND_DESK, ALIGN, LOOK_AHEAD }

/** Compose state shared with the plates (the only Compose state the frame system writes). */
object StageUi {
    var hint by mutableStateOf(HintMode.NONE)
    var hintShown by mutableStateOf(false)
    var strokeShown by mutableStateOf(false)
    var watchShown by mutableStateOf(false)
    var keyShown by mutableStateOf(false)
    /** Metres per plate dp as the Stage lays attachments out (measured by the plate). */
    var plateDpM by mutableFloatStateOf(0f)
}

/**
 * The 3D side: the paper frame (grid, outlines, ink), the ghost brush and its demonstration player, the alignment
 * handles, the virtual desk and the two plates. High-rate work (brush pose, tip mesh, ink) runs here in the ECS system,
 * never through Compose (design `container.notes`). Head pose never shows or hides the window (v0.2.1); it faces plates (yaw only) and places
 * the virtual desk / welcome sheet (D9); aiming uses the controller ray or the eye-hand pinch point (D1).
 */
class BtScene {
    val bindTick = mutableIntStateOf(0)

    private val main = Handler(Looper.getMainLooper())
    private var scope: CoroutineScope? = null
    val head = HeadTracker()
    val controllers = Controllers()
    private var content: SpatialViewContent? = null
    private var contentProbe: Entity? = null
    private var stageRoot: Entity? = null
    private var shared: SharedResources? = null
    private var materials: BtMaterials? = null
    private var meshes: BtMeshes? = null
    private val work = WorkQueue()
    private var buildJob: Job? = null
    private var attached = false
    private var built = false
    private var paused = false
    private var appContext: Context? = null

    private var pose = HeadPose(Vec3.ZERO, Quat4.IDENTITY)
    private var hasHead = false
    private var validFrames = 0
    private var frames = 0L
    private var lastFrameMs = 0L
    private var lastLogMs = 0L
    private var lastSlowLogMs = 0L
    private var startMs = 0L
    private var diagDone = 0

    private var strokePlate: PlateSlot? = null
    private var hintPlate: PlateSlot? = null
    private var watchPlate: PlateSlot? = null
    /** The panel key (v0.2.1): always shown once the head is tracked; opens / hides the main window. */
    private var keyPlate: PlateSlot? = null
    private var lastPlatePressMs = -1L

    // paper frame space (millimetres)
    private var frameRoot: Entity? = null
    private var gridQuad: PaperQuad? = null
    private var importQuad: PaperQuad? = null
    private var demoRoot: Entity? = null
    private var inkQuad: PaperQuad? = null
    private var ribbon: InkRibbon? = null
    private var outlineQuad: PaperQuad? = null
    private var compareQuad: PaperQuad? = null
    private var brush: BrushView? = null
    private var paperQuad: Part? = null
    private var desk: DeskView? = null
    private var catcher: TapCatcher? = null
    private val corners = ArrayList<CornerHandle>()
    private var centerHandle: Part? = null
    private var frameLines: LinePool? = null
    private var ghostLines: LinePool? = null
    private var light: Entity? = null

    /** Watch mode (S21 / S22, v0.2): its own sheet, solid brush and props; created on entering, released on leaving. */
    private var watch: WatchScene? = null

    // demonstration
    private var wkey: Any? = null
    private var paths: List<StrokePath> = emptyList()
    private var ink: InkLayer? = null
    private var player: Player? = null
    private var driver = BrushDriver(Hand.RIGHT)
    private var driverHand = Hand.RIGHT
    private var inkTexVersion = -1
    private var welcomeFrame: PaperFrame? = null

    /** The window estimate (WindowCtl.estimateEpoch) the S01 sheet / the free key were last checked against (q5-1). */
    private var welcomeCheckedEpoch = -1
    private var keyCheckedEpoch = -1
    private var compareStartMs = 0L
    private var lastStateScreen: Screen? = null

    private val sampler = HeadSampler()
    private var sampling = false
    private var aim: Ray? = null
    private var aimHit: Vec3? = null

    @Volatile var debugLost = false
    @Volatile var frozen = false

    private class Drag(val handle: Int, val startPx: Offset3D?, val startDraft: List<P2>) {
        var total = Vec3.ZERO
    }

    private var drag: Drag? = null

    // =========================================================================================== lifecycle

    fun attach(content: SpatialViewContent, attachments: SpatialViewAttachments, context: Context) {
        if (attached || stageRoot != null) detach()
        appContext = context.applicationContext
        startMs = SystemClock.elapsedRealtime()
        this.content = content
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val root = Entity()
        runCatching { root.setName("stageRoot") }
        content.addEntity(root)
        val probe = Entity()
        runCatching { probe.setName("contentProbe") }
        content.addEntity(probe)
        contentProbe = probe
        // an entity added to the SpatialView is not at the Stage origin (Spatial Ruler): move the root once
        val offset = root.convertPositionFrom(Vector3.ZERO, null)
        val rotation = root.convertRotationFrom(Quat.identity(), null)
        root.components[TransformComponent::class.java]?.apply {
            setPosition(offset)
            setQuaternion(rotation)
        }
        stageRoot = root
        strokePlate = PlateSlot(root, STROKE_PLATE) { shown -> StageUi.strokeShown = shown }
        hintPlate = PlateSlot(root, HINT_PLATE) { shown -> StageUi.hintShown = shown }
        watchPlate = PlateSlot(root, WATCH_PLATE) { shown -> StageUi.watchShown = shown }
        keyPlate = PlateSlot(root, KEY_PLATE) { shown -> StageUi.keyShown = shown }
        catcher = TapCatcher(root)
        head.start()
        controllers.start()
        ActiveScene.current = this
        attached = true
        BtController.headProvider = { if (hasHead) pose else null }
        BtController.quitHook = { releaseTrackers() }
        bindPanels(attachments)
        buildJob = scope?.launch { build(root) }
        BtLog.i("FRAME scene attached root offset=${BtLog.pos(offset.domain())}")
    }

    private suspend fun build(root: Entity) {
        delay(150)
        val t0 = SystemClock.elapsedRealtime()
        val sh = SharedResources()
        shared = sh
        val m = BtMaterials(sh)
        materials = m
        val ms = BtMeshes(sh)
        for (step in ms.steps) {
            step()
            delay(16)
        }
        meshes = ms
        // key light (B24): a moderate warm sun from above-front-right; the brush is the only lit object
        runCatching {
            val l = Entity()
            runCatching { l.setName("keyLight") }
            l.components.set(DirectionalLightComponent(Color4(1f, 0.96f, 0.9f, 1f), LIGHT_LUX, false))
            root.addChild(l)
            l.setLocal(rotation = Quat4.fromTo(Vec3(0f, 0f, -1f), Vec3(0.35f, -0.8f, -0.5f).normalized()))
            light = l
        }.onFailure { BtLog.w("LIGHT unavailable: $it") }
        val fr = Entity()
        runCatching { fr.setName("paperFrame") }
        root.addChild(fr)
        fr.enabled = false
        frameRoot = fr
        delay(16)
        paperQuad = Part(fr, ms.square, m.paper, "paper:virtual").also { it.show(false) }
        gridQuad = PaperQuad(fr, ms, m, work, "paper:grid")
        importQuad = PaperQuad(fr, ms, m, work, "paper:import")
        outlineQuad = PaperQuad(fr, ms, m, work, "cell:outline")
        compareQuad = PaperQuad(fr, ms, m, work, "cell:compare")
        val dr = Entity()
        runCatching { dr.setName("demoCell") }
        fr.addChild(dr)
        demoRoot = dr
        inkQuad = PaperQuad(dr, ms, m, work, "cell:ink")
        ribbon = InkRibbon(dr, sh, m.ink)
        delay(16)
        brush = BrushView(dr, sh, m).also { it.build() }
        delay(16)
        desk = DeskView(root, ms, m)
        for (i in 0 until 4) corners += CornerHandle(root, ms, m, i)
        centerHandle = Part(root, ms.disc, m.ghost, "corner:center").also {
            // gate:allow geometry invisible collider of the frame's centre handle (design S04 "中心把手")
            it.entity.components.set(sphereCollision(0.03f))
            it.entity.components.set(com.pico.spatial.core.ecs.InteractableComponent())
            it.show(false)
        }
        frameLines = LinePool(root, ms.band, m.frameLine, "frame:line")
        ghostLines = LinePool(root, ms.dashes, m.ghost, "frame:ghost")
        scope?.let { sc -> watch = WatchScene(root, sc, ms, work, ::toStage) }
        built = true
        BtLog.i("FRAME scene built in ${SystemClock.elapsedRealtime() - t0} ms")
    }

    fun pause() {
        if (paused || !attached) return
        paused = true
        head.stop()
        controllers.stop()
        BtLog.i("FRAME scene paused")
    }

    fun resume() {
        if (!paused || !attached) return
        paused = false
        head.start()
        controllers.start()
        lastFrameMs = 0L
        // the brush starts the current stroke over (design `container.lifecycle`)
        wkey = null
        BtLog.i("FRAME scene resumed")
    }

    fun bindPanels(attachments: SpatialViewAttachments) {
        val now = SystemClock.elapsedRealtime()
        val a = strokePlate?.bind(attachments, now) ?: true
        val b = hintPlate?.bind(attachments, now) ?: true
        val c = watchPlate?.bind(attachments, now) ?: true
        val d = keyPlate?.bind(attachments, now) ?: true
        if (!a || !b || !c || !d) {
            main.removeCallbacks(rebind)
            main.postDelayed(rebind, 250L)
        }
    }

    private val rebind = Runnable { if (stageRoot != null) bindTick.intValue++ }

    private fun releaseTrackers() {
        head.stop()
        controllers.stop()
    }

    fun detach() {
        if (!attached && stageRoot == null) return
        attached = false
        if (ActiveScene.current === this) ActiveScene.current = null
        BtController.headProvider = null
        BtController.quitHook = null
        main.removeCallbacksAndMessages(null)
        buildJob?.cancel()
        scope?.cancel()
        scope = null
        releaseTrackers()
        StageUi.strokeShown = false
        StageUi.hintShown = false
        StageUi.watchShown = false
        StageUi.keyShown = false
        runCatching { watchPlate?.release() }
        watchPlate = null
        runCatching { keyPlate?.release() }
        keyPlate = null
        runCatching { strokePlate?.release() }
        runCatching { hintPlate?.release() }
        listOf(gridQuad, importQuad, outlineQuad, compareQuad, inkQuad).forEach { runCatching { it?.destroy() } }
        runCatching { watch?.close() }
        watch = null
        runCatching { ribbon?.destroy() }
        runCatching { brush?.destroy() }
        runCatching { desk?.destroy() }
        corners.forEach { it.destroy() }
        corners.clear()
        runCatching { frameLines?.destroy() }
        runCatching { ghostLines?.destroy() }
        runCatching { catcher?.destroy() }
        runCatching { stageRoot?.destroy(true) }
        runCatching { contentProbe?.destroy(true) }
        work.clear()
        shared?.close()
        shared = null
        stageRoot = null
        frameRoot = null
        strokePlate = null
        hintPlate = null
        built = false
        wkey = null
        player = null
        BtLog.i("FRAME scene detached")
    }

    // =========================================================================================== per frame

    fun onFrame(context: SceneUpdateContext) {
        val root = stageRoot ?: return
        if (root.scene == null || context.scene != root.scene) return
        val now = SystemClock.elapsedRealtime()
        val dt = if (lastFrameMs == 0L) 0.016 else ((now - lastFrameMs) / 1000.0).coerceIn(0.0, 0.1)
        val slow = lastFrameMs > 0 && now - lastFrameMs > 40
        lastFrameMs = now
        frames++
        head.pose()?.let {
            // all zeros + identity is "not tracking yet" (hand-sign teacher lesson): three valid frames before use
            val zero = it.position.length < 1e-3f && abs(it.rotation.w) > 0.99999f
            if (!zero) {
                pose = it
                validFrames++
                if (validFrames >= 3 && !hasHead) {
                    hasHead = true
                    BtLog.i("TRACK head ready at ${BtLog.pos(pose.position)}")
                    BtController.onHeadReady()
                }
            }
        }
        if (!hasHead && now - startMs > HEAD_TIMEOUT_MS && BtController.state.value.screen == Screen.LOADING) {
            // no valid head after 2 s: go on with the last pose (the window still waits for the gate)
            hasHead = validFrames > 0
            BtController.onHeadReady()
        }
        val pitch = if (hasHead) pitchDeg(pose) else null
        strokePlate?.onFrame(now)
        hintPlate?.onFrame(now)
        watchPlate?.onFrame(now)
        keyPlate?.onFrame(now)
        // head pose only feeds the window-position estimate; it never opens or holds back the window (D10, v0.2.1)
        WindowCtl.noteHead(if (hasHead) pose.position else null, if (hasHead) headYaw(pose) else null, pitch)
        if (!attached || paused) return
        try {
            val s = BtController.state.value
            BtController.onLost(debugLost)
            stepHeadSample(s, now, pitch)
            if (built) {
                stepStick(s, dt)
                stepAim(s)
                val t0 = SystemClock.elapsedRealtime()
                render(s, now, dt)
                val took = SystemClock.elapsedRealtime() - t0
                if (took > 60 && now - lastSlowLogMs > 3000) {
                    lastSlowLogMs = now
                    BtLog.w("FRAME render took $took ms (tip ${brush?.lastUpdateMs} ms)")
                }
            }
            stepPlates(s, now)
            work.run(if (slow) 1 else 2)
            catcher?.set(s.aligning && built, if (hasHead) pose.position else Vec3.ZERO)
            stepDiag(s, now)
        } catch (t: Throwable) {
            if (now - lastLogMs > 2000) BtLog.e("FRAME step failed: $t", t)
        }
        if (now - lastLogMs > LOG_EVERY_MS) {
            lastLogMs = now
            val st = player?.state
            BtLog.i(BtLog.f("FRAME n=%d head=%s yaw=%.0f pitch=%.0f window=%s screen=%s phase=%s s=%.1f work=%d", frames, BtLog.pos(pose.position), headYaw(pose), pitch ?: Float.NaN, WindowCtl.panelState, BtController.state.value.screen.id, st?.phase, st?.s ?: 0.0, work.pending))
        }
    }

    private fun pitchDeg(p: HeadPose): Float = Math.toDegrees(asin(p.forward.y.coerceIn(-1f, 1f).toDouble())).toFloat()

    private fun headYaw(p: HeadPose): Float = Compass.yawOf(Vec3(p.forward.x, 0f, p.forward.z))

    /** Startup placement diagnostics at 1 / 3 / 5 s (design `stateModel.startupDiag`, D1 lesson). */
    private fun stepDiag(s: BtUiState, now: Long) {
        val marks = longArrayOf(1000, 3000, 5000)
        if (diagDone >= marks.size || now - startMs < marks[diagDone]) return
        diagDone++
        val f = currentFrame(s)
        val fp = f?.pose?.center
        fun rel(p: Vec3?): String {
            p ?: return "-"
            val d = p - pose.position
            return BtLog.f("dist=%.2f yaw=%.0f down=%.0f", d.length, io.embodit.brushtip.domain.wrapDeg(Compass.yawOf(Vec3(d.x, 0f, d.z)) - headYaw(pose)), Math.toDegrees(asin((-d.y / d.length.coerceAtLeast(1e-3f)).toDouble())))
        }
        BtLog.i("DIAG t=${marks[diagDone - 1] / 1000}s screen=${s.screen.id} window=${WindowCtl.panelState} openedYaw=${WindowCtl.openedYaw} paper=${BtLog.pos(fp)} ${rel(fp)} strokePlate=${strokePlate?.isShown} at=${BtLog.pos(strokePlate?.position)} ${rel(strokePlate?.position)} hintPlate=${hintPlate?.isShown} at=${BtLog.pos(hintPlate?.position)}")
    }

    // ---------------------------------------------------------------------------------- head sample (D29)

    private fun stepHeadSample(s: BtUiState, now: Long, pitch: Float?) {
        if (!s.headSample) {
            if (sampling) sampler.cancel()
            sampling = false
            return
        }
        if (!sampling) {
            sampling = true
            sampler.start(now)
            BtLog.i("DESK headSample start")
        }
        val r = sampler.step(now, if (hasHead) pose.position else null, if (hasHead) headYaw(pose) else null, pitch) ?: return
        sampling = false
        BtLog.i(BtLog.f("DESK headSample yaw=%.1f timedOut=%s", r.yawDeg, r.timedOut))
        BtController.onHeadSample(r.position, r.yawDeg)
    }

    // ---------------------------------------------------------------------------------- thumbstick (T2 / T14)

    private fun stepStick(s: BtUiState, dt: Double) {
        val x = controllers.stick()
        val rate = Stick.rateDeg(x)
        if (rate == 0f) return
        val d = Math.toRadians(rate * dt).toFloat()
        when (s.screen) {
            // stick right turns the frame clockwise seen from above
            Screen.ALIGN, Screen.REALIGN -> BtController.onDraftTurn(-d)
            else -> Unit
        }
    }

    // ---------------------------------------------------------------------------------- aim (S03 ghost frame)

    private fun desks(): List<io.embodit.brushtip.domain.PlaneSurface> = Desks.desks(BtController.planes.all, if (hasHead) pose.position.y else null)

    /** The aiming ray: the controller (D1); without one, the gaze ray only as the last fallback (design D1-rayPlacement). */
    private fun aimRay(): Ray? = controllers.ray() ?: if (hasHead) Ray(pose.position, pose.forward) else null

    private fun stepAim(s: BtUiState) {
        if (s.screen != Screen.DROP_FRAME) {
            aim = null
            aimHit = null
            ghostLines?.hideAll()
            return
        }
        val r = aimRay()
        aim = r
        val hit = r?.let { raycast(desks(), it.origin, it.dir) }
        aimHit = hit?.point
        val g = ghostLines ?: return
        g.begin()
        val p = hit?.point
        if (p != null) {
            val a = s.align?.preset ?: io.embodit.brushtip.domain.SheetPreset.A4
            val away = P2(p.x - pose.position.x, p.z - pose.position.z).let { if (it.length < 1e-3f) P2(0f, -1f) else it.normalized() }
            val pp = PaperPose(p, yawOf(away))
            val cs = io.embodit.brushtip.domain.SheetPreset.cornersOf(a.w, a.h).map { pp.toWorld(it, 0.001f) }
            for (i in 0 until 4) g.draw(cs[i], cs[(i + 1) % 4], 0.0015f, Vec3.UP)
        }
        g.end()
    }

    // ---------------------------------------------------------------------------------- render

    private fun currentFrame(s: BtUiState): PaperFrame? = if (s.screen == Screen.WELCOME) welcomeFrame(s) else s.frame

    private fun windowEst(s: BtUiState): WindowFootprint.Est? = WindowCtl.footprint(tabs = s.tab != null)

    /**
     * S01: a 20 x 20 cm sheet 0.6 m out, 20 deg below the eyes (yaw only, design `startupScreen`), with its ghost brush
     * and the panel key. v0.2.2 (QA #5 q5-1): kept clear of the window's estimated footprint — the window opens on the
     * line of sight, pitch included, so opened looking down it would sit on the sheet. Placed once; re-checked whenever
     * a fresh window estimate comes in (first open, a reopen) and moved aside only if that window would cover it.
     */
    private fun welcomeFrame(s: BtUiState): PaperFrame? {
        if (!hasHead) return null
        val est = windowEst(s)
        val cur = welcomeFrame
        if (cur != null && (est == null || WindowCtl.estimateEpoch == welcomeCheckedEpoch)) return cur
        val hand = s.prefs.hand
        if (est != null) welcomeCheckedEpoch = WindowCtl.estimateEpoch
        if (cur != null && est != null && !WindowFootprint.overlaps(est, WindowFootprint.subjectPoints(cur, hand, KEY_W_MM, KEY_H_MM))) {
            BtLog.i(BtLog.f("FRAME welcome sheet clear of window (pitch=%.0f), kept", est.pitchDeg))
            return cur
        }
        val (f, spot) = WindowFootprint.placeWelcome(est, pose.position, headYaw(pose), hand, KEY_W_MM, KEY_H_MM)
        welcomeFrame = f
        val clear = est?.let { !WindowFootprint.overlaps(it, WindowFootprint.subjectPoints(f, hand, KEY_W_MM, KEY_H_MM)) }
        BtLog.i(BtLog.f("FRAME welcome sheet at %s dist=%.2f down=%.0f turn=%.0f window=%s pitch=%s clear=%s", BtLog.pos(f.pose.center), spot.distM, spot.downDeg, spot.turnDeg, if (est != null) "est" else "none", est?.let { BtLog.f("%.0f", it.pitchDeg) } ?: "-", clear))
        return f
    }

    private fun gridOf(s: BtUiState, f: PaperFrame): CellGrid =
        if (s.screen == Screen.WELCOME) CellGrid(176f, 1, 1, s.prefs.hand, false) else CellGrid.layout(f.widthMm, f.heightMm, s.prefs.cellMm, s.prefs.hand)

    private fun render(s: BtUiState, now: Long, dt: Double) {
        val fr = frameRoot ?: return
        val m = materials ?: return
        val f = currentFrame(s)
        val writingVisible = f != null && !s.aligning && s.screen != Screen.LOST && s.screen != Screen.LOADING && s.screen != Screen.FIND_DESK && s.screen != Screen.NO_PERMISSION && s.screen != Screen.ALIGNED
        // virtual desk
        val d = s.desk
        // Watch views other than the desk lift the sheet off the desk: the virtual slab steps aside with them
        val sheetAway = s.watching && s.watch.view != io.embodit.brushtip.domain.WatchView.DESK
        if (d != null && f?.virtual == true && s.screen != Screen.WELCOME && !sheetAway) desk?.place(d.top, Quat4.fromBasis(Vec3(f.pose.right.x, 0f, f.pose.right.z), Vec3.UP, Vec3(-f.pose.away.x, 0f, -f.pose.away.z))) else desk?.hide()
        renderAlign(s)
        // Watch owns the paper while it is up: the write-along grid, demo cell and practice outline are hidden
        if (watch?.frame(s, if (hasHead) pose else null, now, dt, frozen) == true) {
            fr.on(false)
            lastStateScreen = s.screen
            return
        }
        if (f == null || !writingVisible && s.screen != Screen.PAPER_THERE && s.screen != Screen.ALIGNED) {
            fr.on(false)
            return
        }
        fr.setLocal(position = f.toWorld(Mm(0f, 0f)), rotation = paperRotation(f), scale = Vec3(0.001f, 0.001f, 0.001f))
        fr.on(true)
        val g = gridOf(s, f)
        paperQuad?.let { if (f.virtual) it.place(Vec3(0f, 0.05f, 0f), Vec3(f.widthMm, 1f, f.heightMm)) else it.show(false) }
        // grid
        val trace = s.screen == Screen.TRACE_IMAGE || s.screen == Screen.IMPORT
        val showGrid = !trace || s.import.grid
        val practiceIdx = if (s.screen == Screen.DONE && !s.paperFull) (s.progress.practiceCell - 1).coerceAtLeast(0) else s.progress.practiceCell
        gridQuad?.content(listOf(f.widthMm, f.heightMm, g, practiceIdx, !trace, showGrid)) { Overlays.grid(f, g, practiceIdx, !trace, showGrid) }
        gridQuad?.place(Vec3(0f, 0.2f, 0f), f.widthMm, f.heightMm)
        gridQuad?.opacity(if (s.screen == Screen.PAPER_THERE) 0.25f / 0.6f else 1f)
        gridQuad?.show(true)
        // imported page
        if (trace && (s.import.uri != null || s.import.sample)) {
            val ctx = appContext
            importQuad?.content(listOf(s.import.uri, s.import.sample, s.import.scalePct, f.widthMm, f.heightMm)) { ctx?.let { Overlays.imported(it, f, s.import.uri, s.import.sample, s.import.scalePct / 100f) } }
            importQuad?.place(Vec3(0f, 0.3f, 0f), f.widthMm, f.heightMm)
            importQuad?.show(true)
        } else importQuad?.show(false)
        // the demo cell
        val demo = g.demo
        demoRoot?.setLocal(position = Vec3(demo.center.x, 0f, -demo.center.y))
        val showDemo = s.screen != Screen.PAPER_THERE && !trace
        demoRoot?.on(showDemo || trace)
        writing(s, f, g, now, dt, showDemo && !trace)
        // practice cell outline (design `cells.practiceCell`) and the compare overlay (S10)
        renderPractice(s, g, now)
        brush?.opacity(brushOpacity(s, f, g))
        lastStateScreen = s.screen
    }

    /** The demonstration: player per (item, school, cell, hand, speed, stroke / auto, replay); idle hover otherwise. */
    private fun writing(s: BtUiState, f: PaperFrame, g: CellGrid, now: Long, dt: Double, show: Boolean) {
        val b = brush ?: return
        val welcome = s.screen == Screen.WELCOME
        val item = if (welcome) Item.char("永") else s.item
        val playing = welcome || s.screen == Screen.PRACTICE
        if (!show || item == null) {
            b.show(show && item == null && s.screen != Screen.PAPER_THERE)
            if (show) idleHover(b, g)
            inkQuad?.show(false)
            ribbon?.show(false)
            return
        }
        val school = s.school
        val auto = welcome || s.prefs.autoPlay
        val speed = if (welcome) Speed.NORMAL else s.prefs.speed
        val key = listOf(item.id, school.id, g.cellMm, s.prefs.hand, speed, if (auto) -1 else s.stroke, s.replayTick, welcome, Content.lib.size)
        if (key != wkey) {
            wkey = key
            paths = Content.paths(item, school, g.cellMm)
            val layer = InkLayer(paths)
            ink = layer
            player = if (paths.isEmpty()) null else Player(paths, speed, school.k, if (auto) -1 else s.stroke.coerceIn(paths.indices), layer)
            if (driverHand != s.prefs.hand || driver.hand != s.prefs.hand) {
                driverHand = s.prefs.hand
                driver = BrushDriver(s.prefs.hand)
            }
            player?.let { driver.reset(it.state) }
            inkTexVersion = -1
            BtLog.i("BRUSH player item=${item.id} school=${school.id} speed=$speed stroke=${if (auto) "auto" else s.stroke + 1} cell=${g.cellMm} loop=${player?.loopSeconds?.let { "%.2f".format(java.util.Locale.US, it) }}s")
        }
        val p = player ?: return
        val layer = ink ?: return
        val done = s.screen == Screen.DONE
        if (done) {
            // S10: the whole character stays written
            if (!layer.complete.all { it }) {
                paths.indices.forEach { layer.finish(it) }
            }
        } else if (playing && s.playing && !frozen) {
            p.advance(dt)
            val fin = p.takeFinished()
            for (i in fin) {
                val last = i == paths.size - 1
                BtController.onStrokeFinished(i, last)
                if (last) BtController.sound.done()
            }
        }
        val st = p.state
        val pose = driver.step(st, dt, paths.maxOfOrNull { it.maxW } ?: 6.0, speed, !s.playing || frozen || done)
        b.pose(if (done) hoverPose(g) else pose)
        b.show(true)
        // ink: finished strokes in the bitmap, the live one as a ribbon
        val complete = layer.complete.copyOf()
        val texKey = listOf(item.id, school.id, g.cellMm, complete.toList())
        if (texKey.hashCode() != inkTexVersion) {
            inkTexVersion = texKey.hashCode()
            val ps = paths
            val cell = g.cellMm
            inkQuad?.content(texKey) { Overlays.ink(ps, cell, complete) }
        }
        inkQuad?.place(Vec3(0f, 0.45f, 0f), g.cellMm, g.cellMm)
        inkQuad?.show(complete.any { it })
        val live = st.stroke
        if (!done && live in paths.indices && !layer.complete[live]) ribbon?.update(paths[live], layer.widths[live], layer.version, 0.55f) else ribbon?.show(false)
    }

    /** The brush resting above the demo cell centre (S07, S10, waiting): upright, 25 mm up. */
    private fun hoverPose(g: CellGrid): BrushDriver.Pose = BrushDriver.Pose(0.0, 0.0, 25.0, 0.0, doubleArrayOf(0.0, -1.0, 0.0), 0.0, 0.6, 0.0, 0.0)

    private fun idleHover(b: BrushView, g: CellGrid) {
        b.pose(hoverPose(g))
    }

    private fun renderPractice(s: BtUiState, g: CellGrid, now: Long) {
        val oq = outlineQuad ?: return
        val cq = compareQuad ?: return
        val item = s.item
        val cells = g.practice
        val welcome = s.screen == Screen.WELCOME
        if (item == null || welcome || cells.isEmpty() || s.screen == Screen.TRACE_IMAGE || s.screen == Screen.IMPORT || s.screen == Screen.PAPER_THERE) {
            oq.show(false)
            cq.show(false)
            return
        }
        val ps = Content.paths(item, s.school, g.cellMm)
        if (s.screen == Screen.DONE) {
            oq.show(false)
            val idx = if (s.paperFull) cells.size - 1 else (s.progress.practiceCell - 1).coerceAtLeast(0)
            val c = cells[idx.coerceIn(cells.indices)]
            if (lastStateScreen != Screen.DONE) compareStartMs = now
            if (s.compare) {
                cq.content(listOf("cmp", item.id, s.school.id, g.cellMm)) { Overlays.outline(ps, g.cellMm, Int.MAX_VALUE, 1f, 1f) }
                cq.place(Vec3(c.center.x, 0.35f, -c.center.y), g.cellMm, g.cellMm)
                // 60 % for 1.5 s, then 40 % (design `content.selfCompare`)
                cq.opacity(if (now - compareStartMs < 1500) 0.6f else 0.4f)
                cq.show(true)
            } else cq.show(false)
            return
        }
        cq.show(false)
        if (!s.prefs.traceOutline) {
            oq.show(false)
            return
        }
        val c = cells[s.progress.practiceCell.coerceIn(cells.indices)]
        val cur = if (s.prefs.autoPlay) Int.MAX_VALUE else s.stroke
        oq.content(listOf("tr", item.id, s.school.id, g.cellMm, cur)) { Overlays.outline(ps, g.cellMm, cur, 0.4f, 0.7f) }
        oq.place(Vec3(c.center.x, 0.35f, -c.center.y), g.cellMm, g.cellMm)
        oq.opacity(1f)
        oq.show(true)
    }

    /** Opacity setting, or 25 % while a brush point would cover the window or the stroke plate (design `panelGeometryCheck`). */
    private fun brushOpacity(s: BtUiState, f: PaperFrame, g: CellGrid): Float {
        val base = s.prefs.brushOpacity / 100f
        val bp = brush?.lastPose ?: return base
        val eye = pose.position
        val pts = brushWorldPoints(f, g, bp)
        val panels = ArrayList<PanelRect>()
        // the window's estimated footprint, pitch and system controls included (q5-1)
        windowEst(s)?.let { e -> panels += PanelRect(e.center + e.up * ((e.above - e.below) / 2), e.right, e.up, e.halfW, (e.above + e.below) / 2) }
        strokePlate?.takeIf { it.isShown }?.let { sp ->
            val yaw = Compass.yawOf(Vec3(sp.position.x - eye.x, 0f, sp.position.z - eye.z))
            panels += PanelRect.facing(sp.position, yaw, PanelSizes.STROKE_W * PanelSizes.PLATE_M_PER_DP / 2, STROKE_PLATE_H * PanelSizes.PLATE_M_PER_DP / 2, PlatePlacement.TILT_DEG)
        }
        val covered = panels.any { it.anyCovered(eye, pts) }
        return if (covered) 0.25f else base
    }

    /** Three points along the shaft (tip root, middle, top) in Stage metres. */
    private fun brushWorldPoints(f: PaperFrame, g: CellGrid, p: BrushDriver.Pose): List<Vec3> {
        val up = Vec3(-p.aD[0].toFloat(), -p.aD[1].toFloat(), -p.aD[2].toFloat())
        val tip = Vec3(p.ax.toFloat(), (p.h + 0.5).toFloat(), p.az.toFloat())
        val rot = paperRotation(f)
        val cell = Vec3(g.demo.center.x, 0f, -g.demo.center.y)
        return listOf(45f, 150f, 270f).map { l ->
            val local = cell + tip + up * l
            f.toWorld(Mm(0f, 0f)) + rot.rotate(local * 0.001f)
        }
    }

    // ---------------------------------------------------------------------------------- alignment visuals

    private fun renderAlign(s: BtUiState) {
        val a = s.align
        val d = a?.draft
        val lines = frameLines ?: return
        if ((s.screen == Screen.ALIGN || s.screen == Screen.REALIGN) && d != null) {
            val y = d.y + a.liftMm / 1000f + 0.001f
            val pts = d.points.map { it.at(y) }
            lines.begin()
            for (i in 0 until 4) lines.draw(pts[i], pts[(i + 1) % 4], 0.001f, Vec3.UP)
            lines.end()
            val next = d.nextCorner
            val pulse = (sin(SystemClock.elapsedRealtime() / 1000.0 * Math.PI * 2 / 1.2).toFloat() + 1f) / 2f
            corners.forEachIndexed { i, c -> c.place(pts[i], if (d.moved[i] && !a.realign) 2 else if (i == next && !a.realign) 1 else 0, pulse) }
            val cc = d.centroid.at(y)
            centerHandle?.place(cc + Vec3(0f, 0.001f, 0f), Vec3(0.02f, 1f, 0.02f))
        } else {
            lines.hideAll()
            corners.forEach { it.hide() }
            centerHandle?.show(false)
        }
    }

    // ---------------------------------------------------------------------------------- plates

    private fun stepPlates(s: BtUiState, now: Long) {
        val sp = strokePlate ?: return
        val hp = hintPlate ?: return
        val dpm = StageUi.plateDpM.takeIf { it > 0f } ?: 0.0008f
        val scale = PanelSizes.PLATE_M_PER_DP / dpm
        val eye = pose.position
        val f = s.frame
        // stroke plate: writing pages only, never while aligning (design `strokePlate.avoid`)
        val strokeWanted = f != null && !s.aligning && s.screen in setOf(Screen.PRACTICE, Screen.DONE, Screen.COPYBOOK, Screen.SETTINGS, Screen.CONFIRM, Screen.ANY_CHAR) && s.item != null
        // the Watch plate: beside the sheet, away from the writing hand, where the brush, the inkstone and the rest never are
        if (f != null && s.screen == Screen.WATCH && s.item != null && hasHead) {
            val (mm, up) = PlatePlacement.watchPlate(s.prefs.hand, PanelSizes.WATCH_W * PanelSizes.PLATE_M_PER_DP * 1000f, WATCH_PLATE_H * PanelSizes.PLATE_M_PER_DP * 1000f)
            watchPlate?.show(f.toWorld(mm, up), eye, PlatePlacement.TILT_DEG, scale)
        } else watchPlate?.hide()
        if (strokeWanted && hasHead) {
            val (mm, up) = PlatePlacement.strokePlate(f!!, s.prefs.hand, PanelSizes.STROKE_W * PanelSizes.PLATE_M_PER_DP * 1000f, STROKE_PLATE_H * PanelSizes.PLATE_M_PER_DP * 1000f)
            val at = f.toWorld(mm, up)
            sp.show(at, eye, PlatePlacement.TILT_DEG, scale)
        } else sp.hide()
        val keyFrame = if (s.aligning) s.align?.draft?.let { dr -> val pr = s.align.preset; PaperFrame(io.embodit.brushtip.domain.PaperFit.fitRigid(dr, pr.w, pr.h), pr.w, pr.h, s.align.liftMm) } else currentFrame(s)
        stepKeyPlate(s, keyFrame, eye, scale)
        // hint plate: loading / find desk ahead of the eyes; the alignment hint at the sheet's far edge
        val mode = when {
            s.headSample -> HintMode.LOOK_AHEAD
            s.screen == Screen.LOADING -> HintMode.LOADING
            s.screen == Screen.FIND_DESK -> HintMode.FIND_DESK
            s.aligning -> HintMode.ALIGN
            else -> HintMode.NONE
        }
        if (StageUi.hint != mode) StageUi.hint = mode
        if (mode == HintMode.NONE || !hasHead) {
            hp.hide()
            return
        }
        val alignFrame = s.align?.draft?.let { dr -> val pr = s.align.preset; PaperFrame(io.embodit.brushtip.domain.PaperFit.fitRigid(dr, pr.w, pr.h), pr.w, pr.h, s.align.liftMm) }
        if (mode == HintMode.ALIGN && alignFrame != null) {
            val (mm, up) = PlatePlacement.hintPlate(alignFrame, HINT_PLATE_H * PanelSizes.PLATE_M_PER_DP * 1000f)
            hp.show(alignFrame.toWorld(mm, up), eye, PlatePlacement.TILT_DEG, scale)
        } else {
            // 0.6 m ahead, 20 deg below the eyes, yaw only, placed where the head was when the mode began
            val yaw = headYaw(pose)
            val dir = Compass.dirOfYaw(yaw)
            val at = Vec3(eye.x + dir.x * 0.56f, eye.y - 0.2f, eye.z + dir.z * 0.56f)
            if (!hp.isShown || hp.position.distanceTo(at) > 0.4f) hp.show(at, eye, 0f, scale)
        }
    }

    /**
     * The panel key: on the paper / sheet frame by its far corner away from the writing hand; with no frame yet, in
     * front and below the eyes, placed once and moved back in front only if it has left the view. Shown on every
     * screen once the head is tracked, whatever way the head points.
     */
    private fun stepKeyPlate(s: BtUiState, f: PaperFrame?, eye: Vec3, scale: Float) {
        val kp = keyPlate ?: return
        if (!hasHead) return kp.hide()
        val wmm = PanelToggle.KEY_W_DP * PanelSizes.PLATE_M_PER_DP * 1000f
        val hmm = PanelToggle.KEY_H_DP * PanelSizes.PLATE_M_PER_DP * 1000f
        if (f != null) {
            val (mm, up) = PanelToggle.onFrame(f, s.prefs.hand, wmm, hmm, near = s.screen == Screen.WATCH)
            kp.show(f.toWorld(mm, up), eye, PlatePlacement.TILT_DEG, scale)
            keyFree = false
            return
        }
        val yaw = headYaw(pose)
        // q5-1: a fresh window estimate re-checks the free key; it moves only if that window would cover it
        val est = windowEst(s)
        val fresh = est != null && WindowCtl.estimateEpoch != keyCheckedEpoch
        if (est != null) keyCheckedEpoch = WindowCtl.estimateEpoch
        val wm = wmm / 1000f
        val hm = hmm / 1000f
        val covered = fresh && keyFree && kp.isShown && WindowFootprint.overlaps(est!!, WindowFootprint.freeKeyPoints(eye, kp.position, wm, hm))
        if (keyFree && kp.isShown && !covered && !PanelToggle.needsReplace(kp.position, eye, yaw)) return
        val at = WindowFootprint.placeFreeKey(est, eye, yaw, s.prefs.hand, wm, hm)
        kp.show(at, eye, 0f, scale)
        keyFree = true
        BtLog.i("PANEL key placed at=${BtLog.pos(at)} yaw=${"%.0f".format(java.util.Locale.US, yaw)} window=${if (est != null) "est" else "none"} covered=$covered")
    }

    private var keyFree = false

    fun onPlatePointer() {
        lastPlatePressMs = SystemClock.elapsedRealtime()
    }

    // ---------------------------------------------------------------------------------- gestures

    private fun cornerOf(e: Entity?): Int? {
        e ?: return null
        corners.forEach { if (it.owns(e)) return it.index }
        if (runCatching { e.getName() }.getOrNull() == "corner:center") return CENTER
        return null
    }

    fun onSpatialTap(value: SpatialTapValue) {
        val now = SystemClock.elapsedRealtime()
        val target = value.targetEntity
        val name = runCatching { target?.getName() }.getOrNull() ?: "none"
        if (lastPlatePressMs > 0 && now - lastPlatePressMs < 400) return BtLog.i("TAP ignored reason=plate target=$name")
        // a tap on the Watch brush = play / pause (the same event as the plate's key)
        if (watch?.owns(target) == true) return BtController.onEvent(io.embodit.brushtip.ui.Ev.Watch(io.embodit.brushtip.domain.WatchCmd.Toggle))
        val stage = toStage(value.position.x, value.position.y, value.position.z)
        val ray = controllers.ray() ?: stage?.let { p -> Ray(pose.position, (p - pose.position).normalized()) }
        val via = if (controllers.ray() != null) "ray" else "gaze"
        BtLog.i("TAP target=$name via=$via stage=${BtLog.pos(stage)}")
        tap(BtController.state.value, ray)
    }

    private fun tap(s: BtUiState, ray: Ray?) {
        ray ?: return
        when (s.screen) {
            Screen.DROP_FRAME -> {
                val hit = raycast(desks(), ray.origin, ray.dir)
                if (hit == null) {
                    BtLog.i("TAP drop: no desk under the ray")
                    return
                }
                BtController.onDrop(hit.point, pose.position)
            }
            Screen.ALIGN -> {
                // a pinch / trigger on the desk puts the next unplaced corner there
                val d = s.align?.draft ?: return
                val i = d.nextCorner ?: return
                val y = d.y
                if (abs(ray.dir.y) < 1e-3f) return
                val t = (y - ray.origin.y) / ray.dir.y
                if (t <= 0f || t > 3f) return
                val p = ray.origin + ray.dir * t
                BtLog.i("TAP corner ${i + 1} at ${BtLog.pos(p)}")
                BtController.onCorner(i, P2(p.x, p.z))
            }
            else -> Unit
        }
    }

    fun onSpatialDrag(phase: String, start: Offset3D?, value: SpatialDragValue) {
        val s = BtController.state.value
        // the Watch brush: drag = scrub through the current stroke (same spatial drag gesture as the corners)
        if (watch?.onDrag(phase, start, value, if (hasHead) pose else null) == true) return
        when (phase) {
            "start" -> {
                val c = cornerOf(value.targetEntity) ?: return
                val d = s.align?.draft ?: return
                drag = Drag(c, start, d.points)
                BtLog.i("DRAG start handle=${if (c == CENTER) "center" else (c + 1).toString()}")
            }
            "move" -> {
                val dg = drag ?: return
                val a = value.dragAmount
                // dragAmount is a per-event delta (SDK 6.1.9, D53): accumulate since the press
                // gate:allow drag-delta accumulated: the next line adds every event's dragAmount into dg.total (zeroed at the press)
                dg.total += Vec3(a.x, a.y, a.z)
                val d = s.align?.draft ?: return
                val target = dragTarget(dg, d.y) ?: return
                if (dg.handle == CENTER) {
                    val c0 = P2(dg.startDraft.sumOf { it.x.toDouble() }.toFloat() / 4f, dg.startDraft.sumOf { it.z.toDouble() }.toFloat() / 4f)
                    val delta = target - c0
                    val cur = d.centroid
                    BtController.onDraftMove(P2(c0.x + delta.x - cur.x, c0.z + delta.z - cur.z))
                } else BtController.onCorner(dg.handle, target)
            }
            "end", "cancel" -> {
                drag?.let { BtLog.i("DRAG end handle=${it.handle}") }
                drag = null
            }
        }
    }

    /** Where the dragged handle goes: the controller ray on the desk plane, else the hand's movement x 2 (eye-hand). */
    private fun dragTarget(dg: Drag, y: Float): P2? {
        val r = controllers.ray()
        if (r != null && abs(r.dir.y) > 1e-3f) {
            val t = (y - r.origin.y) / r.dir.y
            if (t > 0f && t < 3f) return P2.of(r.origin + r.dir * t)
        }
        val sp = dg.startPx ?: return null
        val p0 = toStage(sp.x, sp.y, sp.z) ?: return null
        val p1 = toStage(sp.x + dg.total.x, sp.y + dg.total.y, sp.z + dg.total.z) ?: return null
        val hand = (p1 - p0) * HAND_GAIN
        val origin = if (dg.handle == CENTER) P2(dg.startDraft.sumOf { it.x.toDouble() }.toFloat() / 4f, dg.startDraft.sumOf { it.z.toDouble() }.toFloat() / 4f) else dg.startDraft[dg.handle]
        return P2(origin.x + hand.x, origin.z + hand.z)
    }

    private fun toStage(x: Float, y: Float, z: Float): Vec3? {
        val c = content ?: return null
        val root = stageRoot ?: return null
        return runCatching {
            val local = c.convertPosition(Vector3(x, y, z), ViewCoordinateSpace.Local, c.localSpatialCoordinateSpace)
            val world = contentProbe?.convertPositionTo(local, null) ?: return null
            root.convertPositionFrom(world, null).domain()
        }.getOrNull()
    }

    // ---------------------------------------------------------------------------------- debug seams

    /** Debug `trigger`: a tap along the current (stand-in) ray. */
    fun debugTrigger(): String {
        val r = aimRay() ?: return "no ray"
        tap(BtController.state.value, r)
        return "trigger along ${BtLog.pos(r.dir)}"
    }

    fun headPose(): HeadPose? = if (hasHead) pose else null

    fun dumpLines(): List<String> {
        val out = ArrayList<String>()
        val st = player?.state
        val bp = brush?.lastPose
        out += BtLog.f("DUMP head=%s yaw=%.1f pitch=%.1f window=%s openedYaw=%s dpM=%.5f", BtLog.pos(pose.position), headYaw(pose), pitchDeg(pose), WindowCtl.panelState, WindowCtl.openedYaw, WindowCtl.dpM)
        if (st != null) out += BtLog.f("DUMP brush phase=%s stroke=%d s=%.2f x=%.2f z=%.2f w=%.2f env=%.2f h=%.2f lean=%.1f p=%.2f tilt=%.1f sink=%.2f wC=%.2f frozen=%s loop=%.2fs", st.phase, st.stroke + 1, st.s, st.x, st.z, st.w, st.env, st.h, st.lean, bp?.p ?: 0.0, bp?.tiltDeg ?: 0.0, bp?.d ?: 0.0, bp?.wC ?: 0.0, frozen, player?.loopSeconds ?: 0.0)
        player?.phaseDurations()?.let { pd -> out += "DUMP phases " + pd.entries.joinToString(" ") { "${it.key}=${"%.3f".format(java.util.Locale.US, it.value)}" } }
        ink?.let { l -> out += "DUMP ink version=${l.version} complete=${l.complete.joinToString("") { if (it) "1" else "0" }} inkedMm=" + l.paths.indices.joinToString(",") { "%.1f".format(java.util.Locale.US, l.inked(it)) } }
        out += "DUMP plates watch=${watchPlate?.isShown} at=${BtLog.pos(watchPlate?.position)} stroke=${strokePlate?.isShown} at=${BtLog.pos(strokePlate?.position)} hint=${hintPlate?.isShown} mode=${StageUi.hint} at=${BtLog.pos(hintPlate?.position)} key=${keyPlate?.isShown} at=${BtLog.pos(keyPlate?.position)} plateDpM=${StageUi.plateDpM}"
        watch?.takeIf { it.active }?.let { out += it.dumpLines() }
        out += "DUMP planes=${BtController.planes.all.size} desks=${desks().map { it.label }} aim=${BtLog.pos(aimHit)}"
        return out
    }

    companion object {
        const val STROKE_PLATE = "strokePlate"
        const val HINT_PLATE = "hintPlate"
        const val WATCH_PLATE = "watchPlate"
        const val KEY_PLATE = "panelKey"
        /** The stroke plate is 152 dp high (deviation: two rows of 64 dp keys do not fit in the design's 120 dp). */
        const val STROKE_PLATE_H = 152f
        const val HINT_PLATE_H = 88f
        /** The Watch plate: the same attachment, wider for five keys in a row. */
        const val WATCH_PLATE_H = 152f
        private const val CENTER = 99
        private const val LOG_EVERY_MS = 10_000L
        private const val HEAD_TIMEOUT_MS = 2000L
        private const val HAND_GAIN = 2f
        private const val LIGHT_LUX = 5000f
        /** The system opens the Planar window about 1.75 m ahead on SDK 6.1 (factory measurement). */
        /** The panel key plate in mm (PanelToggle dp at the plates' 0.5 mm / dp). */
        private val KEY_W_MM = PanelToggle.KEY_W_DP * PanelSizes.PLATE_M_PER_DP * 1000f
        private val KEY_H_MM = PanelToggle.KEY_H_DP * PanelSizes.PLATE_M_PER_DP * 1000f
    }
}
