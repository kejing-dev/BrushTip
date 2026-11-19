package io.embodit.brushtip.ui.components

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Slider
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import io.embodit.brushtip.BuildConfig
import io.embodit.brushtip.R
import io.embodit.brushtip.domain.Hand
import io.embodit.brushtip.domain.Item
import io.embodit.brushtip.domain.Lessons
import io.embodit.brushtip.domain.School
import io.embodit.brushtip.domain.SheetPreset
import io.embodit.brushtip.domain.Speed
import io.embodit.brushtip.domain.StrokeWords
import io.embodit.brushtip.platform.Advance
import io.embodit.brushtip.platform.Lang
import io.embodit.brushtip.platform.Volume
import io.embodit.brushtip.ui.BtUiState
import io.embodit.brushtip.ui.Confirm
import io.embodit.brushtip.ui.Content
import io.embodit.brushtip.ui.Ev
import io.embodit.brushtip.ui.Screen
import io.embodit.brushtip.ui.debug.probe
import io.embodit.brushtip.ui.theme.BtColors
import io.embodit.brushtip.ui.theme.BtType
import io.embodit.brushtip.ui.window.WindowCtl
import kotlinx.coroutines.delay

/** The window's content for the current state (design `states[].panel`). */
@Composable
internal fun WindowContent(state: BtUiState, onEvent: (Ev) -> Unit) {
    when (state.screen) {
        Screen.LOADING -> LoadingPage()
        Screen.WELCOME -> WelcomePage(onEvent)
        Screen.FIND_DESK -> FindDeskPage(onEvent)
        Screen.DROP_FRAME -> DropPage(state, onEvent)
        Screen.ALIGN, Screen.REALIGN -> AlignPage(state, onEvent)
        Screen.ALIGNED -> AlignedPage()
        Screen.COPYBOOK -> if (state.schoolPicker) SchoolPage(state, onEvent) else CopybookPage(state, onEvent)
        Screen.PRACTICE -> if (state.more) MorePage(state, onEvent) else PracticePage(state, onEvent)
        Screen.DONE -> DonePage(state, onEvent)
        Screen.ANY_CHAR -> AnyCharPage(state, onEvent)
        Screen.IMPORT -> ImportPage(state, onEvent)
        Screen.SETTINGS -> when (state.settingsSub) {
            'a' -> PaperSettings(state, onEvent)
            'b' -> BrushSettings(state, onEvent)
            'c' -> SoundSettings(state, onEvent)
            'd' -> AboutPage(state, onEvent)
            'h' -> HowToPage(onEvent)
            'l' -> LicensePage(onEvent)
            's' -> SourcesPage(onEvent)
            else -> SettingsHome(state, onEvent)
        }
        Screen.CONFIRM -> ConfirmPage(state, onEvent)
        Screen.PAPER_THERE -> PaperTherePage(state, onEvent)
        Screen.VIRTUAL_DESK -> DeskPage(state, onEvent)
        Screen.LOST -> LostPage(state, onEvent)
        Screen.NO_PERMISSION -> PermissionPage(state, onEvent)
        Screen.TRACE_IMAGE -> TracePage(state, onEvent)
        Screen.WATCH -> WatchPage(state, onEvent)
        Screen.WORKS -> WorksPage(state, onEvent)
    }
}

// ================================================================================================= helpers

@Composable
private fun BackKey(name: String = "back", onClick: () -> Unit) = IconKey(R.drawable.ic_arrow_back, rs(R.string.back), name, onClick = onClick)

/**
 * [退出应用] in the title row of every settings sub-page (D26 / gate exit-first-page): settings opens on its home page
 * with [叫回面前] [退出应用] fixed at the bottom, and each drill-down page keeps the quit key in view too.
 */
@Composable
// gate:allow exit-first-page settings opens on its home page with [退出应用] fixed at the bottom, and every sub-page (paper, brush, sound, about, how-to, licence) carries this quit key in its title row
private fun QuitKey(name: String, onEvent: (Ev) -> Unit) = Key(rs(R.string.quit), name, KeyKind.DANGER, R.drawable.ic_logout) { onEvent(Ev.ExitAsk) }

/** The mute key that stays on the main pages (profile B31 exception "常显静音", D15). */
@Composable
private fun MuteKey(state: BtUiState, onEvent: (Ev) -> Unit) =
    IconKey(if (state.prefs.muted) R.drawable.ic_volume_off else R.drawable.ic_volume_up, rs(if (state.prefs.muted) R.string.unmute else R.string.mute), "mute") { onEvent(Ev.SetMuted(!state.prefs.muted)) }

/**
 * A forward key (下一笔 / 写完了 / 下一个字 / 对好了, design `input.penGrip`): fires on release over the key (the system
 * button), or in dwell mode after the gaze rests on it 0.8 s.
 */
@Composable
private fun ForwardKey(state: BtUiState, text: String, name: String, kind: KeyKind = KeyKind.PRIMARY, icon: Int? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val dwell = state.prefs.advance == Advance.DWELL
    Key(text, name, kind, icon, modifier = if (dwell) modifier.dwell(name, onClick) else modifier, onClick = onClick)
}

/** Gaze dwell: hovering 0.8 s fires [onFire] once per hover (design T6 option "注视停留 0.8 秒"). */
@Composable
internal fun Modifier.dwell(name: String, onFire: () -> Unit): Modifier {
    val handler = remember { Handler(Looper.getMainLooper()) }
    val fire = remember(onFire) { Runnable { io.embodit.brushtip.platform.BtLog.i("DWELL fire $name"); onFire() } }
    DisposableEffect(Unit) { onDispose { handler.removeCallbacksAndMessages(null) } }
    return this.pointerInput(name) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                when (e.type) {
                    PointerEventType.Enter -> {
                        handler.removeCallbacksAndMessages(null)
                        handler.postDelayed(fire, 800)
                    }
                    PointerEventType.Exit, PointerEventType.Press -> handler.removeCallbacksAndMessages(null)
                    else -> Unit
                }
            }
        }
    }
}

@Composable
internal fun schoolName(s: School): String = rs(when (s.id) { "liu" -> R.string.school_liu; "ou" -> R.string.school_ou; "zhao" -> R.string.school_zhao; else -> R.string.school_yan })

@Composable
internal fun setName(i: Int): String = rs(Lessons.SETS.getOrNull(i)?.let { SET_NAMES[it.id] } ?: R.string.set_mine)

