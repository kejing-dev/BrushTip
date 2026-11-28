package io.embodit.brushtip.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.embodit.brushtip.data.AnchorOutcome
import io.embodit.brushtip.domain.AnchorPose
import io.embodit.brushtip.domain.CellGrid
import io.embodit.brushtip.domain.CornerDraft
import io.embodit.brushtip.domain.FrameSnap
import io.embodit.brushtip.domain.Hand
import io.embodit.brushtip.domain.Item
import io.embodit.brushtip.domain.Lessons
import io.embodit.brushtip.domain.Mode
import io.embodit.brushtip.domain.P2
import io.embodit.brushtip.domain.PaperFit
import io.embodit.brushtip.domain.PaperFrame
import io.embodit.brushtip.domain.PracticeCell
import io.embodit.brushtip.domain.PaperPose
import io.embodit.brushtip.domain.Quat4
import io.embodit.brushtip.domain.School
import io.embodit.brushtip.domain.SheetPreset
import io.embodit.brushtip.domain.Speed
import io.embodit.brushtip.domain.Vec3
import io.embodit.brushtip.domain.WatchCmd
import io.embodit.brushtip.domain.WatchFlow
import io.embodit.brushtip.domain.WatchProgress
import io.embodit.brushtip.domain.WatchState
import io.embodit.brushtip.domain.WatchView
import io.embodit.brushtip.domain.ink.WorkEntry
import io.embodit.brushtip.domain.yawOf
import io.embodit.brushtip.platform.Advance
import io.embodit.brushtip.platform.BtLog
import io.embodit.brushtip.platform.FrameRec
import io.embodit.brushtip.platform.Lang
import io.embodit.brushtip.platform.Prefs
import io.embodit.brushtip.platform.Progress
import io.embodit.brushtip.platform.Sound
import io.embodit.brushtip.platform.SpatialDataPermission
import io.embodit.brushtip.platform.Store
import io.embodit.brushtip.platform.Volume
import io.embodit.brushtip.domain.ink.SealName
import io.embodit.brushtip.domain.ink.SealStamp
import io.embodit.brushtip.domain.WatchSession
import io.embodit.brushtip.platform.WorksStore
import io.embodit.brushtip.platform.anchor.WorldAnchorGateway
import io.embodit.brushtip.platform.sense.PlaneTracker
import io.embodit.brushtip.ui.window.WindowCtl
import java.util.Locale
import kotlin.random.Random
import kotlin.system.exitProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The design's 19 states (design `states[]`) plus the two of the Watch mode (v0.2: S21 the brush writes by itself, S22
 * the saved sheets); [id] is the design id used by logs and the debug broadcast.
 */
enum class Screen(val id: String) {
    LOADING("S00"), WELCOME("S01"), FIND_DESK("S02"), DROP_FRAME("S03"), ALIGN("S04"), ALIGNED("S06"),
    COPYBOOK("S07"), PRACTICE("S09"), DONE("S10"), ANY_CHAR("S11"), IMPORT("S12"), SETTINGS("S13"), CONFIRM("S14"),
    PAPER_THERE("S15"), VIRTUAL_DESK("S16"), LOST("S17"), NO_PERMISSION("S18"), REALIGN("S19"), TRACE_IMAGE("S20"),
    WATCH("S21"), WORKS("S22");

    companion object {
        fun byId(id: String): Screen? = values().firstOrNull { it.id.equals(id, true) || it.name.equals(id, true) }
    }
}

enum class Tab(val id: String) { PRACTICE("practice"), COPYBOOK("copybook"), SETTINGS("settings") }

enum class Confirm { CLEAR, EXIT }

/** The drop / four-corner alignment in progress (S03 / S04 / S19). */
data class AlignState(
    val preset: SheetPreset = SheetPreset.A4,
    val draft: CornerDraft? = null,
    val liftMm: Float = 0f,
    val realign: Boolean = false,
    /** The frame before this alignment (re-align snap target; cancel returns to it). */
    val previous: PaperFrame? = null,
)

/** The virtual desk (S16): centre of its top in Stage metres, heading of its far edge. */
data class VDesk(val top: Vec3, val yaw: Float)

/** The copybook image (S12 / S20, design `content.importImage`). */
data class ImportState(val uri: String? = null, val scalePct: Int = 100, val grid: Boolean = true, val offsetMm: P2 = P2.ZERO, val sample: Boolean = false)

data class BtUiState(
    val screen: Screen = Screen.LOADING,
    /** Where cancel / continue goes back to (design `stateModel.returnTo`). */
    val returnTo: Screen? = null,
    val prefs: Prefs = Prefs(),
    val progress: Progress = Progress(),
    val frame: PaperFrame? = null,
    val savedFrame: PaperFrame? = null,
    val desk: VDesk? = null,
    val deskSeen: Boolean = false,
    val align: AlignState? = null,
    val item: Item? = null,
    val stroke: Int = 0,
    val playing: Boolean = true,
    val more: Boolean = false,
    val setIndex: Int = 0,
    val schoolPicker: Boolean = false,
    val settingsSub: Char? = null,
    val confirm: Confirm? = null,
    val compare: Boolean = true,
    val paperFull: Boolean = false,
    val anyText: String = "",
    /** The name being typed for the seal (S22), and a counter that goes up when the saved pictures were re-sealed. */
    val sealText: String = "",
    val sealRev: Int = 0,
    val sealBusy: Boolean = false,
    val anyMissing: String? = null,
    val todayPick: String? = null,
    val import: ImportState = ImportState(),
    val permissionDenied: Int = 0,
    val lostSinceMs: Long = 0L,
    val anchorBehind: Boolean = false,
    val headSample: Boolean = false,
    /** Bumped on replay / restart so the scene rebuilds its player even when nothing else changed. */
    val replayTick: Int = 0,
    val anchorSaving: Boolean = false,
    /** Watch mode (S21): the read-outs of the self-writing brush and its switches. */
    val watch: WatchState = WatchState(),
    /** Saved sheets (S22), newest first; [workAsk] = [删除] was tapped once and waits for the second tap. */
    val works: List<WorkEntry> = emptyList(),
    val workIndex: Int = 0,
    val workAsk: Boolean = false,
    val workNote: WorkNote? = null,
) {
    /** How items open and what the practice tab shows: the mode used last (persisted). */
    val mode: Mode
        get() = if (prefs.mode == Mode.WRITE.name) Mode.WRITE else Mode.WATCH

    /** The Watch sheet is in the scene (S22 keeps it: [返回] finds the sheet as it was). */
    val watching: Boolean
        get() = screen == Screen.WATCH || screen == Screen.WORKS

    val school: School
        get() = School.byId(prefs.school)

    val grid: CellGrid?
        get() = frame?.let { CellGrid.layout(it.widthMm, it.heightMm, prefs.cellMm, prefs.hand) }

    val strokeCount: Int
        get() = item?.let { Content.paths(it, school, prefs.cellMm).size } ?: 0

    /** Speed in force: the setting, but the basic-strokes set defaults to slow (design `content.sets[basics]`). */
    val speed: Speed
        get() = prefs.speed

    /** Which tab is lit; null on pages without the TabBar (design `tabBarRule`, M6). */
    val tab: Tab?
        get() = when (screen) {
            Screen.COPYBOOK -> if (schoolPicker) null else Tab.COPYBOOK
            Screen.PRACTICE -> if (more) null else Tab.PRACTICE
            Screen.DONE, Screen.TRACE_IMAGE, Screen.WATCH -> Tab.PRACTICE
            Screen.SETTINGS -> if (settingsSub == null) Tab.SETTINGS else null
            else -> null
        }

    /** The scene shows the ghost brush and the cells. */
    val showsWriting: Boolean
        get() = screen in setOf(Screen.COPYBOOK, Screen.PRACTICE, Screen.DONE, Screen.ANY_CHAR, Screen.IMPORT, Screen.SETTINGS, Screen.CONFIRM, Screen.TRACE_IMAGE, Screen.VIRTUAL_DESK, Screen.WATCH)

    val aligning: Boolean
        get() = screen == Screen.DROP_FRAME || screen == Screen.ALIGN || screen == Screen.REALIGN

    fun line(): String =
        "screen=${screen.id} item=${item?.id} stroke=${stroke + 1}/$strokeCount playing=$playing speed=${prefs.speed} school=${prefs.school} hand=${prefs.hand} more=$more set=$setIndex picker=$schoolPicker sub=$settingsSub confirm=$confirm frame=${frame?.let { String.format(Locale.US, "%.0fx%.0f%s", it.widthMm, it.heightMm, if (it.virtual) " virtual" else "") }} cell=${grid?.let { "${it.cellMm.toInt()}mm ${it.cols}x${it.rows}" }} practiceCell=${progress.practiceCell} full=$paperFull lang=${prefs.lang} mode=$mode" + (if (watching) " " + watch.line() + " works=${works.size} work=${workIndex + 1}" else "")
}

