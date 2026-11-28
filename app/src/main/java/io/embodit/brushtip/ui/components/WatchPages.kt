package io.embodit.brushtip.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import io.embodit.brushtip.R
import io.embodit.brushtip.domain.Item
import io.embodit.brushtip.domain.Mode
import io.embodit.brushtip.domain.PerfCurve
import io.embodit.brushtip.domain.Performer
import io.embodit.brushtip.domain.School
import io.embodit.brushtip.domain.WatchCmd
import io.embodit.brushtip.domain.WatchView
import io.embodit.brushtip.domain.ink.SealName
import io.embodit.brushtip.domain.ink.SealStamp
import io.embodit.brushtip.ui.BtController
import io.embodit.brushtip.ui.BtUiState
import io.embodit.brushtip.ui.Content
import io.embodit.brushtip.ui.Ev
import io.embodit.brushtip.ui.SealMaker
import io.embodit.brushtip.ui.WorkNote
import io.embodit.brushtip.ui.debug.probe
import io.embodit.brushtip.ui.scene.BtScene
import io.embodit.brushtip.ui.scene.WatchUi
import io.embodit.brushtip.ui.theme.BtColors
import io.embodit.brushtip.ui.theme.BtType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ================================================================================================= S21 Watch

/** The name of stroke [index] as the performer's timeline calls it (the hand-made table for the sample characters). */
@Composable
private fun watchStrokeName(item: Item, school: School, index: Int): String {
    val zh = zhUi()
    val specs = remember(item.id, school.id, Content.lib.size) {
        Content.styled(item, school)?.let { Performer.specsFor(if (item.isStroke) item.id else item.ch, it) } ?: emptyList()
    }
    val s = specs.getOrNull(index) ?: return ""
    return if (zh) s.zh else s.en
}

@Composable
internal fun viewName(v: WatchView): String = rs(when (v) { WatchView.DESK -> R.string.view_desk; WatchView.TOP -> R.string.view_top; WatchView.SIDE -> R.string.view_side; WatchView.CLOSE -> R.string.view_close })

internal fun speedText(speed: Float): String = if (speed == 1f) "1" else if (speed == 0.5f) "0.5" else "0.25"

/** What the brush is doing right now, in plain words. */
@Composable
private fun watchSegLine(state: BtUiState): String {
    val w = state.watch
    return when {
        w.strokes == 0 -> rs(R.string.watch_loading_sub)
        w.done -> rs(R.string.watch_done_sub)
        w.stepDone && !w.playing -> rs(R.string.watch_step_done)
        else -> w.seg.label(zhUi())
    }
}

/**
 * S21 (v0.2): header (glyph tile, the character, the current stroke, mute), what the brush is doing in plain words,
 * the pressure + speed chart of the current stroke, two switches, [作品] and the primary [跟着写 ›]. The transport
 * keys live on the plate by the sheet. 3 tabs + 2 switches + 2 keys = 7 controls (the mute key is exempt).
 */
