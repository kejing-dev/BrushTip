package io.embodit.brushtip.ui

import android.content.pm.ApplicationInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.dsl.registerSystem
import com.pico.spatial.ui.foundation.dsl.unregisterSystem
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import io.embodit.brushtip.R
import io.embodit.brushtip.platform.Advance
import io.embodit.brushtip.platform.BtLog
import io.embodit.brushtip.ui.components.GAP
import io.embodit.brushtip.ui.components.Key
import io.embodit.brushtip.ui.components.WatchPlate
import io.embodit.brushtip.ui.components.KeyKind
import io.embodit.brushtip.ui.components.LocalBtResources
import io.embodit.brushtip.ui.components.LocalOnDark
import io.embodit.brushtip.ui.components.PanelSizes
import io.embodit.brushtip.ui.components.alignHint
import io.embodit.brushtip.ui.components.dwell
import io.embodit.brushtip.ui.components.fits
import io.embodit.brushtip.ui.components.localizedResources
import io.embodit.brushtip.ui.components.rs
import io.embodit.brushtip.ui.components.strokeLabel
import io.embodit.brushtip.ui.debug.LocalProbePanel
import io.embodit.brushtip.ui.debug.Probe
import io.embodit.brushtip.ui.debug.probe
import io.embodit.brushtip.ui.scene.ActiveScene
import io.embodit.brushtip.ui.scene.BtFrameSystem
import io.embodit.brushtip.ui.scene.BtScene
import io.embodit.brushtip.ui.scene.HintMode
import io.embodit.brushtip.ui.scene.StageUi
import io.embodit.brushtip.ui.theme.BtColors
import io.embodit.brushtip.ui.theme.BtTheme
import io.embodit.brushtip.ui.theme.BtType
import io.embodit.brushtip.ui.window.WindowCtl

/**
 * The Stage screen (design container STAGE_MIXED): wires [BtController] (state), [BtScene] (entities, per-frame work)
 * and the two plates, and asks for the main window through the level gate.
 */
@Composable
fun BtScreen() {
    val context = LocalContext.current
    remember(context) {
        Probe.enabled = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        BtController.start(context)
        true
    }
    val state by BtController.state.collectAsStateWithLifecycle()
    val scene = remember { BtScene() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    DisposableEffect(scene, lifecycle) {
        registerSystem<BtFrameSystem>()
        Probe.host = object : Probe.Host { override fun scene(): BtScene = scene }
        val observer =
            LifecycleEventObserver { _, event ->
                BtLog.i("STATE lifecycle event=$event")
                when (event) {
                    Lifecycle.Event.ON_STOP -> {
                        BtController.onEvent(Ev.Background(true))
                        scene.pause()
                    }
                    Lifecycle.Event.ON_START -> scene.resume()
                    // D58: back from the system prompt / settings: re-check SPATIAL_DATA and carry on if it is on now
                    Lifecycle.Event.ON_RESUME -> BtController.recheckPermissions()
                    else -> Unit
                }
            }
        lifecycle.addObserver(observer)
        BtLog.i("STATE stage enter")
        onDispose {
            lifecycle.removeObserver(observer)
            Probe.host = null
            unregisterSystem<BtFrameSystem>()
            scene.detach()
            BtLog.i("STATE stage disposed")
        }
    }

    val navigator = LocalSpatialNavigator.current
    DisposableEffect(navigator) {
        WindowCtl.navigator = navigator
        onDispose { if (WindowCtl.navigator === navigator) WindowCtl.navigator = null }
    }
    LaunchedEffect(Unit) { WindowCtl.openWindow("stage") }

    val resources = remember(state.prefs.lang, context) { localizedResources(context, state.prefs.lang) }
    CompositionLocalProvider(LocalBtResources provides resources) {
        BtStage(state, scene)
    }
}

/**
 * The Stage content: one full-size SpatialView with the two attachment slots. Spatial taps / drags reach the scene: the
 * corner handles' colliders and, only while aligning, the tap catcher; real planes have no colliders (D24).
 */
@Composable
private fun BtStage(state: BtUiState, scene: BtScene) {
    val context = LocalContext.current
    val bindTick = scene.bindTick.intValue
    SpatialView(
        modifier =
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectSpatialTapGesture(context = context, targetedToEntity = TargetEntity.any()) { value -> scene.onSpatialTap(value) }
                }
                .pointerInput(Unit) {
                    detectSpatialDragGesture(
                        context = context,
                        targetedToEntity = TargetEntity.any(),
                        onDragStart = { start, value -> scene.onSpatialDrag("start", start, value) },
                        onDragEnd = { value -> scene.onSpatialDrag("end", null, value) },
                        onDragCancel = { value -> scene.onSpatialDrag("cancel", null, value) },
                    ) { value -> scene.onSpatialDrag("move", null, value) }
                },
        attachments = {
            AttachmentPanel(BtScene.STROKE_PLATE) {
                PlateRoot(scene, BtScene.STROKE_PLATE) { BtTheme { StrokePlate(if (StageUi.strokeShown) state else null) } }
            }
            AttachmentPanel(BtScene.WATCH_PLATE) {
                PlateRoot(scene, BtScene.WATCH_PLATE) { BtTheme { WatchPlate(if (StageUi.watchShown) state else null) } }
            }
            AttachmentPanel(BtScene.KEY_PLATE) {
                PlateRoot(scene, BtScene.KEY_PLATE) { BtTheme { PanelKeyPlate(StageUi.keyShown) } }
            }
            AttachmentPanel(BtScene.HINT_PLATE) {
                PlateRoot(scene, BtScene.HINT_PLATE) { BtTheme { HintPlate(if (StageUi.hintShown) state else null) } }
            }
        },
        update = { _, attachments ->
            @Suppress("UNUSED_EXPRESSION") bindTick
            scene.bindPanels(attachments)
        },
        initial = { content, attachments -> scene.attach(content, attachments, context) },
    )
}