/** One line under the saved sheet (S22). */
enum class WorkNote { EXPORTED, EXPORT_FAILED, DELETED, SEAL_SET, SEAL_SET_SOME, SEAL_EMPTY }

sealed interface Ev {
    data class GoTab(val tab: Tab) : Ev
    object Start : Ev
    object TryVirtual : Ev
    object UseVirtual : Ev
    data class Preset(val p: SheetPreset) : Ev
    object AlignDone : Ev
    object AlignRedo : Ev
    object AlignCancel : Ev
    data class Lift(val dMm: Float) : Ev
    data class PickSet(val index: Int) : Ev
    object OpenSchools : Ev
    data class PickSchool(val id: String?) : Ev
    data class OpenItem(val item: Item) : Ev
    object StartSet : Ev
    object Replay : Ev
    object PlayPause : Ev
    object Next : Ev
    object Prev : Ev
    data class GoStroke(val index: Int) : Ev
    data class More(val open: Boolean) : Ev
    data class SetSpeed(val speed: Speed) : Ev
    data class SetOutline(val on: Boolean) : Ev
    data class SetAutoPlay(val on: Boolean) : Ev
    data class SetMuted(val on: Boolean) : Ev
    object Written : Ev
    object Again : Ev
    object NextItem : Ev
    object BackToCopybook : Ev
    data class SetCompare(val on: Boolean) : Ev
    object PaperBack : Ev
    object Realign : Ev
    object Reposition : Ev
    object HaveRealPaper : Ev
    object AnyCharOpen : Ev
    data class AnyText(val text: String) : Ev
    object AnySubmit : Ev
    object Today : Ev
    data class Recent(val ch: String) : Ev
    object ImportOpen : Ev
    object ImportPick : Ev
    data class ImportScale(val d: Int) : Ev
    data class ImportGrid(val on: Boolean) : Ev
    object ImportUse : Ev
    data class SettingsSub(val sub: Char?) : Ev
    data class CellSize(val dMm: Float) : Ev
    data class SetHand(val hand: Hand) : Ev
    data class SetAdvance(val a: Advance) : Ev
    data class SetOpacity(val pct: Int) : Ev
    data class SetVolume(val v: Volume?) : Ev
    data class SetLang(val lang: Lang) : Ev
    object Recall : Ev
    object ClearAsk : Ev
    object ExitAsk : Ev
    object ConfirmCancel : Ev
    object ConfirmYes : Ev
    object PaperStill : Ev
    data class DeskHeight(val dCm: Int) : Ev
    data class DeskTurn(val dDeg: Float) : Ev
    object DeskToMe : Ev
    object DeskContinue : Ev
    object Grant : Ev
    data class Background(val on: Boolean) : Ev

    /** Opens [item] in a given mode: [跟着写 ›] on S21, [看示范] on S09 (and the debug `item` / `watch`). */
    data class OpenIn(val item: Item, val mode: Mode) : Ev

    /** A transport key of the Watch plate. */
    data class Watch(val cmd: WatchCmd) : Ev

    /** The speed key: null = the next of 1 / 0.5 / 0.25. */
    data class WatchSpeed(val speed: Float?) : Ev

    /** The view key: null = the next of desk / top / side / close. */
    data class WatchSetView(val view: WatchView?) : Ev
    data class WatchCurves(val on: Boolean) : Ev
    data class WatchNumbers(val on: Boolean) : Ev
    data class SealText(val text: String) : Ev
    object SealApply : Ev
    object WorksOpen : Ev
    object WorksBack : Ev
    data class WorkStep(val d: Int) : Ev
    object WorkExport : Ev
    object WorkDelete : Ev
}

/**
 * The process-level store and state machine (native-window-move §3.4: the Stage and the main window read the same
 * [state]). Window keys, plate keys, scene callbacks and the debug receiver all come in through [onEvent] / `on*`.
 * Main thread only.
 */
object BtController {
    private val _state = MutableStateFlow(BtUiState())
    val state: StateFlow<BtUiState> = _state

    var activity: Activity? = null
    private var appContext: Context? = null
    private var store: Store? = null
    val sound = Sound()
    val anchors = WorldAnchorGateway()
    val planes = PlaneTracker()
    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    private var started = false
    private var deskTimer: Job? = null
    private var alignedJob: Job? = null
    private var savedRec: FrameRec? = null
    private var sessionAnchor: String? = null
    private var worksStore: WorksStore? = null
    private val watchCmds = ArrayList<WatchCmd>()

    /** Head pose for the yaw-only placements (virtual desk, welcome demo); null while not tracked. */
    var headProvider: (() -> io.embodit.brushtip.domain.HeadPose?)? = null

    /** The scene's tracker release on quit. */
    var quitHook: (() -> Unit)? = null

    private fun set(f: (BtUiState) -> BtUiState) {
        val before = _state.value
        var after = f(before)
        // q2-3: whatever changed the sheet (alignment, virtual desk, cell size, hand), the practice pointer stays on it
        val cells = after.grid?.practice?.size
        if (cells != null && cells > 0 && PracticeCell.fit(after.progress.practiceCell, cells) != after.progress.practiceCell) {
            BtLog.i("PROGRESS practice cell ${after.progress.practiceCell + 1} outside the sheet's $cells cells -> 1")
            after = after.copy(progress = after.progress.copy(practiceCell = 0))
            store?.saveProgress(after.progress)
        }
        _state.value = after
        if (before.screen != after.screen || before.settingsSub != after.settingsSub || before.more != after.more || before.schoolPicker != after.schoolPicker || before.confirm != after.confirm) {
            BtLog.i("STATE ${before.screen.id} -> ${after.screen.id} ${after.line()}")
        }
    }

    // ============================================================================================ start

