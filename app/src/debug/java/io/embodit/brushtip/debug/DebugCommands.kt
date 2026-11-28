package io.embodit.brushtip.debug

import android.content.Context
import android.os.Handler
import android.os.Looper
import io.embodit.brushtip.domain.Compass
import io.embodit.brushtip.domain.Hand
import io.embodit.brushtip.domain.Item
import io.embodit.brushtip.domain.Lessons
import io.embodit.brushtip.domain.Mm
import io.embodit.brushtip.domain.Mode
import io.embodit.brushtip.domain.WatchCmd
import io.embodit.brushtip.domain.WatchView
import io.embodit.brushtip.domain.P2
import io.embodit.brushtip.domain.PaperFit
import io.embodit.brushtip.domain.PlaneSurface
import io.embodit.brushtip.domain.SheetPreset
import io.embodit.brushtip.domain.Speed
import io.embodit.brushtip.domain.Vec3
import io.embodit.brushtip.platform.Advance
import io.embodit.brushtip.platform.BtLog
import io.embodit.brushtip.platform.Lang
import io.embodit.brushtip.platform.Volume
import io.embodit.brushtip.ui.BtController
import io.embodit.brushtip.ui.Confirm
import io.embodit.brushtip.ui.Ev
import io.embodit.brushtip.ui.Screen
import io.embodit.brushtip.ui.Tab
import io.embodit.brushtip.ui.components.TextFit
import io.embodit.brushtip.ui.debug.Probe
import io.embodit.brushtip.ui.scene.BtScene
import io.embodit.brushtip.ui.window.WindowCtl
import java.util.Locale

/**
 * Debug builds only (design `stateModel.qaDebugCommands`). Every command goes through the same events as the window and
 * plate keys ([BtController.onEvent]) or feeds the same inputs as the hardware (a synthetic desk plane, the drop / corner
 * taps along a ray, the thumbstick): no command writes app state behind the state machine's back
 * (factory rule 2026-10-29). Usage and the screenshot list: AGENTS.md.
 *
 *   adb shell "am broadcast -a io.embodit.brushtip.DEBUG -p io.embodit.brushtip --es cmd 'item 永 2'"
 */
object DebugCommands {
    private val main = Handler(Looper.getMainLooper())

    private fun ev(e: Ev): String {
        BtController.onEvent(e)
        return BtController.state.value.line()
    }

    private fun scene(): BtScene? = Probe.host?.scene()

    private fun on(arg: String) = arg != "off" && arg != "0" && arg != "false"

    private fun later(ms: Long, f: () -> Unit) = main.postDelayed({ runCatching(f).onFailure { BtLog.w("CMD later failed: $it") } }, ms)