private val SET_NAMES = mapOf(
    "basics" to R.string.set_basics, "count" to R.string.set_count, "people" to R.string.set_people, "nature" to R.string.set_nature, "yong" to R.string.set_yong,
    "daily" to R.string.set_daily, "door" to R.string.set_door, "thousand" to R.string.set_thousand, "duobao" to R.string.set_duobao, "qinli" to R.string.set_qinli,
    "xuanmi" to R.string.set_xuanmi, "jiucheng" to R.string.set_jiucheng, "danba" to R.string.set_danba, "sanmen" to R.string.set_sanmen,
)
private val SET_SLOGANS = mapOf(
    "basics" to R.string.set_basics_slogan, "count" to R.string.set_count_slogan, "people" to R.string.set_people_slogan, "nature" to R.string.set_nature_slogan, "yong" to R.string.set_yong_slogan,
    "daily" to R.string.set_daily_slogan, "door" to R.string.set_door_slogan, "thousand" to R.string.set_thousand_slogan, "duobao" to R.string.set_duobao_slogan, "qinli" to R.string.set_qinli_slogan,
    "xuanmi" to R.string.set_xuanmi_slogan, "jiucheng" to R.string.set_jiucheng_slogan, "danba" to R.string.set_danba_slogan, "sanmen" to R.string.set_sanmen_slogan,
)
internal val SET_SOURCES = mapOf(
    "basics" to R.string.set_basics_source, "count" to R.string.set_count_source, "people" to R.string.set_people_source, "nature" to R.string.set_nature_source, "yong" to R.string.set_yong_source,
    "daily" to R.string.set_daily_source, "door" to R.string.set_door_source, "thousand" to R.string.set_thousand_source, "duobao" to R.string.set_duobao_source, "qinli" to R.string.set_qinli_source,
    "xuanmi" to R.string.set_xuanmi_source, "jiucheng" to R.string.set_jiucheng_source, "danba" to R.string.set_danba_source, "sanmen" to R.string.set_sanmen_source,
)

/** Full title of a classic: transliteration + translation in English (q3-2), title + calligrapher + year in Chinese. */
internal val SET_FULL = mapOf(
    "thousand" to R.string.set_thousand_full, "duobao" to R.string.set_duobao_full, "qinli" to R.string.set_qinli_full, "xuanmi" to R.string.set_xuanmi_full,
    "jiucheng" to R.string.set_jiucheng_full, "danba" to R.string.set_danba_full, "sanmen" to R.string.set_sanmen_full,
)

/** The row after the built-in sets is 我的 (any character / my copybook image). */
internal val MINE_INDEX: Int
    get() = Lessons.SETS.size

@Composable
private fun setSlogan(i: Int): String = rs(Lessons.SETS.getOrNull(i)?.let { SET_SLOGANS[it.id] } ?: R.string.set_mine_slogan)

/** "永 yǒng · 长久，永远" / "永 yǒng · forever" (q3-2): the character, its reading and a one-line meaning in the UI language. */
@Composable
internal fun charLine(item: Item, state: BtUiState): String = if (item.isStroke) itemLabel(item, state) else Content.dict.label(item.ch, zhUi())

/** The short name of an item: a stroke's name, or the bare character (it is never translated). */
@Composable
internal fun itemLabel(item: Item, state: BtUiState): String {
    if (item.isStroke) {
        val kinds = Content.styled(item, state.school)?.strokes?.firstOrNull()?.kinds ?: emptyList()
        return Lessons.basicStrokeName(item, zhUi()) ?: StrokeWords.nameWithPinyin(kinds, zhUi())
    }
    return item.ch
}

@Composable
private fun Big(text: String, name: String, color: Color = PicoTheme.colorScheme.labelPrimary, align: TextAlign = TextAlign.Center) =
    Line(text, name, BtType.titleLarge, 3, color, align, Modifier.fillMaxWidth())

@Composable
private fun Small(text: String, name: String, lines: Int = 3, align: TextAlign = TextAlign.Center) =
    Line(text, name, BtType.bodySmall, lines, PicoTheme.colorScheme.labelSecondary, align, Modifier.fillMaxWidth())

// ================================================================================================= S00 / S01 / S02

@Composable
private fun LoadingPage() {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(modifier = Modifier.size(56.dp).probe("loading_ring"))
        Big(rs(R.string.loading), "loading")
    }
}

@Composable
private fun WelcomePage(onEvent: (Ev) -> Unit) {
    Page(null, bottom = {
        Key(rs(R.string.try_virtual), "try_virtual", modifier = Modifier.weight(1f)) { onEvent(Ev.TryVirtual) }
        Key(rs(R.string.start), "start", KeyKind.PRIMARY, R.drawable.ic_brush, modifier = Modifier.weight(1f)) { onEvent(Ev.Start) }
    }) {
        Big(rs(R.string.app_title), "app_title")
        Line(rs(R.string.welcome_1), "welcome_1", BtType.body, 3, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        WelcomeSteps()
        Line(rs(R.string.welcome_2), "welcome_2", BtType.bodySmall, 3, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Small(rs(R.string.welcome_3), "welcome_3")
    }
}

/** S01: the three steps as cards (round 2, q1-1: the welcome page was too short for the 25 % blank rule). */
@Composable
private fun WelcomeSteps() {
    Row(Modifier.fillMaxWidth().probe("welcome_steps"), horizontalArrangement = Arrangement.spacedBy(GAP)) {
        listOf(R.drawable.ic_crop_free to R.string.step_paper, R.drawable.ic_visibility to R.string.step_watch, R.drawable.ic_brush to R.string.step_write).forEachIndexed { i, (ic, t) ->
            Column(Modifier.weight(1f).height(92.dp).clip(RoundedCornerShape(16.dp)).background(BtColors.CardFill).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
                Icon(painter = painterResource(ic), contentDescription = null, modifier = Modifier.size(28.dp), tint = BtColors.CardInk)
                Text("${i + 1} · " + rs(t), style = BtType.label, color = BtColors.CardInk, maxLines = 2, textAlign = TextAlign.Center, onTextLayout = fits("text/step_$i"))
            }
        }
    }
}

@Composable
private fun FindDeskPage(onEvent: (Ev) -> Unit) {
    Page(null, bottom = { Key(rs(R.string.use_virtual_now), "use_virtual_now", icon = R.drawable.ic_desk, modifier = Modifier.fillMaxWidth()) { onEvent(Ev.UseVirtual) } }) {
        Box(Modifier.fillMaxWidth().probe("finding"), contentAlignment = Alignment.Center) { CircularProgressIndicator(modifier = Modifier.size(64.dp)) }
        Big(rs(R.string.find_desk), "find_desk")
        Small(rs(R.string.find_desk_sub), "find_desk_sub")
    }
}

// ================================================================================================= S03 / S04 / S06 / S19

@Composable
private fun DropPage(state: BtUiState, onEvent: (Ev) -> Unit) {
    val a = state.align
    val canCancel = a?.previous != null || state.returnTo != null
    Page(rs(R.string.drop_title), bottom = if (canCancel) ({ Key(rs(R.string.cancel), "drop_cancel", modifier = Modifier.fillMaxWidth()) { onEvent(Ev.AlignCancel) } }) else null) {
        Small(rs(R.string.drop_sub), "drop_sub", align = TextAlign.Start)
        LabelRow(rs(R.string.paper_size), "paper_size") {}
        Segments(
            listOf(SheetPreset.A4 to "A4", SheetPreset.XUAN28 to "28 × 28", SheetPreset.XUAN34 to "34 × 34", SheetPreset.CUSTOM to rs(R.string.custom)),
            a?.preset ?: SheetPreset.A4, "preset", 100,
        ) { onEvent(Ev.Preset(it)) }
        Small(rs(R.string.drop_ray_hint), "drop_ray_hint", align = TextAlign.Start)
    }
}

@Composable
internal fun alignHint(state: BtUiState): String {
    val a = state.align ?: return ""
    val d = a.draft ?: return rs(R.string.drop_title)
    if (a.realign) return rs(R.string.realign_title)
    val i = d.nextCorner ?: return rs(R.string.align_all)
    return rs(R.string.align_corner, i + 1, rs(listOf(R.string.corner_ll, R.string.corner_lr, R.string.corner_ur, R.string.corner_ul)[i]))
}

@Composable
private fun AlignPage(state: BtUiState, onEvent: (Ev) -> Unit) {
    val a = state.align
    val realign = state.screen == Screen.REALIGN
    Page(alignHint(state), bottom = {
        if (realign || a?.previous != null && state.returnTo != null) Key(rs(R.string.cancel), "align_cancel", modifier = Modifier.weight(1f)) { onEvent(Ev.AlignCancel) }
        else Key(rs(R.string.redo), "align_redo", icon = R.drawable.ic_restart_alt, modifier = Modifier.weight(1f)) { onEvent(Ev.AlignRedo) }
        ForwardKey(state, rs(R.string.aligned_ok), "align_done", icon = R.drawable.ic_check, modifier = Modifier.weight(1f)) { onEvent(Ev.AlignDone) }
    }) {
        if (realign) Small(rs(R.string.realign_sub), "realign_sub", align = TextAlign.Start)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP), verticalAlignment = Alignment.CenterVertically) {
            CornerDiagram(a?.draft?.moved ?: List(4) { false }, a?.draft?.nextCorner)
            Line(rs(R.string.stick_turn), "stick_turn", BtType.bodySmall, 3, modifier = Modifier.weight(1f))
        }
        LabelRow(rs(R.string.lift_q, String.format(java.util.Locale.US, "%+.0f", a?.liftMm ?: 0f)), "lift") {
            IconKey(R.drawable.ic_remove, rs(R.string.lift_down), "lift_down") { onEvent(Ev.Lift(-1f)) }
            IconKey(R.drawable.ic_add, rs(R.string.lift_up), "lift_up") { onEvent(Ev.Lift(1f)) }
        }
    }
}