    fun start(context: Context) {
        activity = findActivity(context) ?: activity
        if (started) return
        started = true
        appContext = context.applicationContext
        val st = Store(context.applicationContext)
        store = st
        worksStore = WorksStore(context.applicationContext)
        val prefs = st.prefs()
        SealMaker.use(prefs.sealName)
        val progress = st.progress()
        savedRec = st.frame()
        sound.start(context.applicationContext)
        sound.setLevel(prefs.muted, prefs.volume)
        anchors.start()
        _state.value = BtUiState(prefs = prefs, progress = progress, compare = true)
        scope.launch {
            withContext(Dispatchers.IO) {
                Content.load(context.applicationContext)
                Content.warm(School.byId(prefs.school))
                // the school picker draws 永 in all four schools: build those off the main thread too
                School.ALL.forEach { Content.styled(io.embodit.brushtip.domain.Item.char("大"), it) }
            }
            BtLog.i("STATE content ready")
            set { it.copy(replayTick = it.replayTick + 1) }
        }
        BtLog.i("STATE start prefs=$prefs saved=${savedRec != null}")
    }

    /** The scene has a valid head pose (S00 exit, design `container.lifecycle`). */
    fun onHeadReady() {
        if (_state.value.screen != Screen.LOADING) return
        val rec = savedRec
        if (rec == null) {
            go(Screen.WELCOME)
            return
        }
        scope.launch {
            val frame = restoreFrame(rec)
            if (frame == null) {
                BtLog.i("ANCHOR restore: nothing found -> S01")
                go(Screen.WELCOME)
                return@launch
            }
            val head = headProvider?.invoke()
            val behind = head?.let { h -> PlacementCheck.behind(h, frame.pose.center) } ?: false
            BtLog.i(BtLog.f("ANCHOR restored frame center=%s behind=%s", BtLog.pos(frame.pose.center), behind))
            set { it.copy(savedFrame = frame, frame = frame, anchorBehind = behind) }
            go(Screen.PAPER_THERE)
        }
    }

    private suspend fun restoreFrame(rec: FrameRec): PaperFrame? {
        val id = rec.anchorId ?: return null
        var found: io.embodit.brushtip.data.AnchorRecord? = null
        for (attempt in 0 until 3) {
            when (val r = anchors.loadAll()) {
                is AnchorOutcome.Ok -> {
                    found = r.value.firstOrNull { it.id == id }
                    break
                }
                is AnchorOutcome.Failed -> {
                    BtLog.w("ANCHOR load failed code=${r.code} ${r.message} try=$attempt")
                    if (r.code == -6 || r.code == -5) delay(500) else break
                }
            }
        }
        val a = found ?: return null
        sessionAnchor = a.id
        val ap = AnchorPose(a.pose.position, a.pose.rotation)
        val savedAnchor = rec.anchorPos?.let { p -> rec.anchorRot?.let { q -> AnchorPose(Vec3(p[0], p[1], p[2]), Quat4(q[0], q[1], q[2], q[3])) } }
        // the frame was saved in the anchor's space: re-express it with the anchor's current pose
        val local = Vec3(rec.cx, rec.cy, rec.cz)
        val center = ap.toWorld(local)
        val yawShift = if (savedAnchor != null) headingOf(ap.rotation) - headingOf(savedAnchor.rotation) else 0f
        return PaperFrame(PaperPose(center, rec.yaw + yawShift), rec.widthMm, rec.heightMm, rec.liftMm)
    }

    private fun headingOf(q: Quat4): Float {
        val f = q.rotate(Vec3(0f, 0f, 1f))
        return yawOf(P2(f.x, f.z))
    }

    // ============================================================================================ navigation

    fun go(screen: Screen) {
        // D58: plane detection only with SPATIAL_DATA; the page asks for it and ON_RESUME brings the target back
        if (screen in PLANE_SCREENS && !SpatialDataPermission.granted(appContext)) {
            askSpatialData(screen)
            return
        }
        if (screen == Screen.WATCH) ensureFrame()
        set { s ->
            var n = s.copy(screen = screen)
            // S21 from anywhere but S22: the scene builds a new sheet, so the read-outs start over
            if (screen == Screen.WATCH && !s.watching) {
                watchCmds.clear()
                n = n.copy(watch = WatchFlow.fresh(n.watch))
            }
            if (screen != Screen.WORKS) n = n.copy(workAsk = false, workNote = null)
            if (screen != Screen.SETTINGS && screen != Screen.CONFIRM) n = n.copy(settingsSub = null, confirm = null)
            if (screen != Screen.COPYBOOK) n = n.copy(schoolPicker = false)
            if (screen != Screen.PRACTICE) n = n.copy(more = false)
            n
        }
        planesFor(screen)
        if (screen == Screen.FIND_DESK) startDeskTimer()
    }

    private val PLANE_SCREENS = setOf(Screen.FIND_DESK, Screen.DROP_FRAME, Screen.ALIGN, Screen.REALIGN)
    private var permTarget: Screen? = null
    private var permAsked = false

    private fun askSpatialData(target: Screen) {
        permTarget = target
        BtLog.i("PERM spatial data missing before ${target.id} -> S18 (denied=${_state.value.permissionDenied})")
        go(Screen.NO_PERMISSION)
        if (_state.value.permissionDenied <= 1) permAsked = SpatialDataPermission.request(activity)
        startPermPoll()
    }

    private var permPoll: Job? = null

    /**
     * q3-1 (D58): in Shared / Full Space the system settings open as another window and this app gets no ON_PAUSE /
     * ON_RESUME, so the permission page looks once a second while it is showing and carries on the moment the grant arrives.
     */
    private fun startPermPoll() {
        permPoll?.cancel()
        permPoll = scope.launch {
            while (PermPoll.keepLooking(_state.value.screen == Screen.NO_PERMISSION)) {
                delay(PermPoll.INTERVAL_MS)
                if (PermPoll.advance(_state.value.screen == Screen.NO_PERMISSION, SpatialDataPermission.granted(appContext))) {
                    BtLog.i("PERM poll: granted while on S18")
                    recheckPermissions()
                }
            }
        }
    }

    /** ON_RESUME (and [授权] after the system prompt): granted now -> carry on to where the user was going. */
    fun recheckPermissions() {
        val s = _state.value
        if (s.screen != Screen.NO_PERMISSION) return
        if (SpatialDataPermission.granted(appContext)) {
            val to = permTarget ?: Screen.FIND_DESK
            BtLog.i("PERM spatial data granted -> ${to.id}")
            permTarget = null
            permAsked = false
            set { it.copy(permissionDenied = 0) }
            go(to)
        } else if (permAsked) {
            permAsked = false
            set { it.copy(permissionDenied = it.permissionDenied + 1) }
            BtLog.i("PERM spatial data still missing (denied=${_state.value.permissionDenied})")
        }
    }

    private fun planesFor(screen: Screen) {
        val want = screen == Screen.FIND_DESK || screen == Screen.DROP_FRAME || screen == Screen.ALIGN || screen == Screen.REALIGN
        if (want) planes.start { onPlanes() } else planes.stop()
    }

    private fun startDeskTimer() {
        deskTimer?.cancel()
        deskTimer = scope.launch {
            delay(DESK_WAIT_MS)
            if (_state.value.screen == Screen.FIND_DESK) {
                BtLog.i("PLANE no desk after ${DESK_WAIT_MS} ms -> virtual desk (D7)")
                toVirtualDesk(_state.value.returnTo)
            }
        }
    }

    /** Planes changed (plane tracking on): a desk ends S02. */
    fun onPlanes() {
        val headY = headProvider?.invoke()?.position?.y
        val desks = io.embodit.brushtip.domain.Desks.desks(planes.all, headY)
        val seen = desks.isNotEmpty()
        if (seen != _state.value.deskSeen) set { it.copy(deskSeen = seen) }
        if (seen && _state.value.screen == Screen.FIND_DESK) {
            deskTimer?.cancel()
            BtLog.i("PLANE desk found ${desks.first().label} -> S03")
            set { it.copy(align = AlignState(preset = it.align?.preset ?: SheetPreset.A4, previous = it.frame?.takeIf { f -> !f.virtual })) }
            go(Screen.DROP_FRAME)
        }
    }