    fun run(context: Context, cmd: String, s: String?, a: String?) {
        val arg = (s ?: a ?: "").trim()
        val parts = arg.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val st = BtController.state.value
        val out: String = when (cmd) {
            "goto", "state" -> goto(arg)
            "tab" -> ev(Ev.GoTab(Tab.values().firstOrNull { it.id == arg } ?: Tab.PRACTICE))
            "desk" -> desk(parts.getOrNull(0)?.toFloatOrNull())
            "nodesk" -> ev(Ev.UseVirtual)
            "look" -> ev(Ev.TryVirtual)
            "havereal" -> ev(Ev.HaveRealPaper)
            "start" -> ev(Ev.Start)
            "drop" -> drop()
            "preset" -> ev(Ev.Preset(when (arg) { "28" -> SheetPreset.XUAN28; "34" -> SheetPreset.XUAN34; "custom" -> SheetPreset.CUSTOM; else -> SheetPreset.A4 }))
            "corner" -> corner(parts)
            "corners" -> corners()
            "stick" -> {
                scene()?.controllers?.debugStick(parts.getOrNull(0)?.toFloatOrNull() ?: 0f, (parts.getOrNull(1)?.toFloatOrNull() ?: 1000f).toLong())
                "stick ${parts.getOrNull(0)}"
            }
            "lift" -> ev(Ev.Lift(arg.toFloatOrNull() ?: 1f))
            "confirm", "aligned" -> ev(Ev.AlignDone)
            "redo" -> ev(Ev.AlignRedo)
            "cancel" -> ev(Ev.AlignCancel)
            "realign" -> ev(Ev.Realign)
            "set" -> ev(Ev.PickSet(arg.toIntOrNull() ?: 0))
            "schools" -> ev(Ev.OpenSchools)
            "school" -> ev(Ev.PickSchool(arg))
            "item" -> item(parts)
            "play" -> if (!st.playing) ev(Ev.PlayPause) else st.line()
            "pause" -> if (st.playing) ev(Ev.PlayPause) else st.line()
            "next" -> ev(Ev.Next)
            "prev" -> ev(Ev.Prev)
            "stroke" -> ev(Ev.GoStroke((arg.toIntOrNull() ?: 1) - 1))
            "replay" -> ev(Ev.Replay)
            "more" -> ev(Ev.More(on(arg)))
            "speed" -> ev(Ev.SetSpeed(when (arg) { "0", "slow" -> Speed.SLOW; "2", "fast" -> Speed.FAST; else -> Speed.NORMAL }))
            "outline" -> ev(Ev.SetOutline(if (arg.isEmpty()) !st.prefs.traceOutline else on(arg)))
            "autoplay" -> ev(Ev.SetAutoPlay(if (arg.isEmpty()) !st.prefs.autoPlay else on(arg)))
            "compare" -> ev(Ev.SetCompare(if (arg.isEmpty()) !st.compare else on(arg)))
            "done", "written" -> ev(Ev.Written)
            "again" -> ev(Ev.Again)
            "nextitem" -> ev(Ev.NextItem)
            "paperback" -> ev(Ev.PaperBack)
            "anychar" -> {
                ev(Ev.AnyCharOpen)
                ev(Ev.AnyText(arg))
                ev(Ev.AnySubmit)
            }
            "today" -> ev(Ev.Today)
            "import" -> {
                BtController.debugSet { it.copy(import = it.import.copy(sample = true, uri = null)) }
                ev(Ev.ImportOpen)
            }
            "importuse" -> ev(Ev.ImportUse)
            "scale" -> ev(Ev.ImportScale(arg.toIntOrNull() ?: 10))
            "grid" -> ev(Ev.ImportGrid(on(arg)))
            "tracking" -> {
                scene()?.debugLost = arg == "lost" || arg == "off"
                "tracking lost=${scene()?.debugLost}"
            }
            "recall" -> ev(Ev.Recall)
            "freeze" -> {
                scene()?.frozen = if (arg.isEmpty()) !(scene()?.frozen ?: false) else on(arg)
                "frozen=${scene()?.frozen}"
            }
            "lang" -> ev(Ev.SetLang(when (arg) { "zh" -> Lang.ZH; "en" -> Lang.EN; else -> Lang.SYSTEM }))
            "hand" -> ev(Ev.SetHand(if (arg == "left") Hand.LEFT else Hand.RIGHT))
            "cell" -> ev(Ev.CellSize((arg.toFloatOrNull() ?: st.prefs.cellMm) - st.prefs.cellMm))
            "opacity" -> ev(Ev.SetOpacity(arg.toIntOrNull() ?: 65))
            "advance" -> ev(Ev.SetAdvance(if (arg == "dwell") Advance.DWELL else Advance.PINCH))
            "mute" -> ev(Ev.SetMuted(on(arg)))
            "volume" -> ev(Ev.SetVolume(when (arg) { "mute" -> null; "mid" -> Volume.MID; "high" -> Volume.HIGH; else -> Volume.LOW }))
            "sub" -> ev(Ev.SettingsSub(arg.firstOrNull()?.takeIf { it in "abcdhls" }))
            "perm" -> {
                io.embodit.brushtip.platform.SpatialDataPermission.debugOverride = when (arg) { "deny" -> false; "grant" -> true; else -> null }
                "perm override=${io.embodit.brushtip.platform.SpatialDataPermission.debugOverride}"
            }
            "back" -> { BtController.onBack("debug"); BtController.state.value.line() }
            "exit" -> ev(Ev.ExitAsk)
            "clear" -> ev(Ev.ClearAsk)
            "yes" -> ev(Ev.ConfirmYes)
            "no" -> ev(Ev.ConfirmCancel)
            "deskheight" -> ev(Ev.DeskHeight(arg.toIntOrNull() ?: 1))
            "deskturn" -> ev(Ev.DeskTurn(arg.toFloatOrNull() ?: 5f))
            "desktome" -> ev(Ev.DeskToMe)
            "continue" -> ev(Ev.DeskContinue)
            "still" -> ev(Ev.PaperStill)
            // the panel key (v0.2.1): the same call as the key on the desk
            "panel" -> {
                WindowCtl.toggle("debug")
                "panel window=${WindowCtl.panelState}"
            }
            "trigger" -> scene()?.debugTrigger() ?: "no scene"
            "probe" -> Probe.controlsOf(arg.ifEmpty { "window" }).entries.joinToString(" ") { (k, b) -> String.format(Locale.US, "%s@%.0f,%.0f(%.0fx%.0f)", k, b.cx, b.cy, b.w, b.h) } + " size=${Probe.sizeOf(arg.ifEmpty { "window" })}"
            "fit" -> {
                if (arg == "reset") TextFit.reset()
                TextFit.summary()
            }
            "blank" -> blank()
            // ---- Watch mode (v0.2): every command is the event of a key
            "watch" -> watch(parts)
            "write" -> st.item?.let { ev(Ev.OpenIn(it, Mode.WRITE)) } ?: "no item"
            "wplay" -> ev(Ev.Watch(WatchCmd.Play))
            "wpause" -> ev(Ev.Watch(WatchCmd.Pause))
            "wreplay" -> ev(Ev.Watch(WatchCmd.Replay))
            "wnext" -> ev(Ev.Watch(WatchCmd.Next))
            "wprev" -> ev(Ev.Watch(WatchCmd.Prev))
            "wspeed" -> ev(Ev.WatchSpeed(arg.toFloatOrNull()))
            "wseek" -> ev(Ev.Watch(WatchCmd.Seek((parts.getOrNull(0)?.toIntOrNull() ?: 1) - 1, parts.getOrNull(1)?.toFloatOrNull() ?: 0f)))
            "wscrub" -> ev(Ev.Watch(WatchCmd.Scrub((parts.getOrNull(0)?.toIntOrNull() ?: 1) - 1, parts.getOrNull(1)?.toFloatOrNull() ?: 0.5f)))
            "wseal" -> ev(Ev.Watch(WatchCmd.Seal(arg.toFloatOrNull() ?: 1f)))
            "wview" -> ev(Ev.WatchSetView(WatchView.byId(arg)))
            "curves" -> ev(Ev.WatchCurves(if (arg.isEmpty()) !st.watch.curves else on(arg)))
            "numbers" -> ev(Ev.WatchNumbers(if (arg.isEmpty()) !st.watch.numbers else on(arg)))
            "works" -> ev(Ev.WorksOpen)
            "seal" -> {
                ev(Ev.SealText(arg))
                ev(Ev.SealApply)
            }
            "worksback" -> ev(Ev.WorksBack)
            "work" -> when (parts.getOrNull(0)) {
                "next" -> ev(Ev.WorkStep(1))
                "prev" -> ev(Ev.WorkStep(-1))
                "export" -> ev(Ev.WorkExport)
                "delete" -> ev(Ev.WorkDelete)
                else -> "usage: work next|prev|export|delete"
            }
            "dump" -> dump()
            else -> "unknown command $cmd"
        }
        BtLog.i("CMD $cmd -> $out")
    }