/** Four corners ① near left … ④ far left: green = placed, amber = the one to drag (design S04). */
@Composable
private fun CornerDiagram(moved: List<Boolean>, next: Int?) {
    Box(Modifier.size(width = 120.dp, height = 132.dp).clip(RoundedCornerShape(12.dp)).background(BtColors.CardFill).probe("corners")) {
        val pos = listOf(Alignment.BottomStart, Alignment.BottomEnd, Alignment.TopEnd, Alignment.TopStart)
        pos.forEachIndexed { i, al ->
            val c = when {
                moved[i] -> BtColors.CornerOk
                next == i -> BtColors.CornerNow
                else -> BtColors.CardInkDim
            }
            Box(Modifier.align(al).padding(10.dp).size(34.dp).clip(CircleShape).background(c), contentAlignment = Alignment.Center) {
                Text(if (moved[i]) "✓" else "${i + 1}", color = BtColors.OnFill, style = BtType.label)
            }
        }
    }
}

@Composable
private fun AlignedPage() {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(painter = painterResource(R.drawable.ic_check_circle), contentDescription = null, modifier = Modifier.size(72.dp), tint = BtColors.Success)
        Big(rs(R.string.aligned), "aligned")
    }
}

// ================================================================================================= S07 copybook

@Composable
private fun CopybookPage(state: BtUiState, onEvent: (Ev) -> Unit) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
        // left: the set rows (one control, design M2); 14 sets + 我的 scroll, the chosen row is brought into view
        val scroll = rememberScrollState()
        val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 52.dp.toPx() }
        androidx.compose.runtime.LaunchedEffect(state.setIndex) { scroll.animateScrollTo(((state.setIndex - 3) * rowPx).toInt().coerceAtLeast(0)) }
        Column(Modifier.width(176.dp).fillMaxHeight().verticalScroll(scroll).probe("set_list"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in 0..MINE_INDEX) {
                val sel = state.setIndex == i
                Box(
                    Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp)).background(if (sel) BtColors.SelectedRow else Color.Transparent).clickable { onEvent(Ev.PickSet(i)) }.padding(horizontal = 12.dp).probe("set_$i"),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(setName(i), style = BtType.bodySmall, color = if (sel) BtColors.OnFill else PicoTheme.colorScheme.labelPrimary, maxLines = 2, onTextLayout = fits("text/set_$i"))
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Line(setSlogan(state.setIndex), "slogan", BtType.bodySmall, 3, modifier = Modifier.weight(1f))
                Key(schoolName(state.school) + " ›", "school", icon = R.drawable.ic_school) { onEvent(Ev.OpenSchools) }
            }
            Lessons.SETS.getOrNull(state.setIndex)?.let { SET_FULL[it.id] }?.let { Line(rs(it), "set_full", BtType.label, 3, PicoTheme.colorScheme.labelSecondary, modifier = Modifier.fillMaxWidth()) }
            if (state.setIndex >= MINE_INDEX) MineCards(state, onEvent) else SetCells(state, onEvent)
        }
    }
}

@Composable
private fun SetCells(state: BtUiState, onEvent: (Ev) -> Unit) {
    val set = Lessons.SETS[state.setIndex]
    val items = set.items
    // v0.2: every set has 10-15 items; five 56 dp tiles per row keep the start key on the page
    val dense = items.size > 8
    val tight = items.size > 10
    val perRow = if (tight) 6 else if (dense) 5 else if (items.size > 5) 4 else 3
    val gap = if (tight) 6.dp else if (dense) 8.dp else GAP
    Column(Modifier.fillMaxWidth().probe("cells"), verticalArrangement = Arrangement.spacedBy(gap)) {
        items.chunked(perRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { item ->
                    val p = state.progress.of(item.id)
                    Column(
                        Modifier.size(width = if (tight) 48.dp else if (dense) 56.dp else 64.dp, height = if (dense) 64.dp else 72.dp).clip(RoundedCornerShape(14.dp)).background(BtColors.CardFill).clickable { onEvent(Ev.OpenItem(item)) }.probe("cell_${item.id}"),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        GlyphCanvas(item, state.school, if (tight) 42.dp else if (dense) 46.dp else 52.dp, BtColors.CardInk)
                        Spacer(Modifier.height(if (dense) 2.dp else 4.dp))
                        Dot(if (p.practiced) BtColors.Success else if (p.watched) BtColors.CardInkDim else Color.Transparent)
                    }
                }
            }
        }
    }
    val done = items.count { state.progress.of(it.id).practiced }
    // v0.2: the start key says which mode the item opens in (the one used last); the count shares its row so 12-15 cells fit
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Line(rs(R.string.practised_n, done, items.size), "practised_n", BtType.label, 2, modifier = Modifier.width(88.dp))
        Key(rs(if (state.mode == io.embodit.brushtip.domain.Mode.WATCH) R.string.start_watch else R.string.start_write), "start_set", KeyKind.PRIMARY, R.drawable.ic_play_arrow, modifier = Modifier.weight(1f)) { onEvent(Ev.StartSet) }
    }
}

@Composable
private fun MineCards(state: BtUiState, onEvent: (Ev) -> Unit) {
    Key(rs(R.string.any_char), "any_char", icon = R.drawable.ic_keyboard, modifier = Modifier.fillMaxWidth().height(80.dp), height = 80.dp) { onEvent(Ev.AnyCharOpen) }
    Small(rs(R.string.any_char_sub), "any_char_sub", 2, TextAlign.Start)
    Key(rs(R.string.import_img), "import_img", icon = R.drawable.ic_image, modifier = Modifier.fillMaxWidth().height(80.dp), height = 80.dp) { onEvent(Ev.ImportOpen) }
    Small(rs(R.string.import_img_sub), "import_img_sub", 2, TextAlign.Start)
}