    // ============================================================================================ scene callbacks

    /** S03: a pinch / trigger on the desk drops the frame there, its long side along the line of sight (T1). */
    fun onDrop(center: Vec3, viewer: Vec3) {
        val s = _state.value
        if (s.screen != Screen.DROP_FRAME) return
        val a = s.align ?: AlignState()
        val away = P2(center.x - viewer.x, center.z - viewer.z).let { if (it.length < 1e-3f) P2(0f, -1f) else it.normalized() }
        var pose = PaperPose(center, yawOf(away))
        a.previous?.let { prev -> FrameSnap.snap(pose, prev.pose)?.let { pose = it } }
        val draft = CornerDraft.of(pose, a.preset.w, a.preset.h)
        BtLog.i(BtLog.f("ALIGN drop center=%s yaw=%.1f preset=%s", BtLog.pos(center), Math.toDegrees(pose.yaw.toDouble()), a.preset))
        sound.tick()
        set { it.copy(align = a.copy(draft = draft)) }
        go(Screen.ALIGN)
    }

    fun onCorner(i: Int, p: P2) {
        val a = _state.value.align ?: return
        val d = a.draft ?: return
        var nd = if (a.preset == SheetPreset.CUSTOM) d.with(i, p) else d.with(i, p)
        set { it.copy(align = a.copy(draft = nd)) }
    }

    /** The centre handle drags the whole frame (T2). */
    fun onDraftMove(delta: P2) {
        val a = _state.value.align ?: return
        val d = a.draft ?: return
        set { it.copy(align = a.copy(draft = d.shifted(delta))) }
    }

    fun onDraftTurn(dYaw: Float) {
        val a = _state.value.align ?: return
        val d = a.draft ?: return
        set { it.copy(align = a.copy(draft = d.turned(dYaw))) }
    }

    /** The ghost brush finished a stroke; [last] = the character's last stroke (watched, design `content.progress`). */
    fun onStrokeFinished(index: Int, last: Boolean) {
        val s = _state.value
        val item = s.item ?: return
        if (s.screen != Screen.PRACTICE) return
        if (last && !s.progress.of(item.id).watched && (index == s.stroke || s.prefs.autoPlay)) {
            updateProgress { it.with(item.id) { p -> p.copy(watched = true) } }
            BtLog.i("PROGRESS watched ${item.id}")
        }
    }

    fun onLost(lost: Boolean) {
        val s = _state.value
        if (lost && s.screen != Screen.LOST && s.frame != null && !s.frame.virtual && s.showsWriting) {
            set { it.copy(returnTo = it.screen, lostSinceMs = SystemClock.elapsedRealtime()) }
            go(Screen.LOST)
        } else if (!lost && s.screen == Screen.LOST) {
            go(s.returnTo ?: Screen.COPYBOOK)
        }
    }

    fun onHeadSample(position: Vec3, yawDeg: Float) {
        set { it.copy(headSample = false) }
        placeDesk(position, yawDeg)
    }

    fun onImportPicked(uri: String?) {
        if (uri == null) {
            BtLog.i("IMPORT picker cancelled -> S07")
            go(Screen.COPYBOOK)
            return
        }
        set { it.copy(import = it.import.copy(uri = uri, sample = false)) }
        go(Screen.IMPORT)
    }

    // ============================================================================================ events