    /** A TABLE plane under the paper position (0.45 m ahead, 0.42 m below the eyes by default; design `virtualRoom.qa`). */
    private fun desk(below: Float?): String {
        val h = scene()?.headPose() ?: return "no head"
        val yaw = Compass.yawOf(Vec3(h.forward.x, 0f, h.forward.z))
        val dir = Compass.dirOfYaw(yaw)
        val c = Vec3(h.position.x + dir.x * 0.5f, h.position.y - (below ?: 0.42f), h.position.z + dir.z * 0.5f)
        val r = dir.cross(Vec3.UP).normalized()
        val hw = 0.6f
        val hd = 0.4f
        val v = listOf(c - r * hw - dir * hd, c + r * hw - dir * hd, c + r * hw + dir * hd, c - r * hw + dir * hd)
        BtController.planes.debugAdd(PlaneSurface("debug-desk-${System.currentTimeMillis()}", "TABLE", v))
        BtController.onPlanes()
        return "desk at ${BtLog.pos(c)} -> ${BtController.state.value.screen.id}"
    }

    /** The drop tap at the desk point 0.45 m ahead (as a pinch there would deliver). */
    private fun drop(): String {
        val h = scene()?.headPose() ?: return "no head"
        val desk = BtController.planes.all.firstOrNull { it.isHorizontal && it.semantic == "TABLE" } ?: return "no desk (use: desk)"
        val yaw = Compass.yawOf(Vec3(h.forward.x, 0f, h.forward.z))
        val dir = Compass.dirOfYaw(yaw)
        val p = Vec3(h.position.x + dir.x * 0.45f, desk.centroid.y, h.position.z + dir.z * 0.45f)
        BtController.onDrop(p, h.position)
        return "drop at ${BtLog.pos(p)} -> ${BtController.state.value.screen.id}"
    }