@Composable
private fun SchoolPage(state: BtUiState, onEvent: (Ev) -> Unit) {
    Page(rs(R.string.school_title), leading = { BackKey("school_back") { onEvent(Ev.PickSchool(null)) } }) {
        val sample = Item.char("永")
        School.ALL.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                row.forEach { sc ->
                    val sel = sc.id == state.school.id
                    Row(
                        Modifier.weight(1f).height(128.dp).clip(RoundedCornerShape(18.dp)).background(if (sel) BtColors.SelectedRow else BtColors.CardFill).clickable { onEvent(Ev.PickSchool(sc.id)) }.padding(10.dp).probe("school_${sc.id}"),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlyphCanvas(sample, sc, 76.dp, if (sel) BtColors.OnFill else BtColors.CardInk)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            val ink = if (sel) BtColors.OnFill else BtColors.CardInk
                            Text(schoolName(sc), style = BtType.body.copy(fontWeight = FontWeight.SemiBold), color = ink, maxLines = 1, onTextLayout = fits("text/school_name_${sc.id}"))
                            Text(rs(schoolTrait(sc)), style = BtType.label, color = ink, maxLines = 2, onTextLayout = fits("text/school_trait_${sc.id}"))
                            Text(rs(schoolStele(sc)), style = BtType.label, color = ink, maxLines = 2, onTextLayout = fits("text/school_stele_${sc.id}"))
                        }
                    }
                }
            }
        }
        Small(rs(R.string.school_note), "school_note", 2)
    }
}

private fun schoolTrait(s: School) = when (s.id) { "liu" -> R.string.school_liu_trait; "ou" -> R.string.school_ou_trait; "zhao" -> R.string.school_zhao_trait; else -> R.string.school_yan_trait }

private fun schoolStele(s: School) = when (s.id) { "liu" -> R.string.school_liu_stele; "ou" -> R.string.school_ou_stele; "zhao" -> R.string.school_zhao_stele; else -> R.string.school_yan_stele }

// ================================================================================================= S09 practice

@Composable
internal fun strokeLabel(state: BtUiState): String {
    val item = state.item ?: return ""
    val st = Content.styled(item, state.school)?.strokes?.getOrNull(state.stroke) ?: return ""
    return rs(R.string.stroke_of, StrokeWords.name(st.kinds, zhUi()), state.stroke + 1, state.strokeCount)
}

@Composable
private fun mnemonic(state: BtUiState): String {
    val item = state.item ?: return ""
    val st = Content.styled(item, state.school)?.strokes?.getOrNull(state.stroke) ?: return ""
    val zh = zhUi()
    val base = StrokeWords.mnemonic(st.kinds, zh, state.school.k.entry, st.needle)
    val yong = if (item.ch == "永" && !item.isStroke) StrokeWords.yongTerms(state.stroke, zh) else null
    return if (yong != null) "$base · $yong" else base
}

@Composable
private fun PracticePage(state: BtUiState, onEvent: (Ev) -> Unit) {
    val item = state.item ?: return
    val last = state.stroke + 1 >= state.strokeCount
    Page(null, bottom = {
        Key(rs(R.string.replay), "replay", icon = R.drawable.ic_replay, modifier = Modifier.weight(1f)) { onEvent(Ev.Replay) }
        Key(rs(if (state.playing) R.string.pause else R.string.resume), "play_pause", icon = if (state.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, modifier = Modifier.weight(1f)) { onEvent(Ev.PlayPause) }
        Key(rs(R.string.more), "more", icon = R.drawable.ic_more, modifier = Modifier.weight(1f)) { onEvent(Ev.More(true)) }
        ForwardKey(state, rs(if (last) R.string.written_short else R.string.next_stroke), "next", icon = if (last) R.drawable.ic_check else R.drawable.ic_skip_next, modifier = Modifier.weight(1f)) { onEvent(Ev.Next) }
    }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(72.dp).clip(RoundedCornerShape(14.dp)).background(BtColors.CardFill), contentAlignment = Alignment.Center) {
                GlyphCanvas(item, state.school, 64.dp, BtColors.CardInk, highlight = state.stroke, accent = BtColors.Warning)
            }
            Column(Modifier.weight(1f)) {
                Line(charLine(item, state), "char", BtType.bodySmall, 1, PicoTheme.colorScheme.labelSecondary)
                Line(strokeLabel(state), "stroke_label", BtType.title, 2)
            }
            MuteKey(state, onEvent)
        }
        Line(mnemonic(state), "mnemonic", BtType.body, 3, modifier = Modifier.fillMaxWidth())
        StrokeList(state, onEvent)
        Small(practiceInfo(state), "practice_info", 2, TextAlign.Start)
    }
}

/** "颜体 · 速度 正常 · 描红 开 · 练习格 2 / 5": what is in force (round 2, q1-2: a one-stroke page was too short). */
@Composable
private fun practiceInfo(state: BtUiState): String {
    val speed = rs(when (state.prefs.speed) { Speed.SLOW -> R.string.speed_slow; Speed.FAST -> R.string.speed_fast; else -> R.string.speed_normal })
    val outline = rs(if (state.prefs.traceOutline) R.string.outline_on else R.string.outline_off)
    val cells = state.grid?.practice?.size ?: 0
    val cell = if (cells > 0) " · " + rs(R.string.practice_cell, state.progress.practiceCell + 1, cells) else ""
    return "${schoolName(state.school)} · ${rs(R.string.speed)} $speed · $outline$cell"
}

/** The stroke list: one small picture per stroke, the current one lit; tap one to jump there (one control, design M2). */
@Composable
private fun StrokeList(state: BtUiState, onEvent: (Ev) -> Unit) {
    val item = state.item ?: return
    val g = Content.styled(item, state.school) ?: return
    val n = g.strokes.size
    val perRow = if (n <= 7) n else (n + 1) / 2
    // short lists get bigger tiles (round 2, q1-2); 13 strokes still fit two rows of 56 dp
    val tile = if (n <= 5) 72.dp else 56.dp
    Column(Modifier.fillMaxWidth().probe("stroke_list"), verticalArrangement = Arrangement.spacedBy(GAP)) {
        (0 until n).chunked(perRow.coerceAtLeast(1)).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
                row.forEach { i ->
                    val cur = i == state.stroke
                    Box(
                        Modifier.size(tile).clip(RoundedCornerShape(12.dp)).background(if (cur) BtColors.Accent else BtColors.CardFill).clickable { onEvent(Ev.GoStroke(i)) }.probe("stroke_$i"),
                        contentAlignment = Alignment.Center,
                    ) { GlyphCanvas(g, tile - 10.dp, if (cur) BtColors.OnAccent else BtColors.CardInk, only = i) }
                }
            }
        }
    }
}