/** Root of a plate: a press tells the scene (that pinch is not a desk tap); measures the plate's metres per dp. */
@Composable
private fun PlateRoot(scene: BtScene, id: String, content: @Composable () -> Unit) {
    val converter = LocalPhysicalLengthConverter.current
    LaunchedEffect(converter) {
        runCatching { converter.dpToLength(1000.dp, LengthUnit.Meters) / 1000f }.getOrNull()?.takeIf { it in 0.0002f..0.005f }?.let {
            if (StageUi.plateDpM != it) {
                StageUi.plateDpM = it
                BtLog.i(String.format(java.util.Locale.US, "PANEL plate dp=%.5f m", it))
            }
        }
    }
    val watcher =
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Move) continue
                    if (event.type == PointerEventType.Press) scene.onPlatePointer()
                    if (Probe.enabled) {
                        val p = event.changes.firstOrNull()?.position
                        BtLog.i(String.format(java.util.Locale.US, "PTR panel=%s ev=%s x=%.1f y=%.1f", id, event.type, p?.x ?: 0f, p?.y ?: 0f))
                    }
                }
            }
        }
    CompositionLocalProvider(LocalProbePanel provides id) {
        Box(modifier = watcher) { content() }
    }
}

/**
 * 笔旁牌 (design `strokePlate`): the current stroke on top, [再看一遍] [暂停 / 继续] [下一笔] below; reads the
 * same state as the practice page (D38). Opaque dark plate (design `material`).
 */
@Composable
private fun StrokePlate(state: BtUiState?) {
    Column(
        Modifier.size(PanelSizes.STROKE_W.dp, BtScene.STROKE_PLATE_H.dp).clip(RoundedCornerShape(20.dp)).background(BtColors.PlateInk).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        if (state == null) return@Column
        val onEvent: (Ev) -> Unit = BtController::onEvent
        CompositionLocalProvider(LocalOnDark provides true) {
            val practising = state.screen == Screen.PRACTICE
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GAP)) {
                Text(if (practising) strokeLabel(state) else if (state.screen == Screen.DONE) state.item?.let { rs(R.string.done_title, it.ch) } ?: "" else state.item?.let { rs(R.string.plate_item, it.ch) } ?: "", style = BtType.bodySmall, color = BtColors.PlateText, maxLines = 2, modifier = Modifier.weight(1f).probe("plate_label"), onTextLayout = fits("plate/label"))
                // v0.2: back to Watch for the same item
                if (practising) state.item?.let { item -> io.embodit.brushtip.ui.components.IconKey(R.drawable.ic_visibility, rs(R.string.to_watch), "plate_watch") { onEvent(Ev.OpenIn(item, io.embodit.brushtip.domain.Mode.WATCH)) } }
            }
            if (practising) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                    Key(rs(R.string.replay_short), "plate_replay", modifier = Modifier.weight(1f)) { onEvent(Ev.Replay) }
                    Key(rs(if (state.playing) R.string.pause else R.string.resume), "plate_pause", modifier = Modifier.weight(1f)) { onEvent(Ev.PlayPause) }
                    val dwell = state.prefs.advance == Advance.DWELL
                    Key(rs(if (state.stroke + 1 >= state.strokeCount) R.string.written_short else R.string.next_short), "plate_next", KeyKind.PRIMARY, modifier = Modifier.weight(1f).let { if (dwell) it.dwell("plate_next") { onEvent(Ev.Next) } else it }) { onEvent(Ev.Next) }
                }
            }
        }
    }
}

/**
 * 面板键 (v0.2.1, gate C): one key that opens / hides the main window, on the desk by the paper. Always there once the
 * head is tracked; the window itself is moved with the system caption bar under it (hand, ray, eye + pinch).
 */
@Composable
private fun PanelKeyPlate(shown: Boolean) {
    Box(
        Modifier.size(io.embodit.brushtip.domain.PanelToggle.KEY_W_DP.dp, io.embodit.brushtip.domain.PanelToggle.KEY_H_DP.dp).clip(RoundedCornerShape(20.dp)).background(BtColors.PlateInk).padding(horizontal = 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (!shown) return@Box
        CompositionLocalProvider(LocalOnDark provides true) {
            Key(rs(if (WindowCtl.open) R.string.hide_panel else R.string.open_panel), "panel_key", icon = R.drawable.ic_web_asset, height = 64.dp, modifier = Modifier.fillMaxWidth()) { WindowCtl.toggle("key") }
        }
    }
}

/** 提示牌 (design `stagePlate`): one sentence. */
@Composable
private fun HintPlate(state: BtUiState?) {
    Row(
        Modifier.size(PanelSizes.HINT_W.dp, BtScene.HINT_PLATE_H.dp).clip(RoundedCornerShape(20.dp)).background(BtColors.PlateInk).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GAP),
    ) {
        if (state == null) return@Row
        val text = when (StageUi.hint) {
            HintMode.LOOK_AHEAD -> rs(R.string.look_ahead_still)
            HintMode.LOADING -> rs(R.string.loading)
            HintMode.FIND_DESK -> rs(R.string.find_desk)
            HintMode.ALIGN -> alignHint(state)
            HintMode.NONE -> ""
        }
        Text(text, style = BtType.bodySmall, color = BtColors.PlateText, maxLines = 3, modifier = Modifier.weight(1f).probe("hint_text"), onTextLayout = fits("plate/hint"))
    }
}

@Suppress("unused")
private fun keepActive() = ActiveScene.current