    /** `corner i dx dy`: corner i (1..4) moved by (dx, dy) paper mm, as a drag would (design S04 `debug drag`). */
    private fun corner(p: List<String>): String {
        val st = BtController.state.value
        val a = st.align ?: return "not aligning"
        val d = a.draft ?: return "no frame dropped"
        val i = ((p.getOrNull(0)?.toIntOrNull() ?: 1) - 1).coerceIn(0, 3)
        val dx = p.getOrNull(1)?.toFloatOrNull() ?: 0f
        val dy = p.getOrNull(2)?.toFloatOrNull() ?: 0f
        val pose = PaperFit.fitRigid(d, a.preset.w, a.preset.h)
        val cur = pose.toPaper(d.points[i])
        BtController.onCorner(i, P2.of(pose.toWorld(Mm(cur.x + dx, cur.y + dy))))
        return "corner ${i + 1} by ($dx, $dy) mm -> moved=${BtController.state.value.align?.draft?.moved}"
    }

    /** All four corners placed where they are (each touched once). */
    private fun corners(): String {
        val d = BtController.state.value.align?.draft ?: return "no frame dropped"
        for (i in 0 until 4) BtController.onCorner(i, d.points[i])
        return "corners placed"
    }

    /** `watch [字] [yan|liu|ou|zhao]`: the item in Watch mode (S21), as [看示范] does; the school through the picker's event. */
    private fun watch(p: List<String>): String {
        val st = BtController.state.value
        val id = p.getOrNull(0)
        val item = if (id == null) st.item ?: Item.char("永") else Item.parse(id) ?: id.toIntOrNull()?.let { Lessons.BASICS.items.getOrNull(it) } ?: Item.char(id)
        p.getOrNull(1)?.let { BtController.onEvent(Ev.PickSchool(it)) }
        return ev(Ev.OpenIn(item, Mode.WATCH))
    }

    private fun item(p: List<String>): String {
        val id = p.getOrNull(0) ?: return "usage: item <char | basics index | id> [stroke]"
        val item = Item.parse(id) ?: id.toIntOrNull()?.let { Lessons.BASICS.items.getOrNull(it) } ?: Item.char(id)
        // write along, whatever mode was used last (the same event as [跟着写])
        BtController.onEvent(Ev.OpenIn(item, Mode.WRITE))
        p.getOrNull(1)?.toIntOrNull()?.let { BtController.onEvent(Ev.GoStroke(it - 1)) }
        return BtController.state.value.line()
    }