@Composable
private fun MorePage(state: BtUiState, onEvent: (Ev) -> Unit) {
    val p = state.prefs
    Page(rs(R.string.more_title), leading = { BackKey("more_back") { onEvent(Ev.More(false)) } }, bottom = {
        Key(rs(R.string.prev_stroke), "prev", icon = R.drawable.ic_skip_previous, enabled = state.stroke > 0, modifier = Modifier.weight(1f)) { onEvent(Ev.Prev) }
        // v0.2: the same item in Watch mode
        state.item?.let { item -> Key(rs(R.string.to_watch), "to_watch", icon = R.drawable.ic_visibility, modifier = Modifier.weight(1f)) { onEvent(Ev.OpenIn(item, io.embodit.brushtip.domain.Mode.WATCH)) } }
        ForwardKey(state, rs(R.string.written_short), "written", icon = R.drawable.ic_check, modifier = Modifier.weight(1f)) { onEvent(Ev.Written) }
    }) {
        LabelRow(rs(R.string.speed), "speed") {
            Segments(listOf(Speed.SLOW to rs(R.string.speed_slow), Speed.NORMAL to rs(R.string.speed_normal), Speed.FAST to rs(R.string.speed_fast)), p.speed, "speed", 72) { onEvent(Ev.SetSpeed(it)) }
        }
        SwitchRow(rs(if (p.traceOutline) R.string.outline_on else R.string.outline_off), p.traceOutline, "outline") { onEvent(Ev.SetOutline(it)) }
        SwitchRow(rs(if (p.autoPlay) R.string.autoplay_on else R.string.autoplay_off), p.autoPlay, "autoplay") { onEvent(Ev.SetAutoPlay(it)) }
        SwitchRow(rs(if (p.muted) R.string.muted_on else R.string.muted_off), p.muted, "mute_row") { onEvent(Ev.SetMuted(it)) }
    }
}

// ================================================================================================= S10 done

@Composable
private fun DonePage(state: BtUiState, onEvent: (Ev) -> Unit) {
    val item = state.item ?: return
    val full = state.paperFull
    Page(null, bottom = {
        if (full) {
            Key(rs(R.string.realign), "realign", icon = R.drawable.ic_crop_free, modifier = Modifier.weight(1f)) { onEvent(Ev.Realign) }
            Key(rs(R.string.back_copybook), "back_copybook", modifier = Modifier.weight(1f)) { onEvent(Ev.BackToCopybook) }
            ForwardKey(state, rs(R.string.paper_back), "paper_back", modifier = Modifier.weight(1.3f)) { onEvent(Ev.PaperBack) }
        } else {
            Key(rs(R.string.again), "again", icon = R.drawable.ic_replay, modifier = Modifier.weight(1f)) { onEvent(Ev.Again) }
            Key(rs(R.string.back_copybook), "back_copybook", modifier = Modifier.weight(1f)) { onEvent(Ev.BackToCopybook) }
            ForwardKey(state, rs(R.string.next_item), "next_item", icon = R.drawable.ic_skip_next, modifier = Modifier.weight(1f)) { onEvent(Ev.NextItem) }
        }
    }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(88.dp).clip(RoundedCornerShape(16.dp)).background(BtColors.CardFill), contentAlignment = Alignment.Center) {
                GlyphCanvas(item, state.school, 80.dp, BtColors.CardInk)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Line(rs(R.string.done_title, itemLabel(item, state)), "done_title", BtType.titleLarge, 2)
                if (!full) Line(rs(R.string.compare_hint), "done_sub", BtType.body, 2)
            }
        }
        // round 2, q1-7: the full-sheet message as a bar (S10b was short in Chinese)
        if (full) InlineBar(rs(R.string.paper_full), "paper_full", warn = true)
        SwitchRow(rs(if (state.compare) R.string.compare_on else R.string.compare_off), state.compare, "compare") { onEvent(Ev.SetCompare(it)) }
        Small(rs(R.string.done_note, schoolName(state.school)), "done_note", 3, TextAlign.Start)
    }
}

// ================================================================================================= S11 / S12 / S20

@Composable
private fun AnyCharPage(state: BtUiState, onEvent: (Ev) -> Unit) {
    Page(rs(R.string.any_char), leading = { BackKey("any_back") { onEvent(Ev.BackToCopybook) } }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GAP)) {
            TextField(
                value = state.anyText,
                onValueChange = { onEvent(Ev.AnyText(it)) },
                modifier = Modifier.weight(1f).heightIn(min = 64.dp).probe("any_input"),
                singleLine = true,
                placeholder = { Text(rs(R.string.any_placeholder), style = BtType.bodySmall) },
            )
            Key(rs(R.string.any_go), "any_go", KeyKind.PRIMARY, enabled = state.anyText.isNotBlank()) { onEvent(Ev.AnySubmit) }
        }
        state.anyMissing?.let { InlineBar(rs(R.string.any_missing, it), "any_missing", warn = true) }
        Key(rs(R.string.today_char), "today", icon = R.drawable.ic_shuffle, modifier = Modifier.fillMaxWidth()) { onEvent(Ev.Today) }
        val recent = state.progress.recent
        if (recent.isNotEmpty()) {
            Line(rs(R.string.recent), "recent_label", BtType.bodySmall, 1)
            Row(Modifier.fillMaxWidth().probe("recent"), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                recent.take(7).forEach { ch ->
                    Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(BtColors.CardFill).clickable { onEvent(Ev.Recent(ch)) }.probe("recent_$ch"), contentAlignment = Alignment.Center) {
                        GlyphCanvas(Item.char(ch), state.school, 48.dp, BtColors.CardInk)
                    }
                }
            }
        } else {
            // round 2, q1-3: a first visit had nothing under the keys; offer characters to start with
            Line(rs(R.string.try_these), "try_label", BtType.bodySmall, 1)
            Row(Modifier.fillMaxWidth().probe("try_chars"), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                TRY_CHARS.forEach { ch ->
                    Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(BtColors.CardFill).clickable { onEvent(Ev.Recent(ch)) }.probe("try_$ch"), contentAlignment = Alignment.Center) {
                        GlyphCanvas(Item.char(ch), state.school, 48.dp, BtColors.CardInk)
                    }
                }
            }
        }
        Small(rs(R.string.any_lib, Content.lib.size), "any_lib", 1)
    }
}

/** Starters for 写任意字 (everyday words: 你好 书法 学字 爱). */
private val TRY_CHARS = listOf("你", "好", "书", "法", "学", "字", "爱")

@Composable
private fun ImportPage(state: BtUiState, onEvent: (Ev) -> Unit) {
    val im = state.import
    val has = im.uri != null || im.sample
    Page(rs(R.string.import_img), leading = { BackKey("import_back") { onEvent(Ev.BackToCopybook) } }, bottom = {
        ForwardKey(state, rs(R.string.use_this), "use_this", modifier = Modifier.fillMaxWidth()) { if (has) onEvent(Ev.ImportUse) }
    }) {
        Key(rs(if (has) R.string.pick_other else R.string.pick_image), "pick_image", icon = R.drawable.ic_image, modifier = Modifier.fillMaxWidth()) { onEvent(Ev.ImportPick) }
        LabelRow(rs(R.string.scale_pct, im.scalePct), "scale") {
            IconKey(R.drawable.ic_remove, rs(R.string.smaller), "scale_down", enabled = has) { onEvent(Ev.ImportScale(-10)) }
            IconKey(R.drawable.ic_add, rs(R.string.bigger), "scale_up", enabled = has) { onEvent(Ev.ImportScale(10)) }
        }
        SwitchRow(rs(if (im.grid) R.string.grid_on else R.string.grid_off), im.grid, "grid") { onEvent(Ev.ImportGrid(it)) }
        Small(rs(R.string.import_honest), "import_honest", 3, TextAlign.Start)
    }
}