    fun onEvent(e: Ev) {
        val s = _state.value
        BtLog.i("UI ${e.javaClass.simpleName} ${if (e is Ev.GoTab) e.tab else ""}".trim())
        when (e) {
            is Ev.GoTab -> when (e.tab) {
                Tab.COPYBOOK -> go(Screen.COPYBOOK)
                Tab.SETTINGS -> go(Screen.SETTINGS)
                Tab.PRACTICE -> if (s.item == null) openItem(firstUnpracticed(Lessons.SETS[s.setIndex.coerceIn(0, Lessons.SETS.size - 1)].items) ?: Lessons.ALL.first()) else go(returnScreen(s))
            }
            Ev.Start -> {
                set { it.copy(returnTo = null, align = AlignState()) }
                go(Screen.FIND_DESK)
            }
            // S01 [先看看]: the virtual desk, then Watch on 永 (v0.2)
            Ev.TryVirtual, Ev.UseVirtual -> toVirtualDesk(if (s.screen == Screen.SETTINGS) returnScreen(s) else if (e == Ev.TryVirtual && s.screen == Screen.WELCOME) Screen.WATCH else s.returnTo)
            is Ev.Preset -> {
                val a = s.align ?: AlignState()
                // a size change after the drop re-sizes the frame around its centre
                val d = a.draft?.let { CornerDraft.of(PaperFit.fitRigid(it, a.preset.w, a.preset.h), e.p.w, e.p.h) }
                set { it.copy(align = a.copy(preset = e.p, draft = d)) }
            }
            Ev.AlignDone -> alignDone()
            Ev.AlignRedo -> {
                set { it.copy(align = it.align?.copy(draft = null)) }
                go(Screen.DROP_FRAME)
            }
            Ev.AlignCancel -> {
                val prev = s.align?.previous
                set { it.copy(align = null, frame = prev ?: it.frame) }
                go(s.returnTo ?: if (prev != null) Screen.COPYBOOK else Screen.WELCOME)
            }
            is Ev.Lift -> s.align?.let { a -> set { it.copy(align = a.copy(liftMm = (a.liftMm + e.dMm).coerceIn(-PaperFrame.LIFT_MAX_MM, PaperFrame.LIFT_MAX_MM))) } }
            is Ev.PickSet -> {
                set { it.copy(setIndex = e.index.coerceIn(0, Lessons.SETS.size)) }
                // a stele set is written in its own school (q3-3 / q3-4): the school key shows the change
                Lessons.SETS.getOrNull(e.index)?.school?.takeIf { it != s.prefs.school }?.let { id -> onEvent(Ev.PickSchool(id)) }
            }
            Ev.OpenSchools -> set { it.copy(schoolPicker = true) }
            is Ev.PickSchool -> {
                if (e.id != null && e.id != s.prefs.school) {
                    savePrefs(s.prefs.copy(school = e.id))
                    scope.launch(Dispatchers.Default) { Content.warm(School.byId(e.id)) }
                    set { it.copy(replayTick = it.replayTick + 1) }
                }
                set { it.copy(schoolPicker = false) }
            }
            is Ev.OpenItem -> openItem(e.item)
            Ev.StartSet -> Lessons.SETS.getOrNull(s.setIndex)?.let { set -> openItem(firstUnpracticed(set.items) ?: set.items.first()) }
            Ev.Replay -> set { it.copy(playing = true, replayTick = it.replayTick + 1) }
            Ev.PlayPause -> set { it.copy(playing = !it.playing) }
            Ev.Next -> if (s.stroke + 1 >= s.strokeCount) written() else goStroke(s.stroke + 1)
            Ev.Prev -> goStroke((s.stroke - 1).coerceAtLeast(0))
            is Ev.GoStroke -> goStroke(e.index)
            is Ev.More -> set { it.copy(more = e.open) }
            is Ev.SetSpeed -> {
                savePrefs(s.prefs.copy(speed = e.speed))
                set { it.copy(replayTick = it.replayTick + 1, playing = true) }
            }
            is Ev.SetOutline -> savePrefs(s.prefs.copy(traceOutline = e.on))
            is Ev.SetAutoPlay -> {
                savePrefs(s.prefs.copy(autoPlay = e.on))
                set { it.copy(replayTick = it.replayTick + 1, playing = true) }
            }
            is Ev.SetMuted -> savePrefs(s.prefs.copy(muted = e.on))
            Ev.Written -> written()
            Ev.Again -> {
                set { it.copy(stroke = 0, playing = true, paperFull = false, replayTick = it.replayTick + 1) }
                go(Screen.PRACTICE)
            }
            Ev.NextItem -> {
                val next = s.item?.let { Lessons.next(it) } ?: Lessons.ALL.first()
                openItem(next)
            }
            Ev.BackToCopybook -> go(Screen.COPYBOOK)
            is Ev.SetCompare -> set { it.copy(compare = e.on) }
            Ev.PaperBack -> {
                updateProgress { it.copy(practiceCell = 0) }
                set { it.copy(paperFull = false, replayTick = it.replayTick + 1) }
                BtLog.i("PAPER back in place: practice cell 1, demo cleared")
                if (s.screen == Screen.SETTINGS) go(returnScreen(s)) else if (s.screen == Screen.DONE) go(Screen.PRACTICE)
            }
            Ev.Realign -> startRealign(s)
            Ev.Reposition -> {
                set { it.copy(returnTo = returnScreen(it), align = AlignState(preset = presetOf(it.frame), previous = it.frame?.takeIf { f -> !f.virtual })) }
                if (s.deskSeen) go(Screen.DROP_FRAME) else go(Screen.FIND_DESK)
            }
            Ev.HaveRealPaper -> {
                set { it.copy(returnTo = returnScreen(it), align = AlignState()) }
                if (s.deskSeen) go(Screen.DROP_FRAME) else go(Screen.FIND_DESK)
            }
            Ev.AnyCharOpen -> {
                set { it.copy(anyMissing = null, anyText = "") }
                go(Screen.ANY_CHAR)
            }
            is Ev.AnyText -> set { it.copy(anyText = e.text.trim().take(4), anyMissing = null) }
            Ev.AnySubmit -> anyChar(s.anyText.firstOrNull()?.toString() ?: return)
            Ev.Today -> today(s)
            is Ev.Recent -> anyChar(e.ch)
            Ev.ImportOpen -> go(Screen.IMPORT)
            Ev.ImportPick -> ImportPicker.launch(activity ?: appContext)
            is Ev.ImportScale -> set { it.copy(import = it.import.copy(scalePct = (it.import.scalePct + e.d).coerceIn(50, 200))) }
            is Ev.ImportGrid -> set { it.copy(import = it.import.copy(grid = e.on)) }
            Ev.ImportUse -> if (s.screen == Screen.TRACE_IMAGE) {
                updateProgress { it.with("import") { p -> p.copy(practiced = true) } }
                go(Screen.COPYBOOK)
            } else if (s.import.uri != null || s.import.sample) go(Screen.TRACE_IMAGE)
            is Ev.SettingsSub -> set { it.copy(settingsSub = e.sub, confirm = null, screen = Screen.SETTINGS) }
            is Ev.CellSize -> savePrefs(s.prefs.copy(cellMm = (s.prefs.cellMm + e.dMm).coerceIn(CellGrid.MIN_CELL_MM, CellGrid.MAX_CELL_MM)))
            is Ev.SetHand -> if (e.hand != s.prefs.hand) {
                savePrefs(s.prefs.copy(hand = e.hand))
                set { it.copy(replayTick = it.replayTick + 1) }
            }
            is Ev.SetAdvance -> savePrefs(s.prefs.copy(advance = e.a))
            is Ev.SetOpacity -> savePrefs(s.prefs.copy(brushOpacity = e.pct.coerceIn(40, 90)))
            is Ev.SetVolume -> savePrefs(if (e.v == null) s.prefs.copy(muted = true) else s.prefs.copy(muted = false, volume = e.v))
            is Ev.SetLang -> savePrefs(s.prefs.copy(lang = e.lang))
            Ev.Recall -> WindowCtl.recall("recall")
            Ev.ClearAsk -> set { it.copy(confirm = Confirm.CLEAR, screen = Screen.CONFIRM) }
            Ev.ExitAsk -> set { it.copy(confirm = Confirm.EXIT, screen = Screen.CONFIRM) }
            Ev.ConfirmCancel -> set { it.copy(confirm = null, screen = Screen.SETTINGS) }
            Ev.ConfirmYes -> when (s.confirm) {
                Confirm.CLEAR -> {
                    updateProgress { Progress(recent = it.recent) }
                    BtLog.i("PROGRESS cleared")
                    set { it.copy(confirm = null) }
                    go(Screen.COPYBOOK)
                }
                Confirm.EXIT -> quit()
                null -> Unit
            }
            Ev.PaperStill -> {
                val last = s.progress.lastItem?.let { Item.parse(it) }
                if (last != null && Content.glyph(last) != null) {
                    set { it.copy(item = last, stroke = it.progress.lastStroke.coerceAtLeast(0), playing = true, replayTick = it.replayTick + 1) }
                    go(Screen.PRACTICE)
                } else go(Screen.COPYBOOK)
            }
            is Ev.DeskHeight -> {
                savePrefs(s.prefs.copy(deskHeightCm = (s.prefs.deskHeightCm + e.dCm).coerceIn(DESK_MIN_CM, DESK_MAX_CM)))
                s.desk?.let { d -> setDesk(d.copy(top = Vec3(d.top.x, d.top.y + e.dCm / 100f, d.top.z))) }
            }
            is Ev.DeskTurn -> s.desk?.let { d -> setDesk(d.copy(yaw = io.embodit.brushtip.domain.wrapAngle(d.yaw + Math.toRadians(e.dDeg.toDouble()).toFloat()))) }
            Ev.DeskToMe -> set { it.copy(headSample = true) }
            Ev.DeskContinue -> {
                val to = s.returnTo?.takeIf { it != Screen.VIRTUAL_DESK && it != Screen.WELCOME && it != Screen.LOADING } ?: Screen.COPYBOOK
                set { it.copy(returnTo = null) }
                if (to == Screen.WATCH && s.item == null) openWatch(Item.char("大")) else go(to)
            }
            Ev.Grant -> when {
                SpatialDataPermission.granted(appContext) -> recheckPermissions()
                s.permissionDenied > 1 -> SpatialDataPermission.openSettings(activity ?: appContext)
                else -> permAsked = SpatialDataPermission.request(activity)
            }
            is Ev.Background -> {
                if (e.on) saveNow()
            }
            is Ev.OpenIn -> if (e.mode == Mode.WATCH) openWatch(e.item) else openWrite(e.item)
            is Ev.Watch -> if (s.screen == Screen.WATCH) {
                watchCmds += e.cmd
                set { it.copy(watch = WatchFlow.expect(it.watch, e.cmd)) }
            }
            is Ev.WatchSpeed -> set { it.copy(watch = it.watch.copy(speed = e.speed?.let { v -> WatchFlow.snapSpeed(v) } ?: WatchFlow.cycleSpeed(it.watch.speed))) }
            is Ev.WatchSetView -> set { it.copy(watch = it.watch.copy(view = e.view ?: it.watch.view.next())) }
            is Ev.WatchCurves -> set { it.copy(watch = it.watch.copy(curves = e.on)) }
            is Ev.WatchNumbers -> set { it.copy(watch = it.watch.copy(numbers = e.on)) }
            is Ev.SealText -> set { it.copy(sealText = SealName.clean(e.text), workNote = null) }
            Ev.SealApply -> applySeal(s.sealText)
            Ev.WorksOpen -> {
                set { it.copy(sealText = it.prefs.sealName) }
                go(Screen.WORKS)
                reloadWorks(0)
            }
            Ev.WorksBack -> go(if (s.item != null) Screen.WATCH else Screen.COPYBOOK)
            is Ev.WorkStep -> set { it.copy(workIndex = (it.workIndex + e.d).coerceIn(0, (it.works.size - 1).coerceAtLeast(0)), workAsk = false, workNote = null) }
            Ev.WorkExport -> s.works.getOrNull(s.workIndex)?.let { w ->
                scope.launch {
                    val ok = worksStore?.exportToGallery(w) ?: false
                    set { it.copy(workNote = if (ok) WorkNote.EXPORTED else WorkNote.EXPORT_FAILED, workAsk = false) }
                }
            }
            Ev.WorkDelete -> s.works.getOrNull(s.workIndex)?.let { w ->
                if (!s.workAsk) set { it.copy(workAsk = true, workNote = null) }
                else scope.launch {
                    worksStore?.delete(w.id)
                    reloadWorks(s.workIndex, WorkNote.DELETED)
                }
            }
        }
    }

