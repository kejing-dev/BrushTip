package io.embodit.brushtip.ui.window

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import io.embodit.brushtip.R
import io.embodit.brushtip.domain.PanelToggle
import io.embodit.brushtip.platform.BtLog
import io.embodit.brushtip.ui.BtController
import io.embodit.brushtip.ui.Ev
import io.embodit.brushtip.ui.Tab
import io.embodit.brushtip.ui.components.LocalBtResources
import io.embodit.brushtip.ui.components.PanelSizes
import io.embodit.brushtip.ui.components.WindowContent
import io.embodit.brushtip.ui.components.localizedResources
import io.embodit.brushtip.ui.components.rs
import io.embodit.brushtip.ui.debug.LocalProbePanel
import io.embodit.brushtip.ui.theme.BtTheme

/** Id and tag of the main window (tag != null: "reuse" mode, one instance). */
const val PANEL_ID = "ControlPanel"
const val PANEL_TAG = "main"

/**
 * The main window's state shared by the Stage and the window (one process, native-window-move §3.4).
 *
 * v0.2.1 (gate C, user on the headset: "不要这样设计模式，抬头看前方出现UI，太愚蠢，而是一个按钮打开面板，然后可以拖动这个面板";
 * profile D10 re-offence): the window no longer waits for a level head. It opens at once when the Stage starts, and the
 * panel key on the desk ([PanelToggle], always shown) opens / hides it. Hiding = the system minimise, so the window
 * comes back where the user dragged it with the system caption bar (hand, ray, eye + pinch). Head pose is never a
 * condition for showing or hiding it. Main thread only.
 */
object WindowCtl {
    var panelState by mutableStateOf("never")
        private set

    var createdEpoch by mutableIntStateOf(0)
        private set

    /** Metres per window dp, from the window's LocalPhysicalLengthConverter. */
    @Volatile var dpM = 0.0008f

    var navigator: SpatialNavigator? = null

    private val main = Handler(Looper.getMainLooper())
    private var recallPending = false

    /**
     * Head position and yaw when the window last opened fresh (the system opens it on that line of sight); only an
     * estimate for the brush-over-window opacity rule. Null after a restore (it may have been dragged) or before the head
     * was tracked.
     */
    var openedHead: io.embodit.brushtip.domain.Vec3? = null
        private set
    var openedYaw: Float? = null
        private set

    /** Head pitch at that open (deg, + up): the system opens the window on the line of sight, pitch included (q5-1). */
    var openedPitch: Float? = null
        private set

    /** Bumped each time a fresh estimate is taken: the Stage re-checks the subject against the new window footprint. */
    var estimateEpoch = 0
        private set
    private var lastHead: io.embodit.brushtip.domain.Vec3? = null
    private var lastYaw: Float? = null
    private var lastPitch: Float? = null
    private var estimateWanted = false

    /** The open window's estimated footprint (v0.2.2, q5-1); null when closed / hidden, unknown or after a restore. */
    fun footprint(tabs: Boolean): io.embodit.brushtip.domain.WindowFootprint.Est? {
        val h = openedHead ?: return null
        val y = openedYaw ?: return null
        if (!open) return null
        return io.embodit.brushtip.domain.WindowFootprint.estimate(h, y, openedPitch ?: 0f, dpM, PanelSizes.WINDOW_W, PanelSizes.WINDOW_H, tabs)
    }

    val open: Boolean
        get() = PanelToggle.isOpen(panelState)

    /**
     * One Stage frame: the latest valid head pose, only remembered for the window-position estimate above. It never
     * opens, closes or holds back the window.
     */
    fun noteHead(head: io.embodit.brushtip.domain.Vec3?, yawDeg: Float?, pitchDeg: Float?) {
        if (head == null || yawDeg == null) return
        lastHead = head
        lastYaw = yawDeg
        lastPitch = pitchDeg
        if (estimateWanted && open) {
            estimateWanted = false
            openedHead = head
            openedYaw = yawDeg
            openedPitch = pitchDeg
            estimateEpoch++
            BtLog.i(String.format(java.util.Locale.US, "WINDOW estimate (first head) yaw=%.1f pitch=%.1f", yawDeg, pitchDeg ?: 0f))
        }
    }

    /** Opens the window now (Stage start, BACK with the window closed, the panel key). No head-pose condition. */
    fun openWindow(why: String) {
        val nav = navigator ?: return BtLog.w("WINDOW open why=$why: no navigator")
        openedHead = lastHead
        openedYaw = lastYaw
        openedPitch = lastPitch
        estimateWanted = lastHead == null
        if (lastHead != null) estimateEpoch++
        BtLog.i("WINDOW open why=$why state=$panelState yaw=${openedYaw?.let { "%.1f".format(java.util.Locale.US, it) }} pitch=${openedPitch?.let { "%.1f".format(java.util.Locale.US, it) }}")
        runCatching { nav.openWindowContainer(PANEL_ID, PANEL_TAG) }.onFailure { BtLog.w("WINDOW open failed: $it") }
    }