@Composable
private fun TracePage(state: BtUiState, onEvent: (Ev) -> Unit) {
    val im = state.import
    Page(rs(R.string.trace_title), bottom = {
        Key(rs(R.string.pick_other), "trace_other", icon = R.drawable.ic_image, modifier = Modifier.weight(1f)) { onEvent(Ev.ImportOpen) }
        ForwardKey(state, rs(R.string.written), "trace_done", icon = R.drawable.ic_check, modifier = Modifier.weight(1f)) { onEvent(Ev.ImportUse) }
    }) {
        Line(rs(R.string.trace_sub), "trace_sub", BtType.body, 2)
        LabelRow(rs(R.string.scale_pct, im.scalePct), "trace_scale") {
            IconKey(R.drawable.ic_remove, rs(R.string.smaller), "trace_scale_down") { onEvent(Ev.ImportScale(-10)) }
            IconKey(R.drawable.ic_add, rs(R.string.bigger), "trace_scale_up") { onEvent(Ev.ImportScale(10)) }
        }
        Small(rs(R.string.import_honest), "trace_honest", 3, TextAlign.Start)
    }
}

// ================================================================================================= S13 settings

@Composable
private fun SettingsHome(state: BtUiState, onEvent: (Ev) -> Unit) {
    val zh = zhUi()
    Page(rs(R.string.tab_settings), trailing = {
        Key(rs(R.string.lang_switch), "lang_switch", icon = R.drawable.ic_language) { onEvent(Ev.SetLang(if (zh) Lang.EN else Lang.ZH)) }
        MuteKey(state, onEvent)
    }, bottom = {
        Key(rs(R.string.recall), "recall", icon = R.drawable.ic_center_focus_strong, modifier = Modifier.weight(1f)) { onEvent(Ev.Recall) }
        Key(rs(R.string.quit), "quit", KeyKind.DANGER, R.drawable.ic_logout, modifier = Modifier.weight(1f)) { onEvent(Ev.ExitAsk) }
    }) {
        EntryRow(rs(R.string.set_paper), null, "sub_paper", R.drawable.ic_crop_free) { onEvent(Ev.SettingsSub('a')) }
        EntryRow(rs(R.string.set_brush), null, "sub_brush", R.drawable.ic_brush) { onEvent(Ev.SettingsSub('b')) }
        EntryRow(rs(R.string.set_sound), null, "sub_sound", R.drawable.ic_volume_up) { onEvent(Ev.SettingsSub('c')) }
        EntryRow(rs(R.string.set_howto), null, "sub_howto", R.drawable.ic_info) { onEvent(Ev.SettingsSub('h')) }
    }
}

@Composable
private fun PaperSettings(state: BtUiState, onEvent: (Ev) -> Unit) {
    val virtual = state.frame?.virtual != false
    val g = state.grid
    Page(rs(R.string.set_paper), leading = { BackKey("paper_back_key") { onEvent(Ev.SettingsSub(null)) } }, trailing = { QuitKey("quit_a", onEvent) }) {
        LabelRow(rs(R.string.cell_size, state.prefs.cellMm.toInt()) + (g?.let { " · ${it.cols} × ${it.rows}" } ?: ""), "cell") {
            IconKey(R.drawable.ic_remove, rs(R.string.smaller), "cell_down") { onEvent(Ev.CellSize(-5f)) }
            IconKey(R.drawable.ic_add, rs(R.string.bigger), "cell_up") { onEvent(Ev.CellSize(5f)) }
        }
        if (g?.shrunk == true) InlineBar(rs(R.string.cell_shrunk), "cell_shrunk", warn = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
            Key(rs(R.string.paper_back), "paper_back_row", modifier = Modifier.weight(1f)) { onEvent(Ev.PaperBack) }
            Key(rs(R.string.realign), "realign_row", icon = R.drawable.ic_crop_free, enabled = !virtual, modifier = Modifier.weight(1f)) { onEvent(Ev.Realign) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
            Key(rs(R.string.reposition), "reposition", enabled = !virtual, modifier = Modifier.weight(1f)) { onEvent(Ev.Reposition) }
            if (virtual) Key(rs(if (state.deskSeen) R.string.desk_found_real else R.string.have_real_paper), "have_real", icon = R.drawable.ic_desk, modifier = Modifier.weight(1f)) { onEvent(Ev.HaveRealPaper) }
            else Key(rs(R.string.use_virtual), "use_virtual", icon = R.drawable.ic_desk, modifier = Modifier.weight(1f)) { onEvent(Ev.UseVirtual) }
        }
    }
}

@Composable
private fun BrushSettings(state: BtUiState, onEvent: (Ev) -> Unit) {
    val p = state.prefs
    Page(rs(R.string.set_brush), leading = { BackKey("brush_back") { onEvent(Ev.SettingsSub(null)) } }, trailing = { QuitKey("quit_b", onEvent) }, bottom = {
        Key(rs(R.string.recall), "recall_b", icon = R.drawable.ic_center_focus_strong, modifier = Modifier.fillMaxWidth()) { onEvent(Ev.Recall) }
    }) {
        LabelRow(rs(R.string.hand), "hand") { Segments(listOf(Hand.LEFT to rs(R.string.hand_left), Hand.RIGHT to rs(R.string.hand_right)), p.hand, "hand", 88) { onEvent(Ev.SetHand(it)) } }
        LabelRow(rs(R.string.advance), "advance") { Segments(listOf(Advance.PINCH to rs(R.string.advance_pinch), Advance.DWELL to rs(R.string.advance_dwell)), p.advance, "advance", 96) { onEvent(Ev.SetAdvance(it)) } }
        OpacityRow(p.brushOpacity) { onEvent(Ev.SetOpacity(it)) }
    }
}

@Composable
private fun OpacityRow(value: Int, onSet: (Int) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GAP)) {
        Line(rs(R.string.opacity, v.toInt()), "opacity_label", BtType.bodySmall, 2, modifier = Modifier.width(150.dp))
        Slider(value = v, onValueChange = { v = it }, onValueChangeFinished = { onSet(v.toInt()) }, valueRange = 40f..90f, modifier = Modifier.weight(1f).height(48.dp).probe("opacity"))
    }
}