    // ============================================================================================ actions

    private fun returnScreen(s: BtUiState): Screen = when {
        s.item != null -> if (s.mode == Mode.WATCH) Screen.WATCH else Screen.PRACTICE
        else -> Screen.COPYBOOK
    }

    private fun presetOf(f: PaperFrame?): SheetPreset =
        SheetPreset.values().firstOrNull { f != null && it != SheetPreset.CUSTOM && kotlin.math.abs(it.w - f.widthMm) < 2 && kotlin.math.abs(it.h - f.heightMm) < 2 } ?: if (f == null) SheetPreset.A4 else SheetPreset.CUSTOM

    private fun startRealign(s: BtUiState) {
        val f = s.frame?.takeIf { !it.virtual } ?: s.savedFrame
        val back = if (s.screen == Screen.SETTINGS || s.screen == Screen.DONE || s.screen == Screen.PAPER_THERE || s.screen == Screen.LOST) returnScreen(s) else s.screen
        if (f == null) {
            set { it.copy(returnTo = back, align = AlignState()) }
            go(if (s.deskSeen) Screen.DROP_FRAME else Screen.FIND_DESK)
            return
        }
        val preset = presetOf(f)
        set { it.copy(returnTo = back, frame = f, align = AlignState(preset = preset, draft = CornerDraft.of(f.pose, f.widthMm, f.heightMm), liftMm = f.liftMm, realign = true, previous = f)) }
        go(Screen.REALIGN)
    }

    private fun alignDone() {
        val s = _state.value
        val a = s.align ?: return
        val d = a.draft ?: return
        var frame = PaperFit.fit(d, a.preset, a.liftMm)
        a.previous?.let { prev -> FrameSnap.snap(frame.pose, prev.pose)?.let { frame = frame.copy(pose = it) } }
        BtLog.i(BtLog.f("ALIGN done center=%s yaw=%.1f size=%.0fx%.0f lift=%.0f", BtLog.pos(frame.pose.center), Math.toDegrees(frame.pose.yaw.toDouble()), frame.widthMm, frame.heightMm, frame.liftMm))
        sound.tick()
        val first = s.savedFrame == null && s.returnTo == null
        val cells = CellGrid.layout(frame.widthMm, frame.heightMm, s.prefs.cellMm, s.prefs.hand).practice.size
        val cell = PracticeCell.afterAlign(s.progress.practiceCell, cells, a.previous ?: s.frame, frame, a.realign)
        if (cell != s.progress.practiceCell) updateProgress { it.copy(practiceCell = cell) }
        BtLog.i("PROGRESS aligned sheet: practice cell ${cell + 1}/$cells (realign=${a.realign})")
        set { it.copy(frame = frame, savedFrame = frame, align = null, paperFull = false) }
        saveFrameWithAnchor(frame)
        go(Screen.ALIGNED)
        alignedJob?.cancel()
        alignedJob = scope.launch {
            delay(800)
            if (_state.value.screen != Screen.ALIGNED) return@launch
            val to = if (first) Screen.COPYBOOK else (_state.value.returnTo ?: Screen.COPYBOOK)
            set { it.copy(returnTo = null) }
            go(to)
        }
    }

    private fun saveFrameWithAnchor(frame: PaperFrame) {
        planes.stop()
        set { it.copy(anchorSaving = true) }
        scope.launch {
            sessionAnchor?.let { old -> runCatching { anchors.remove(old) } }
            val r = anchors.create(frame.pose.center, "brushtip-paper")
            val rec = when (r) {
                is AnchorOutcome.Ok -> {
                    sessionAnchor = r.value.id
                    val ap = AnchorPose(r.value.pose.position, r.value.pose.rotation)
                    val local = ap.toLocal(frame.pose.center)
                    val q = ap.rotation
                    FrameRec(r.value.id, local.x, local.y, local.z, frame.pose.yaw, floatArrayOf(ap.position.x, ap.position.y, ap.position.z), floatArrayOf(q.x, q.y, q.z, q.w), frame.widthMm, frame.heightMm, frame.liftMm, System.currentTimeMillis())
                }
                is AnchorOutcome.Failed -> {
                    BtLog.w("ANCHOR create failed code=${r.code} ${r.message}: frame kept for this session only")
                    null
                }
            }
            if (rec != null) {
                store?.saveFrame(rec)
                savedRec = rec
                BtLog.i("ANCHOR saved ${rec.anchorId}")
            }
            set { it.copy(anchorSaving = false) }
        }
    }

    private fun toVirtualDesk(back: Screen?) {
        deskTimer?.cancel()
        val head = headProvider?.invoke()
        val s = _state.value
        set { it.copy(returnTo = back ?: it.returnTo, align = null) }
        if (s.desk != null) setDesk(s.desk)
        else if (head != null) placeDesk(head.position, io.embodit.brushtip.domain.Compass.yawOf(Vec3(head.forward.x, 0f, head.forward.z)))
        else {
            // no head pose yet: a seated eye height ahead of the Stage origin; [移到我面前] re-places it
            BtLog.w("DESK no head pose: default placement")
            placeDesk(Vec3(0f, 1.2f, 0f), 0f)
        }
        go(Screen.VIRTUAL_DESK)
    }

    /** The virtual desk 0.45 m ahead (yaw only), its top 0.42 m below the eyes + the height setting (design `virtualDesk.what`). */
    private fun placeDesk(head: Vec3, yawDeg: Float) {
        val p = _state.value.prefs
        val dir = io.embodit.brushtip.domain.Compass.dirOfYaw(yawDeg)
        val top = Vec3(head.x + dir.x * DESK_AHEAD_M, head.y - DESK_BELOW_M + (p.deskHeightCm - 72) / 100f, head.z + dir.z * DESK_AHEAD_M)
        setDesk(VDesk(top, yawOf(P2(dir.x, dir.z))))
        BtLog.i(BtLog.f("DESK placed top=%s yaw=%.1f", BtLog.pos(top), yawDeg))
    }

    private fun setDesk(d: VDesk) {
        // a 28 x 28 virtual rice paper in the middle of the desk (design `virtualDesk.what`)
        val frame = PaperFrame(PaperPose(Vec3(d.top.x, d.top.y + 0.0005f, d.top.z), d.yaw), 280f, 280f, 0f, virtual = true)
        set { it.copy(desk = d, frame = if (it.frame == null || it.frame.virtual) frame else it.frame) }
    }