    /** The panel key: open ↔ hidden (minimised, keeps where it was dragged); a closed window opens fresh. */
    fun toggle(why: String) {
        val act = PanelToggle.actionFor(panelState)
        BtLog.i("WINDOW toggle why=$why state=$panelState -> $act")
        when (act) {
            PanelToggle.Act.HIDE -> {
                val nav = navigator ?: return
                val ok = runCatching { nav.minimizeWindowContainer(PANEL_ID, PANEL_TAG) }.getOrDefault(false)
                if (!ok) {
                    BtLog.w("WINDOW minimise refused: close instead")
                    runCatching { nav.closeWindowContainer(PANEL_ID, PANEL_TAG) }
                }
            }
            PanelToggle.Act.RESTORE -> reopen(why)
            PanelToggle.Act.OPEN -> openWindow(why)
        }
    }

    /** "打开面板" / BACK: a minimised window is restored where it was, a closed one opens in front. */
    fun reopen(why: String) {
        if (panelState == "ON_STOP" && navigator?.let { runCatching { it.restoreWindowContainer(PANEL_ID, PANEL_TAG) }.getOrDefault(false) } == true) {
            BtLog.i("WINDOW restore why=$why")
            openedHead = null
            openedYaw = null
            openedPitch = null
            return
        }
        openWindow(why)
    }

    /** "叫回面前" (T20): close, then open after ON_DESTROY (an open right after close is swallowed, §3.5). */
    fun recall(why: String) {
        if (panelState == "never" || panelState == "ON_DESTROY") return openWindow(why)
        val nav = navigator ?: return
        recallPending = true
        BtLog.i("WINDOW recall why=$why: close, then open after ON_DESTROY")
        runCatching { nav.closeWindowContainer(PANEL_ID, PANEL_TAG) }.onFailure { BtLog.w("WINDOW close failed: $it"); recallPending = false }
    }

    fun onLifecycle(event: String) {
        panelState = event
        BtLog.i("WINDOW lifecycle $event")
        if (event == "ON_CREATE") {
            createdEpoch++
            BtController.onPanelCreated()
        }
        if (event == "ON_DESTROY" && recallPending) {
            recallPending = false
            main.postDelayed({ openWindow("recall") }, 300)
        }
    }

    /** Quit: close the window first (it would otherwise outlive the Stage, §7.7). */
    fun closeForQuit() {
        recallPending = false
        runCatching { navigator?.closeWindowContainer(PANEL_ID, PANEL_TAG) }
    }
}

/** The content of the main window (design `windowModel` single_system_window, tabs 练 / 字帖 / 设置). */
@Composable
fun BtWindow() {
    val context = LocalContext.current
    val state by BtController.state.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> WindowCtl.onLifecycle(e.name) }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val converter = LocalPhysicalLengthConverter.current
    LaunchedEffect(converter) {
        runCatching { converter.dpToLength(1000.dp, LengthUnit.Meters) / 1000f }.getOrNull()?.takeIf { it in 0.0002f..0.005f }?.let {
            WindowCtl.dpM = it
            BtLog.i(String.format(java.util.Locale.US, "WINDOW dp=%.5f m (%.2f x %.2f m)", it, PanelSizes.WINDOW_W * it, PanelSizes.WINDOW_H * it))
        }
    }
    val resources = remember(state.prefs.lang, context) { localizedResources(context, state.prefs.lang) }
    CompositionLocalProvider(LocalBtResources provides resources, LocalProbePanel provides "window") {
        BtTheme {
            val tab = state.tab
            // D60 layer 2: the TabBar is its own window and comes and goes with the page; hook its root when it appears
            LaunchedEffect(tab, state.screen) {
                io.embodit.brushtip.platform.BackKeys.sweep("page")
                kotlinx.coroutines.delay(600)
                io.embodit.brushtip.platform.BackKeys.sweep("page+600")
            }
            MainWindow(
                tabs = if (tab == null) null else listOf(
                    TabItem(Tab.PRACTICE.id, rs(R.string.tab_practice), R.drawable.ic_brush),
                    TabItem(Tab.COPYBOOK.id, rs(R.string.tab_copybook), R.drawable.ic_menu_book),
                    TabItem(Tab.SETTINGS.id, rs(R.string.tab_settings), R.drawable.ic_settings),
                ),
                current = tab?.id,
                onSelect = { id -> BtController.onEvent(Ev.GoTab(Tab.values().first { it.id == id })) },
            ) {
                // D60 layer 3: BACK / controller B inside the window go to the one back handler, never to a focused key
                Box(Modifier.fillMaxSize().onPreviewKeyEvent { e -> io.embodit.brushtip.platform.BackKeys.route(e.nativeKeyEvent, "compose:window") }) {
                    WindowContent(state, BtController::onEvent)
                }
            }
        }
    }
}