@Composable
private fun SoundSettings(state: BtUiState, onEvent: (Ev) -> Unit) {
    val p = state.prefs
    Page(rs(R.string.set_sound), leading = { BackKey("sound_back") { onEvent(Ev.SettingsSub(null)) } }, trailing = { QuitKey("quit_c", onEvent) }) {
        LabelRow(rs(R.string.volume), "volume") {
            Segments(listOf<Pair<Volume?, String>>(null to rs(R.string.vol_mute), Volume.LOW to rs(R.string.vol_low), Volume.MID to rs(R.string.vol_mid), Volume.HIGH to rs(R.string.vol_high)), if (p.muted) null else p.volume, "volume", 64) { onEvent(Ev.SetVolume(it)) }
        }
        LabelRow(rs(R.string.lang), "lang") {
            Segments(listOf(Lang.SYSTEM to rs(R.string.lang_system), Lang.ZH to "中文", Lang.EN to "English"), p.lang, "lang", 72) { onEvent(Ev.SetLang(it)) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
            Key(rs(R.string.clear_progress), "clear", KeyKind.DANGER, R.drawable.ic_delete_sweep, modifier = Modifier.weight(1f)) { onEvent(Ev.ClearAsk) }
            Key(rs(R.string.about), "about", icon = R.drawable.ic_info, modifier = Modifier.weight(1f)) { onEvent(Ev.SettingsSub('d')) }
        }
    }
}

@Composable
private fun AboutPage(state: BtUiState, onEvent: (Ev) -> Unit) {
    Page(rs(R.string.about), leading = { BackKey("about_back") { onEvent(Ev.SettingsSub('c')) } }, trailing = { QuitKey("quit_d", onEvent) }) {
        // q2-2 (QA #2): the English data / schools paragraphs need 5 and 4 lines; the version shares a row with the
        // licence key so the page still fits without scrolling (D16)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GAP)) {
            Line(rs(R.string.about_version, BuildConfig.VERSION_NAME), "about_version", BtType.bodySmall, 1, modifier = Modifier.weight(1f))
            Key(rs(R.string.sources), "sources", icon = R.drawable.ic_menu_book) { onEvent(Ev.SettingsSub('s')) }
            Key(rs(R.string.license_text), "license", icon = R.drawable.ic_info) { onEvent(Ev.SettingsSub('l')) }
        }
        Line(rs(R.string.about_data), "about_data", BtType.bodySmall, 6)
        Line(rs(R.string.about_schools), "about_schools", BtType.bodySmall, 5)
        Line(rs(R.string.about_credits), "about_credits", BtType.bodySmall, 3)
    }
}

/** The Arphic Public License as shipped (assets/licenses/ARPHICPL.TXT, design N4): readable in the app. */
@Composable
private fun LicensePage(onEvent: (Ev) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val text = remember {
        listOf("ARPHICPL.TXT", "MAKEMEAHANZI-COPYING.txt", "MAKEMEAHANZI-LGPL.txt", "GPL-3.0.txt").joinToString("\n\n" + "=".repeat(40) + "\n\n") { f ->
            f + "\n\n" + runCatching { context.assets.open("licenses/$f").bufferedReader().use { it.readText() } }.getOrDefault("")
        }
    }
    Column(Modifier.fillMaxSize()) {
        TitleRow(rs(R.string.license_title), leading = { BackKey("license_back") { onEvent(Ev.SettingsSub('d')) } }, trailing = { QuitKey("quit_l", onEvent) })
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).probe("license_text")) {
            Text(text, style = BtType.bodySmall, color = PicoTheme.colorScheme.labelPrimary)
        }
    }
}

/** 字帖出处 (q3-3): where every copybook set comes from and under which licence, the dictionary data, the steles. */
@Composable
private fun SourcesPage(onEvent: (Ev) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TitleRow(rs(R.string.sources_title), leading = { BackKey("sources_back") { onEvent(Ev.SettingsSub('d')) } }, trailing = { QuitKey("quit_s", onEvent) })
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).probe("sources_text"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(rs(R.string.about_steles), style = BtType.bodySmall, color = PicoTheme.colorScheme.labelPrimary)
            Text(rs(R.string.about_dict), style = BtType.bodySmall, color = PicoTheme.colorScheme.labelPrimary)
            listOf(R.string.school_yan_stele_note, R.string.school_liu_stele_note, R.string.school_ou_stele_note, R.string.school_zhao_stele_note).forEach {
                Text(rs(it), style = BtType.bodySmall, color = PicoTheme.colorScheme.labelSecondary)
            }
            Lessons.SETS.forEachIndexed { i, set ->
                Text(SET_FULL[set.id]?.let { rs(it) } ?: setName(i), style = BtType.body, color = PicoTheme.colorScheme.labelPrimary)
                Text(rs(SET_SOURCES.getValue(set.id)), style = BtType.bodySmall, color = PicoTheme.colorScheme.labelSecondary)
            }
        }
    }
}