    private fun firstUnpracticed(items: List<Item>): Item? = items.firstOrNull { !_state.value.progress.of(it.id).practiced }

    /** A cell, the start key, any character: the item opens in the mode used last. */
    private fun openItem(item: Item) = if (_state.value.mode == Mode.WATCH) openWatch(item) else openWrite(item)

    /** Watch (S21): the brush writes [item] by itself on a virtual sheet where the paper frame is. */
    private fun openWatch(item: Item) {
        if (Content.glyph(item) == null) {
            BtLog.w("ITEM ${item.id}: no glyph")
            return
        }
        val before = _state.value
        if (before.mode != Mode.WATCH) savePrefs(before.prefs.copy(mode = Mode.WATCH.name))
        updateProgress { it.copy(lastItem = item.id, lastStroke = 0) }
        val set = Lessons.setOf(item)
        // another item on the sheet that is up: the scene rebuilds, the read-outs start over
        if (before.watching && before.item?.id != item.id) watchCmds.clear()
        set { it.copy(item = item, stroke = 0, more = false, paperFull = false, watch = if (it.watching && it.item?.id != item.id) WatchFlow.fresh(it.watch) else it.watch, setIndex = set?.let { s -> Lessons.SETS.indexOf(s) } ?: it.setIndex) }
        BtLog.i("ITEM watch ${item.id} school=${before.prefs.school}")
        go(Screen.WATCH)
    }

    /** No paper frame yet (Watch straight from the copybook on a fresh install): the virtual desk, placed like S16 does. */
    private fun ensureFrame() {
        val s = _state.value
        if (s.frame != null) return
        val head = headProvider?.invoke()
        if (s.desk != null) setDesk(s.desk)
        else if (head != null) placeDesk(head.position, io.embodit.brushtip.domain.Compass.yawOf(Vec3(head.forward.x, 0f, head.forward.z)))
        else placeDesk(Vec3(0f, 1.2f, 0f), 0f)
        BtLog.i("DESK placed for Watch (no paper frame yet)")
    }

    /** The scene drains the transport commands once per frame (Watch keys and debug commands come the same way). */
    fun takeWatchCmds(): List<WatchCmd> {
        if (watchCmds.isEmpty()) return emptyList()
        val out = ArrayList(watchCmds)
        watchCmds.clear()
        return out
    }

    /** The scene's read-outs (only when one changed). */
    fun onWatchProgress(p: WatchProgress) {
        val s = _state.value
        if (!s.watching) return
        val n = WatchFlow.report(s.watch, p)
        if (n !== s.watch) set { it.copy(watch = n) }
    }

    /** The seal is whole: the tick, the item counts as watched, the sheet goes into the works (off the main thread). */
    fun onWatchSheetDone(char: String, schoolId: String, itemId: String, argb: IntArray, sizePx: Int, plain: IntArray? = null) {
        sound.done()
        if (!_state.value.progress.of(itemId).watched) updateProgress { it.with(itemId) { p -> p.copy(watched = true) } }
        scope.launch {
            val t0 = SystemClock.elapsedRealtime()
            val entry = worksStore?.save(char, schoolId, argb, sizePx, plain = plain)
            BtLog.i("WORKS sheet $char $schoolId saved=${entry?.id} in ${SystemClock.elapsedRealtime() - t0} ms")
            if (entry != null) reloadWorks(0)
        }
    }

    /**
     * The seal key of S22: the typed name becomes the seal of every sheet from now on, and the saved sheets that kept
     * their unsealed copy are sealed again with it. An empty name goes back to 「永」.
     */
    private fun applySeal(text: String) {
        val name = SealName.clean(text)
        if (name.isNotEmpty() && SealMaker.face(name).isEmpty()) {
            set { it.copy(workNote = WorkNote.SEAL_EMPTY) }
            return
        }
        savePrefs(_state.value.prefs.copy(sealName = name))
        SealMaker.use(name)
        BtLog.i("SEAL name set chars=${SealName.chars(name).size}")
        set { it.copy(sealBusy = true, sealText = name) }
        scope.launch {
            val face = SealMaker.face()
            val r = worksStore?.restamp { argb, sizePx ->
                SealStamp.stamp(argb, sizePx, SHEET_MM, face, WatchSession.SEAL_X_MM, WatchSession.SEAL_Z_MM, polyExtentMm = SealName.EXTENT, glyphFill = SealName.FILL)
            } ?: (0 to 0)
            val list = worksStore?.list() ?: emptyList()
            set { it.copy(works = list, sealBusy = false, sealRev = it.sealRev + 1, workAsk = false, workNote = if (r.second > 0) WorkNote.SEAL_SET_SOME else WorkNote.SEAL_SET) }
        }
    }

    private fun reloadWorks(index: Int, note: WorkNote? = null) {
        scope.launch {
            val list = worksStore?.list() ?: emptyList()
            set { it.copy(works = list, workIndex = index.coerceIn(0, (list.size - 1).coerceAtLeast(0)), workAsk = false, workNote = note) }
        }
    }

    /** The picture of a saved sheet for S22. */
    suspend fun workImage(entry: WorkEntry): androidx.compose.ui.graphics.ImageBitmap? = worksStore?.loadImage(entry, 640)

    /** The paper of a saved sheet is 240 mm wide (InkCanvas). */
    private const val SHEET_MM = 240f

    /** Write along (S09): the ghost brush over the user's paper. */
    private fun openWrite(item: Item) {
        if (Content.glyph(item) == null) {
            BtLog.w("ITEM ${item.id}: no glyph")
            return
        }
        if (_state.value.mode != Mode.WRITE) savePrefs(_state.value.prefs.copy(mode = Mode.WRITE.name))
        val set = Lessons.setOf(item)
        val p = _state.value.prefs
        // the basic-strokes set plays slow by default (design `content.sets[basics].defaultSpeed`), once per visit
        if (set?.id == "basics" && _state.value.item?.isStroke != true && p.speed == Speed.NORMAL) savePrefs(p.copy(speed = Speed.SLOW))
        updateProgress { it.copy(lastItem = item.id, lastStroke = 0) }
        set { it.copy(item = item, stroke = 0, playing = true, more = false, paperFull = false, replayTick = it.replayTick + 1, setIndex = set?.let { s -> Lessons.SETS.indexOf(s) } ?: it.setIndex) }
        BtLog.i("ITEM open ${item.id} strokes=${_state.value.strokeCount} school=${p.school}")
        go(Screen.PRACTICE)
    }

    private fun goStroke(i: Int) {
        val s = _state.value
        val n = s.strokeCount
        if (n == 0) return
        val idx = i.coerceIn(0, n - 1)
        updateProgress { it.copy(lastStroke = idx) }
        set { it.copy(stroke = idx, playing = true, replayTick = it.replayTick + 1) }
        BtLog.i("STROKE ${idx + 1}/$n")
    }

    /** [写完了] (T11): practised, the practice cell moves on (or the sheet is full, S10b), S10. */
    private fun written() {
        val s = _state.value
        val item = s.item ?: return
        val grid = s.grid
        val cells = grid?.practice?.size ?: 1
        val cur = PracticeCell.fit(s.progress.practiceCell, cells)
        val next = cur + 1
        val full = next >= cells
        updateProgress { p -> p.with(item.id) { it.copy(practiced = true, watched = true) }.copy(practiceCell = if (full) cur else next) }
        BtLog.i("PROGRESS practiced ${item.id} cell=${_state.value.progress.practiceCell + 1}/$cells full=$full")
        set { it.copy(paperFull = full, compare = true, playing = false) }
        go(Screen.DONE)
    }