    /** `goto <S07 | S07b | S07c | S09m | S10b | S13a..d | S14b | name>`. */
    private fun goto(raw: String): String {
        val id = raw.trim()
        when (id.uppercase(Locale.US)) {
            "S07B" -> {
                BtController.debugGoto(Screen.COPYBOOK)
                return ev(Ev.PickSet(io.embodit.brushtip.domain.Lessons.SETS.size))
            }
            "S07C" -> {
                BtController.debugGoto(Screen.COPYBOOK)
                return ev(Ev.OpenSchools)
            }
            "S09M" -> {
                if (BtController.state.value.item == null) BtController.onEvent(Ev.OpenIn(Item.char("永"), Mode.WRITE))
                BtController.debugGoto(Screen.PRACTICE)
                return ev(Ev.More(true))
            }
            "S10B" -> {
                if (BtController.state.value.item == null) BtController.onEvent(Ev.OpenIn(Item.char("永"), Mode.WRITE))
                BtController.debugSet { s -> s.copy(progress = s.progress.copy(practiceCell = (s.grid?.practice?.size ?: 1) - 1)) }
                return ev(Ev.Written)
            }
            "S13A" -> return ev(Ev.SettingsSub('a'))
            "S13B" -> return ev(Ev.SettingsSub('b'))
            "S13C" -> return ev(Ev.SettingsSub('c'))
            "S13D" -> return ev(Ev.SettingsSub('d'))
            "S21" -> return ev(Ev.OpenIn(BtController.state.value.item ?: Item.char("永"), Mode.WATCH))
            "S22" -> {
                if (BtController.state.value.screen != Screen.WATCH) BtController.onEvent(Ev.OpenIn(BtController.state.value.item ?: Item.char("永"), Mode.WATCH))
                return ev(Ev.WorksOpen)
            }
            "S14" -> return ev(Ev.ClearAsk)
            "S14B" -> return ev(Ev.ExitAsk)
        }
        val screen = Screen.byId(id) ?: return "unknown state $id"
        if (screen == Screen.PRACTICE && BtController.state.value.item == null) return ev(Ev.OpenIn(Item.char("永"), Mode.WRITE))
        if (screen == Screen.CONFIRM) BtController.debugSet { it.copy(confirm = it.confirm ?: Confirm.CLEAR) }
        BtController.debugGoto(screen)
        return BtController.state.value.line()
    }

    /**
     * `blank`: the QA whitespace measure of the current window page (profile D44 / design M1): (top of the first control +
     * window bottom - bottom of the last control) / window height, and the largest empty band between controls. Every
     * control registers its bounds through `probe`; the page frame itself ("page") is left out.
     */
    private fun blank(): String {
        val size = Probe.sizeOf("window") ?: return "no window"
        val h = size.second.toFloat()
        val spans = Probe.controlsOf("window").filterKeys { it != "page" }.values.map { (it.cy - it.h / 2) to (it.cy + it.h / 2) }.filter { it.second > 0 && it.first < h }.sortedBy { it.first }
        if (spans.isEmpty()) return "no controls"
        val top = spans.first().first.coerceAtLeast(0f)
        var reach = spans.first().second
        var band = 0f
        for ((a, b) in spans.drop(1)) {
            if (a > reach) band = maxOf(band, a - reach)
            reach = maxOf(reach, b)
        }
        val bottom = reach.coerceAtMost(h)
        val st = BtController.state.value
        val line = String.format(Locale.US, "BLANK %s%s lang=%s outer=%.1f%% band=%.1f%% top=%.0f bottom=%.0f h=%.0f", st.screen.id, (st.settingsSub?.toString() ?: (if (st.more) "m" else if (st.schoolPicker) "c" else if (st.paperFull) "b" else "")) + (if (st.screen == Screen.PRACTICE) "(" + st.item?.id?.replace(" ", "") + ")" else if (st.screen == Screen.COPYBOOK) "(set" + st.setIndex + ")" else if (st.screen == Screen.ANY_CHAR) "(recent" + st.progress.recent.size + ")" else ""), st.prefs.lang, (top + h - bottom) / h * 100, band / h * 100, top, bottom, h)
        BtLog.i(line)
        return line
    }

    private fun dump(): String {
        val lines = ArrayList<String>()
        lines += "DUMP state ${BtController.state.value.line()}"
        lines += "DUMP window=${WindowCtl.panelState} open=${WindowCtl.open}"
        scene()?.dumpLines()?.let { lines += it }
        lines.forEach { BtLog.i(it) }
        return "${lines.size} lines"
    }
}