@Composable
internal fun WatchPage(state: BtUiState, onEvent: (Ev) -> Unit) {
    val item = state.item ?: return
    val w = state.watch
    Page(null, bottom = {
        Key(rs(R.string.watch_works), "works", icon = R.drawable.ic_image, modifier = Modifier.weight(1f)) { onEvent(Ev.WorksOpen) }
        Key(rs(R.string.to_write), "to_write", KeyKind.PRIMARY, R.drawable.ic_brush, modifier = Modifier.weight(1.3f)) { onEvent(Ev.OpenIn(item, Mode.WRITE)) }
    }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(72.dp).clip(RoundedCornerShape(14.dp)).background(BtColors.CardFill).probe("watch_tile"), contentAlignment = Alignment.Center) {
                GlyphCanvas(item, state.school, 64.dp, BtColors.CardInk, highlight = if (w.done || w.strokes == 0) -1 else w.stroke, accent = BtColors.Warning)
            }
            Column(Modifier.weight(1f)) {
                Line(rs(R.string.watch_char, charLine(item, state), schoolName(state.school)), "watch_char", BtType.bodySmall, 1, PicoTheme.colorScheme.labelSecondary)
                val title = when {
                    w.strokes == 0 -> rs(R.string.watch_loading)
                    w.done -> rs(R.string.watch_done)
                    else -> rs(R.string.watch_stroke, w.stroke + 1, watchStrokeName(item, state.school, w.stroke))
                }
                Line(title, "watch_stroke", BtType.title, 2)
            }
            IconKey(if (state.prefs.muted) R.drawable.ic_volume_off else R.drawable.ic_volume_up, rs(if (state.prefs.muted) R.string.unmute else R.string.mute), "mute") { onEvent(Ev.SetMuted(!state.prefs.muted)) }
        }
        Line(watchSegLine(state), "watch_seg", BtType.body, 2, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp))
        // the chart, or one line in its place: the page keeps its height
        Box(Modifier.fillMaxWidth().height(CHART_H.dp).clip(RoundedCornerShape(14.dp)).background(BtColors.CardFill).padding(horizontal = 12.dp, vertical = 8.dp).probe("watch_chart"), contentAlignment = Alignment.Center) {
            val curve = WatchUi.curve
            if (!w.curves) Text(rs(R.string.watch_curves_hint), style = BtType.bodySmall, color = BtColors.CardInk, maxLines = 3, textAlign = TextAlign.Center, onTextLayout = fits("text/watch_curves_hint"))
            else if (curve == null || w.strokes == 0) Text(rs(R.string.watch_curves_wait), style = BtType.bodySmall, color = BtColors.CardInk, maxLines = 3, textAlign = TextAlign.Center, onTextLayout = fits("text/watch_curves_wait"))
            else CurveChart(curve, if (w.done) 1f else WatchUi.fraction)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
            HalfSwitch(rs(R.string.watch_curves), w.curves, "curves") { onEvent(Ev.WatchCurves(it)) }
            HalfSwitch(rs(R.string.watch_numbers), w.numbers, "numbers") { onEvent(Ev.WatchNumbers(it)) }
        }
    }
}

private const val CHART_H = 104

/** A switch with its label in half a row (64 dp high, the same target as [SwitchRow]). */
@Composable
private fun RowScope.HalfSwitch(label: String, checked: Boolean, name: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.weight(1f).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = label, style = BtType.bodySmall, color = PicoTheme.colorScheme.labelPrimary, maxLines = 2, modifier = Modifier.weight(1f).probe(name), onTextLayout = fits("label/$name"))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.probe("${name}_switch"))
    }
}

/** Pressure (cinnabar, thick = pressed) and speed (amber) over the stroke's time on the paper, with the play head. */
@Composable
private fun CurveChart(curve: PerfCurve, fraction: Float) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Dot(BtColors.DangerKey, 10.dp)
            Text(rs(R.string.watch_legend_p), style = BtType.label, color = BtColors.CardInk, maxLines = 1, onTextLayout = fits("text/watch_legend_p"))
            Box(Modifier.width(8.dp))
            Dot(BtColors.Warning, 10.dp)
            Text(rs(R.string.watch_legend_v), style = BtType.label, color = BtColors.CardInk, maxLines = 1, onTextLayout = fits("text/watch_legend_v"))
        }
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            val w = size.width
            val h = size.height
            val n = curve.p.size
            if (n < 2) return@Canvas
            val vMax = (curve.v.maxOrNull() ?: 1f).coerceAtLeast(1f)
            fun path(a: FloatArray, top: Float): Path {
                val p = Path()
                for (i in 0 until n) {
                    val x = w * i / (n - 1)
                    val y = h - 2f - (h - 4f) * (a[i] / top).coerceIn(0f, 1f)
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                return p
            }
            drawLine(BtColors.CardInkDim.copy(alpha = 0.35f), Offset(0f, h - 1f), Offset(w, h - 1f), 1f)
            drawPath(path(curve.v, vMax), BtColors.Warning, style = Stroke(width = 2.dp.toPx()))
            drawPath(path(curve.p, 1f), BtColors.DangerKey, style = Stroke(width = 3.dp.toPx()))
            val x = w * fraction.coerceIn(0f, 1f)
            drawLine(Color.White, Offset(x, 0f), Offset(x, h), 2.dp.toPx())
        }
    }
}

// ================================================================================================= Watch plate