/** 怎么操作 (profile B19): one line per main action, the hand gesture and the controller way. */
@Composable
private fun HowToPage(onEvent: (Ev) -> Unit) {
    Page(rs(R.string.how_to_title), leading = { BackKey("howto_back") { onEvent(Ev.SettingsSub(null)) } }, trailing = { QuitKey("quit_h", onEvent) }) {
        listOf(R.string.how_to_press to R.drawable.ic_check, R.string.how_to_drop to R.drawable.ic_crop_free, R.string.how_to_corner to R.drawable.ic_open_with, R.string.how_to_write to R.drawable.ic_brush, R.string.how_to_panel to R.drawable.ic_center_focus_strong).forEachIndexed { i, (t, ic) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painter = painterResource(ic), contentDescription = null, modifier = Modifier.size(24.dp), tint = PicoTheme.colorScheme.labelPrimary)
                Line(rs(t), "how_to_$i", BtType.bodySmall, 3, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ConfirmPage(state: BtUiState, onEvent: (Ev) -> Unit) {
    val exit = state.confirm == Confirm.EXIT
    Page(null, bottom = {
        Key(rs(R.string.cancel), "confirm_cancel", modifier = Modifier.weight(1f)) { onEvent(Ev.ConfirmCancel) }
        Key(rs(if (exit) R.string.quit_yes else R.string.clear_yes), "confirm_yes", KeyKind.DANGER, if (exit) R.drawable.ic_logout else R.drawable.ic_delete_sweep, modifier = Modifier.weight(1f)) { onEvent(Ev.ConfirmYes) }
    }) {
        Big(rs(if (exit) R.string.quit_q else R.string.clear_q), "confirm_q")
        Small(rs(if (exit) R.string.quit_sub else R.string.clear_sub), "confirm_sub")
        // round 2, q1-4: what is at stake, so the question does not float in an empty window
        ProgressCard(state)
    }
}

/** Progress at a glance: the last item, how many practised / watched, the school. */
@Composable
private fun ProgressCard(state: BtUiState) {
    val p = state.progress
    val practised = p.items.count { it.value.practiced }
    val watched = p.items.count { it.value.watched }
    val last = p.lastItem?.let { Item.parse(it) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(BtColors.CardFill).padding(14.dp).probe("progress_card"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GAP)) {
        Box(Modifier.size(84.dp).clip(RoundedCornerShape(14.dp)).background(BtColors.PlateInk), contentAlignment = Alignment.Center) {
            if (last != null && Content.glyph(last) != null) GlyphCanvas(last, state.school, 76.dp, BtColors.CardInk)
            else Icon(painter = painterResource(R.drawable.ic_brush), contentDescription = null, modifier = Modifier.size(36.dp), tint = BtColors.CardInk)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(rs(R.string.progress_counts, practised, watched), style = BtType.body, color = BtColors.CardInk, maxLines = 2, onTextLayout = fits("text/progress_counts"))
            if (last != null) Text(rs(R.string.back_to, itemLabel(last, state), p.lastStroke + 1), style = BtType.bodySmall, color = BtColors.CardInkDim, maxLines = 2, onTextLayout = fits("text/progress_last"))
            Text(schoolName(state.school), style = BtType.bodySmall, color = BtColors.CardInkDim, maxLines = 1, onTextLayout = fits("text/progress_school"))
        }
    }
}

/** The sheet as aligned, from above: frame, cells, the demo cell (朱砂) and the practice cell (琥珀). */
@Composable
private fun PaperDiagram(state: BtUiState, frame: io.embodit.brushtip.domain.PaperFrame?) {
    val f = frame ?: return
    val g = io.embodit.brushtip.domain.CellGrid.layout(f.widthMm, f.heightMm, state.prefs.cellMm, state.prefs.hand)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(BtColors.CardFill).padding(12.dp).probe("paper_diagram"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GAP)) {
        val h = 128.dp
        val w = h * (f.widthMm / f.heightMm).coerceIn(0.5f, 1.6f)
        androidx.compose.foundation.Canvas(Modifier.size(w, h)) {
            val k = size.height / f.heightMm
            drawRect(BtColors.Paper)
            fun cellRect(c: io.embodit.brushtip.domain.Cell): androidx.compose.ui.geometry.Rect {
                val x = (c.center.x + f.widthMm / 2 - g.cellMm / 2) * k
                val y = (f.heightMm / 2 - c.center.y - g.cellMm / 2) * k
                return androidx.compose.ui.geometry.Rect(x, y, x + g.cellMm * k, y + g.cellMm * k)
            }
            g.all.forEach { c -> val r = cellRect(c); drawRect(BtColors.GridLine, r.topLeft, r.size, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f)) }
            val d = cellRect(g.demo)
            drawRect(BtColors.Accent, d.topLeft, d.size, style = androidx.compose.ui.graphics.drawscope.Stroke(4f))
            g.practice.getOrNull(state.progress.practiceCell)?.let { c -> val r = cellRect(c); drawRect(BtColors.Warning, r.topLeft, r.size, style = androidx.compose.ui.graphics.drawscope.Stroke(4f)) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(rs(R.string.paper_info, f.widthMm.toInt(), f.heightMm.toInt(), g.cols, g.rows), style = BtType.body, color = BtColors.CardInk, maxLines = 2, onTextLayout = fits("text/paper_info"))
            Text(rs(R.string.paper_legend_demo), style = BtType.bodySmall, color = BtColors.CardInkDim, maxLines = 2, onTextLayout = fits("text/paper_demo"))
            Text(rs(R.string.practice_cell, state.progress.practiceCell + 1, g.practice.size), style = BtType.bodySmall, color = BtColors.CardInkDim, maxLines = 1, onTextLayout = fits("text/paper_practice"))
        }
    }
}

// ================================================================================================= S15 / S16 / S17 / S18

@Composable
private fun PaperTherePage(state: BtUiState, onEvent: (Ev) -> Unit) {
    Page(null, bottom = {
        Key(rs(R.string.realign), "there_realign", icon = R.drawable.ic_crop_free, modifier = Modifier.weight(1f)) { onEvent(Ev.Realign) }
        Key(rs(R.string.still_there), "still_there", KeyKind.PRIMARY, R.drawable.ic_check, modifier = Modifier.weight(1f)) { onEvent(Ev.PaperStill) }
    }) {
        Big(rs(R.string.paper_there_q), "paper_there_q")
        val last = state.progress.lastItem?.let { Item.parse(it) }
        if (last != null) Small(rs(R.string.back_to, itemLabel(last, state), state.progress.lastStroke + 1), "back_to")
        if (state.anchorBehind) InlineBar(rs(R.string.paper_behind), "paper_behind", warn = true)
        // round 2, q1-5: show which sheet is meant, so "still there?" can be answered at a glance
        PaperDiagram(state, state.savedFrame ?: state.frame)
    }
}

@Composable
private fun DeskPage(state: BtUiState, onEvent: (Ev) -> Unit) {
    Page(rs(R.string.desk_title), bottom = {
        Key(rs(R.string.desk_to_me), "desk_to_me", icon = R.drawable.ic_center_focus_strong, enabled = !state.headSample, modifier = Modifier.weight(1f)) { onEvent(Ev.DeskToMe) }
        Key(rs(R.string.continue_), "desk_continue", KeyKind.PRIMARY, modifier = Modifier.weight(1f)) { onEvent(Ev.DeskContinue) }
    }) {
        if (state.headSample) InlineBar(rs(R.string.look_ahead_still), "look_ahead", warn = true)
        else Small(rs(R.string.desk_sub), "desk_sub", 3, TextAlign.Start)
        LabelRow(rs(R.string.desk_height, state.prefs.deskHeightCm), "desk_height") {
            IconKey(R.drawable.ic_remove, rs(R.string.lower), "desk_down") { onEvent(Ev.DeskHeight(-1)) }
            IconKey(R.drawable.ic_add, rs(R.string.higher), "desk_up") { onEvent(Ev.DeskHeight(1)) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GAP)) {
            Key(rs(R.string.turn_left), "desk_left", icon = R.drawable.ic_rotate_left, modifier = Modifier.weight(1f)) { onEvent(Ev.DeskTurn(5f)) }
            Key(rs(R.string.turn_right), "desk_right", icon = R.drawable.ic_rotate_right, modifier = Modifier.weight(1f)) { onEvent(Ev.DeskTurn(-5f)) }
        }
    }
}

@Composable
private fun LostPage(state: BtUiState, onEvent: (Ev) -> Unit) {
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(state.lostSinceMs) {
        while (true) {
            delay(500)
            now = android.os.SystemClock.elapsedRealtime()
        }
    }
    val late = now - state.lostSinceMs > 5000
    // round 2, q1-8: the key is there from the start (greyed for the first 5 s, design S17), with the sheet's diagram
    Page(null, bottom = { Key(rs(R.string.realign), "lost_realign", icon = R.drawable.ic_crop_free, enabled = late, modifier = Modifier.fillMaxWidth()) { onEvent(Ev.Realign) } }) {
        Big(rs(R.string.lost_title), "lost_title")
        Small(rs(R.string.lost_sub), "lost_sub")
        PaperDiagram(state, state.frame ?: state.savedFrame)
    }
}

@Composable
private fun PermissionPage(state: BtUiState, onEvent: (Ev) -> Unit) {
    Page(null, bottom = {
        Key(rs(R.string.virtual_first), "virtual_first", icon = R.drawable.ic_desk, modifier = Modifier.weight(1f)) { onEvent(Ev.UseVirtual) }
        Key(rs(if (state.permissionDenied > 1) R.string.go_settings else R.string.grant), "grant", KeyKind.PRIMARY, modifier = Modifier.weight(1f)) { onEvent(Ev.Grant) }
    }) {
        Big(rs(R.string.perm_title), "perm_title")
        Small(rs(R.string.perm_spatial_missing), "perm_sub")
        // round 2, q1-6: what the permission is (and is not) used for, one line each
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(BtColors.CardFill).padding(14.dp).probe("perm_uses"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(R.drawable.ic_desk to R.string.perm_use_desk, R.drawable.ic_crop_free to R.string.perm_use_paper, R.drawable.ic_visibility to R.string.perm_use_nocam).forEachIndexed { i, (ic, t) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painter = painterResource(ic), contentDescription = null, modifier = Modifier.size(24.dp), tint = BtColors.CardInk)
                    Text(rs(t), style = BtType.bodySmall, color = BtColors.CardInk, maxLines = 2, onTextLayout = fits("text/perm_use_$i"))
                }
            }
        }
    }
}

/** Shown on the plates when the window was closed by the user (design M8: the window can always be called back). */
@Composable
internal fun OpenPanelKey(onClick: () -> Unit) = Key(rs(R.string.open_panel), "open_panel", icon = R.drawable.ic_center_focus_strong, onClick = onClick)
