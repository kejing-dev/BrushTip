package io.embodit.brushtip.ui.window

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import io.embodit.brushtip.domain.LevelGate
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
 * The main window's state shared by the Stage and the window (one process, native-window-move §3.4). Every open goes
 * through the [LevelGate] (D9, §7.9): the user mostly looks down at the paper, and the system opens a Planar window
 * square to the line of sight, pitch included (design `container.notes`). Main thread only.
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
    private var askedAtMs = 0L
    private val gate = LevelGate()
    private var lastStepMs = 0L

    /** The Stage's "平视前方 / Look level ahead" hint: an open waits and the head is not level. */
    var levelHint by mutableStateOf(false)
        private set

    /** Head position and yaw when the window last opened (it opens on that line of sight). */
    var openedHead: io.embodit.brushtip.domain.Vec3? = null
        private set
    var openedYaw: Float? = null
        private set
    private var stepHead: io.embodit.brushtip.domain.Vec3? = null
    private var stepYaw: Float? = null

    val open: Boolean
        get() = panelState != "never" && panelState != "ON_DESTROY" && panelState != "ON_STOP"

    val waiting: Boolean
        get() = gate.waiting

    /** The plates show "打开面板" while the window is closed / minimised by the user, or never came up within 8 s. */
    fun chipWanted(now: Long): Boolean =
        if (gate.waiting || recallPending) false
        else when (panelState) {
            "ON_DESTROY", "ON_STOP" -> true
            "never" -> askedAtMs > 0 && now - askedAtMs > 8000
            else -> false
        }

    fun openWindow(why: String) {
        val now = SystemClock.elapsedRealtime()
        BtLog.i("WINDOW ask why=$why state=$panelState (opens when the head is level)")
        gate.ask(why, now)
        main.removeCallbacks(watchdog)
        main.postDelayed(watchdog, WATCHDOG_MS)
    }

    /** One Stage frame: [pitchDeg] head pitch (+ up), null while the head pose is not valid yet. */
    fun stepGate(now: Long, pitchDeg: Float?, head: io.embodit.brushtip.domain.Vec3? = null, yawDeg: Float? = null) {
        lastStepMs = now
        stepHead = head
        stepYaw = yawDeg
        if (!gate.waiting) {
            if (levelHint) levelHint = false
            return
        }
        val hint = gate.hintWanted(pitchDeg)
        if (hint != levelHint) {
            levelHint = hint
            BtLog.i(String.format(java.util.Locale.US, "GATE hint=%s pitch=%.1f waited=%d ms", hint, pitchDeg ?: Float.NaN, gate.waitedMs(now)))
        }
        val why = gate.step(now, pitchDeg) ?: return
        levelHint = false
        BtLog.i(String.format(java.util.Locale.US, "GATE level ok pitch=%.1f yaw=%.1f -> open", pitchDeg ?: Float.NaN, yawDeg ?: Float.NaN))
        openNow(why)
    }

    private val watchdog =
        object : Runnable {
            override fun run() {
                if (!gate.waiting) return
                val now = SystemClock.elapsedRealtime()
                val stalled = if (lastStepMs == 0L) gate.waitedMs(now) > FIRST_FRAME_MS else now - lastStepMs > WATCHDOG_MS
                if (stalled) {
                    val why = gate.pending ?: return
                    gate.cancel()
                    levelHint = false
                    openNow("$why/noframes")
                } else main.postDelayed(this, WATCHDOG_MS)
            }
        }

    private fun openNow(why: String) {
        val nav = navigator ?: return BtLog.w("WINDOW open why=$why: no navigator")
        askedAtMs = SystemClock.elapsedRealtime()
        openedHead = if (why.endsWith("/nohead") || why.endsWith("/noframes")) null else stepHead
        openedYaw = if (openedHead == null) null else stepYaw
        BtLog.i("WINDOW open why=$why state=$panelState yaw=${openedYaw?.let { "%.1f".format(java.util.Locale.US, it) }}")
        runCatching { nav.openWindowContainer(PANEL_ID, PANEL_TAG) }.onFailure { BtLog.w("WINDOW open failed: $it") }
    }

    /** "打开面板": a minimised window is restored where it was, a closed one opens in front through the gate. */
    fun reopen(why: String) {
        if (panelState == "ON_STOP" && navigator?.let { runCatching { it.restoreWindowContainer(PANEL_ID, PANEL_TAG) }.getOrDefault(false) } == true) {
            BtLog.i("WINDOW restore why=$why")
            return
        }
        openWindow(why)
    }

    /** "叫回面前" (T20): close, then open through the gate after ON_DESTROY (an open right after close is swallowed, §3.5). */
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
        gate.cancel()
        levelHint = false
        runCatching { navigator?.closeWindowContainer(PANEL_ID, PANEL_TAG) }
    }

    private const val WATCHDOG_MS = 3000L
    private const val FIRST_FRAME_MS = 15000L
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