/**
 * The plate by the Watch sheet (ink-brush design `edgeCard`, dark plate style): what is being written,
 * then ⏮ ▶/⏸ ⏭ [1×] [视角]. After the seal the middle key is [重播]. Every key sends an `Ev`.
 */
@Composable
internal fun WatchPlate(state: BtUiState?) {
    Column(
        Modifier.size(PanelSizes.WATCH_W.dp, BtScene.WATCH_PLATE_H.dp).clip(RoundedCornerShape(20.dp)).background(BtColors.PlateInk).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        if (state == null) return@Column
        val item = state.item ?: return@Column
        val w = state.watch
        val onEvent: (Ev) -> Unit = BtController::onEvent
        CompositionLocalProvider(LocalOnDark provides true) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GAP)) {
                Column(Modifier.weight(1f).probe("wplate_label")) {
                    Text(rs(R.string.watch_plate_label, itemLabel(item, state)), style = BtType.bodySmall, color = BtColors.PlateText, maxLines = 1, onTextLayout = fits("plate/watch_label"))
                    Text(rs(R.string.watch_plate_drag), style = BtType.label, color = BtColors.CardInkDim, maxLines = 2, onTextLayout = fits("plate/watch_drag"))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP), verticalAlignment = Alignment.CenterVertically) {
                IconKey(R.drawable.ic_skip_previous, rs(R.string.watch_prev), "wplate_prev") { onEvent(Ev.Watch(WatchCmd.Prev)) }
                if (w.done) Key(rs(R.string.watch_replay), "wplate_play", KeyKind.PRIMARY, modifier = Modifier.weight(1f)) { onEvent(Ev.Watch(WatchCmd.Replay)) }
                else Key(rs(if (w.playing) R.string.watch_pause else R.string.watch_play), "wplate_play", KeyKind.PRIMARY, modifier = Modifier.weight(1f)) { onEvent(Ev.Watch(WatchCmd.Toggle)) }
                IconKey(R.drawable.ic_skip_next, rs(R.string.watch_next), "wplate_next", enabled = !w.done) { onEvent(Ev.Watch(WatchCmd.Next)) }
                Key(rs(R.string.watch_speed, speedText(w.speed)), "wplate_speed", modifier = Modifier.width(96.dp)) { onEvent(Ev.WatchSpeed(null)) }
                Key(rs(R.string.view_key, viewName(w.view)), "wplate_view", modifier = Modifier.width(136.dp)) { onEvent(Ev.WatchSetView(null)) }
            }
        }
    }
}

// ================================================================================================= S22 Works

/**
 * S22 (v0.2): the saved sheets, newest first: the picture, "n / N" with ◀ ▶, [存到相册], [删除] (asks once, in
 * place), back. A drill-down page of S21: no TabBar, a back key (design `tabBarRule`).
 */