    private fun anyChar(ch: String) {
        val item = Item.char(ch)
        if (Content.glyph(item) == null) {
            BtLog.i("ANYCHAR '$ch' not in the library (${Content.lib.size} chars)")
            set { it.copy(anyMissing = ch) }
            return
        }
        updateProgress { p -> p.copy(recent = (listOf(ch) + p.recent.filter { it != ch }).take(8)) }
        set { it.copy(anyMissing = null, todayPick = null) }
        openItem(item)
    }

    /** [今日一字]: a character of the library near the current level (stroke count of the last item +- 2). */
    private fun today(s: BtUiState) {
        val level = s.item?.let { Content.glyph(it)?.strokeCount } ?: 5
        val lib = Content.lib
        val pool = lib.chars.filter { c -> lib[c]!!.strokeCount in (level - 2)..(level + 2) && c != s.item?.ch }.ifEmpty { lib.chars.toList() }
        val pick = pool.random(Random(SystemClock.elapsedRealtime()))
        BtLog.i("ANYCHAR today pick=$pick level=$level pool=${pool.size}")
        set { it.copy(todayPick = pick) }
        anyChar(pick)
    }

    private fun savePrefs(p: Prefs) {
        store?.savePrefs(p)
        sound.setLevel(p.muted, p.volume)
        set { it.copy(prefs = p) }
    }

    private fun updateProgress(f: (Progress) -> Progress) {
        val p = f(_state.value.progress)
        set { it.copy(progress = p) }
        store?.saveProgress(p)
    }

    private fun saveNow() {
        val s = _state.value
        store?.savePrefs(s.prefs)
        store?.saveProgress(s.progress)
    }

    // ============================================================================================ debug seams

    /** Debug `goto <state>`: reaches a state through the same transitions where it can, else sets it. */
    fun debugGoto(screen: Screen) {
        when (screen) {
            Screen.DROP_FRAME, Screen.ALIGN, Screen.REALIGN -> if (_state.value.align == null) set { it.copy(align = AlignState(previous = it.frame?.takeIf { f -> !f.virtual })) }
            Screen.NO_PERMISSION -> set { it.copy(permissionDenied = it.permissionDenied + 1) }
            else -> Unit
        }
        go(screen)
    }

    fun debugSet(f: (BtUiState) -> BtUiState) = set(f)

    // ============================================================================================ quit

    /** D26 exit, factory order: release, close the window and the Stage, remove the tasks, end. */
    private fun quit() {
        BtLog.i("EXIT confirmed: release + close window + closeStage + finishAndRemoveTask + exit")
        saveNow()
        deskTimer?.cancel()
        sound.release()
        planes.stop()
        anchors.stop()
        quitHook?.invoke()
        WindowCtl.closeForQuit()
        val nav = WindowCtl.navigator
        val a = activity
        MainScope().launch {
            runCatching { nav?.closeStage() }.onFailure { BtLog.w("EXIT closeStage: $it") }
            runCatching {
                val am = a?.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
                am?.appTasks?.forEach { runCatching { it.finishAndRemoveTask() } }
                a?.finishAndRemoveTask()
            }.onFailure { BtLog.w("EXIT finishAndRemoveTask: $it") }
            main.postDelayed({ exitProcess(0) }, 400)
        }
    }

    /** D60: BACK / controller B. Goes one step back where there is one, reopens a closed window, never leaves the app. */
    fun onBack(where: String) {
        val s = _state.value
        val act = BackRule.of(s.screen, WindowCtl.open, s.more, s.schoolPicker, s.settingsSub)
        BtLog.i("BACK $where on ${s.screen.id} windowOpen=${WindowCtl.open} -> $act")
        when (act) {
            BackRule.Act.REOPEN -> WindowCtl.reopen("back")
            BackRule.Act.CLOSE_MORE -> onEvent(Ev.More(false))
            BackRule.Act.CLOSE_SCHOOLS -> onEvent(Ev.PickSchool(null))
            BackRule.Act.SETTINGS_UP -> onEvent(Ev.SettingsSub(BackRule.parentOf(s.settingsSub)))
            BackRule.Act.CANCEL_CONFIRM -> onEvent(Ev.ConfirmCancel)
            BackRule.Act.WORKS_BACK -> onEvent(Ev.WorksBack)
            BackRule.Act.TO_COPYBOOK -> go(Screen.COPYBOOK)
            BackRule.Act.NONE -> Unit
        }
    }

    fun onPanelCreated() {
        BtLog.i("WINDOW created on ${_state.value.screen.id}")
    }

    private fun findActivity(c: Context?): Activity? {
        var x = c
        while (x is ContextWrapper) {
            if (x is Activity) return x
            x = x.baseContext
        }
        return null
    }

    const val DESK_WAIT_MS = 5000L
    const val DESK_AHEAD_M = 0.45f
    const val DESK_BELOW_M = 0.42f
    const val DESK_MIN_CM = 55
    const val DESK_MAX_CM = 90
}

/** D60: what BACK / controller B does on each page (pure, unit-tested). It never exits and never backgrounds the Stage. */
object BackRule {
    enum class Act { REOPEN, CLOSE_MORE, CLOSE_SCHOOLS, SETTINGS_UP, CANCEL_CONFIRM, WORKS_BACK, TO_COPYBOOK, NONE }

    fun of(screen: Screen, windowOpen: Boolean, more: Boolean, schoolPicker: Boolean, settingsSub: Char?): Act = when {
        !windowOpen -> Act.REOPEN
        screen == Screen.PRACTICE && more -> Act.CLOSE_MORE
        screen == Screen.COPYBOOK && schoolPicker -> Act.CLOSE_SCHOOLS
        screen == Screen.SETTINGS && settingsSub != null -> Act.SETTINGS_UP
        screen == Screen.CONFIRM -> Act.CANCEL_CONFIRM
        screen == Screen.WORKS -> Act.WORKS_BACK
        screen == Screen.ANY_CHAR || screen == Screen.IMPORT -> Act.TO_COPYBOOK
        else -> Act.NONE
    }

    /** About sits under 声音和通用; the licence text and the sources under About; the rest under the settings home. */
    fun parentOf(sub: Char?): Char? = when (sub) { 'd' -> 'c'; 'l', 's' -> 'd'; else -> null }
}

/** q3-1: the once-a-second look at the permission while S18 is showing (pure, unit-tested). */
object PermPoll {
    const val INTERVAL_MS = 1000L

    fun keepLooking(onPermissionPage: Boolean): Boolean = onPermissionPage

    /** True when the page should move on now: still on S18 and the permission has been granted meanwhile. */
    fun advance(onPermissionPage: Boolean, granted: Boolean): Boolean = onPermissionPage && granted

    /** How long after the grant the page moves on at the latest, given when the grant happened in the poll cycle. */
    fun worstCaseMs(): Long = INTERVAL_MS
}

/** Restored-anchor sanity (D9 addition): behind the user, > 45 deg off the heading or > 2.5 m away is not restored silently. */
object PlacementCheck {
    fun behind(head: io.embodit.brushtip.domain.HeadPose, p: Vec3): Boolean {
        val f = head.level()
        val d = P2(p.x - head.position.x, p.z - head.position.z)
        if (d.length > 2.5f) return true
        if (d.length < 0.05f) return false
        val cos = d.normalized().dot(f)
        return cos < kotlin.math.cos(Math.toRadians(45.0)).toFloat()
    }
}