@Composable
internal fun WorksPage(state: BtUiState, onEvent: (Ev) -> Unit) {
    val works = state.works
    val i = state.workIndex.coerceIn(0, (works.size - 1).coerceAtLeast(0))
    val entry = works.getOrNull(i)
    val back: @Composable RowScope.() -> Unit = { IconKey(R.drawable.ic_arrow_back, rs(R.string.back), "works_back") { onEvent(Ev.WorksBack) } }
    if (entry == null) {
        Page(rs(R.string.works_title), leading = back, bottom = {
            Key(rs(R.string.works_go_watch), "works_go_watch", KeyKind.PRIMARY, R.drawable.ic_visibility, modifier = Modifier.fillMaxWidth()) { onEvent(Ev.WorksBack) }
        }) {
            Box(Modifier.fillMaxWidth().probe("works_empty_tile"), contentAlignment = Alignment.Center) {
                Box(Modifier.size(168.dp).clip(RoundedCornerShape(18.dp)).background(BtColors.Paper), contentAlignment = Alignment.Center) {
                    GlyphCanvas(Item.char("大"), state.school, 132.dp, BtColors.Ink.copy(alpha = 0.18f))
                }
            }
            Line(rs(R.string.works_empty), "works_empty", BtType.body, 3, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            SealRow(state, onEvent)
            sealNote(state.workNote)?.let { Line(it, "works_note", BtType.bodySmall, 2, PicoTheme.colorScheme.labelSecondary, TextAlign.Center, Modifier.fillMaxWidth()) }
        }
        return
    }
    Page(rs(R.string.works_title) + "  " + rs(R.string.works_count, i + 1, works.size), leading = back, bottom = {
        IconKey(R.drawable.ic_chevron_left, rs(R.string.works_prev), "works_prev", enabled = i > 0) { onEvent(Ev.WorkStep(-1)) }
        IconKey(R.drawable.ic_chevron_right, rs(R.string.works_next), "works_next", enabled = i < works.size - 1) { onEvent(Ev.WorkStep(1)) }
        Key(rs(R.string.works_export), "works_export", icon = R.drawable.ic_image, modifier = Modifier.weight(1f)) { onEvent(Ev.WorkExport) }
        Key(rs(if (state.workAsk) R.string.works_delete_ask else R.string.works_delete), "works_delete", KeyKind.DANGER, modifier = Modifier.weight(1f)) { onEvent(Ev.WorkDelete) }
    }) {
        val image by produceState<ImageBitmap?>(null, entry.id, state.sealRev) { value = BtController.workImage(entry) }
        Box(Modifier.fillMaxWidth().probe("works_sheet"), contentAlignment = Alignment.Center) {
            Box(Modifier.size(150.dp).clip(RoundedCornerShape(10.dp)).background(BtColors.Paper), contentAlignment = Alignment.Center) {
                image?.let { Image(bitmap = it, contentDescription = entry.char, modifier = Modifier.fillMaxSize()) }
            }
        }
        val date = remember(entry.timestamp) { SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(entry.timestamp)) }
        Line(rs(R.string.works_caption, entry.char, schoolName(School.byId(entry.schoolId)), date), "works_caption", BtType.bodySmall, 1, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        val note = when (state.workNote) {
            WorkNote.EXPORTED -> rs(R.string.works_exported)
            WorkNote.EXPORT_FAILED -> rs(R.string.works_export_failed)
            WorkNote.DELETED -> rs(R.string.works_deleted)
            else -> sealNote(state.workNote) ?: rs(R.string.works_hint)
        }
        SealRow(state, onEvent)
        Line(note, "works_note", BtType.bodySmall, 2, PicoTheme.colorScheme.labelSecondary, TextAlign.Center, Modifier.fillMaxWidth())
    }
}

@Composable
private fun sealNote(note: WorkNote?): String? = when (note) {
    WorkNote.SEAL_SET -> rs(R.string.seal_set)
    WorkNote.SEAL_SET_SOME -> rs(R.string.seal_set_some)
    WorkNote.SEAL_EMPTY -> rs(R.string.seal_empty)
    else -> null
}

/**
 * S22, v0.3.1: the user's own seal. The print of what is typed (or of the seal in use), a field for the name and the
 * key that cuts it: every sheet from then on carries it, and the saved ones are sealed again.
 */
@Composable
private fun SealRow(state: BtUiState, onEvent: (Ev) -> Unit) {
    val typed = state.sealText
    val inUse = state.prefs.sealName
    val shown = typed.ifEmpty { SealName.DEFAULT }
    val art by produceState<ImageBitmap?>(null, shown) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val face = SealMaker.face(shown)
            if (face.isEmpty()) null else runCatching {
                val px = 144
                android.graphics.Bitmap.createBitmap(SealStamp.art(face, px, SealName.EXTENT, SealName.FILL), px, px, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
            }.getOrNull()
        }
    }
    Row(Modifier.fillMaxWidth().probe("seal_row"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(6.dp)).background(BtColors.Paper).probe("seal_preview"), contentAlignment = Alignment.Center) {
            art?.let { Image(bitmap = it, contentDescription = rs(R.string.seal_preview, shown), modifier = Modifier.size(56.dp)) }
        }
        TextField(
            value = typed,
            onValueChange = { onEvent(Ev.SealText(it)) },
            modifier = Modifier.weight(1f).heightIn(min = 64.dp).probe("seal_input"),
            singleLine = true,
            placeholder = { Text(rs(R.string.seal_placeholder), style = BtType.bodySmall) },
        )
        Key(rs(if (state.sealBusy) R.string.seal_busy else R.string.seal_apply), "seal_apply", KeyKind.PRIMARY, enabled = !state.sealBusy && typed != inUse) { onEvent(Ev.SealApply) }
    }
}
