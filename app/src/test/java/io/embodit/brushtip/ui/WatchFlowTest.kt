package io.embodit.brushtip.ui

import io.embodit.brushtip.domain.Item
import io.embodit.brushtip.domain.Mode
import io.embodit.brushtip.domain.PerfSeg
import io.embodit.brushtip.domain.PerformerPlayer
import io.embodit.brushtip.domain.WatchCmd
import io.embodit.brushtip.domain.WatchFlow
import io.embodit.brushtip.domain.WatchProgress
import io.embodit.brushtip.domain.WatchState
import io.embodit.brushtip.domain.WatchView
import io.embodit.brushtip.platform.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The parts of the mode switch that are plain state (no Android): which mode, which tab, what a key expects. */
class WatchFlowTest {
    @Test
    fun watchIsTheDefaultModeAndThePrefDecides() {
        assertEquals(Mode.WATCH, BtUiState().mode)
        assertEquals(Mode.WRITE, BtUiState(prefs = Prefs(mode = "WRITE")).mode)
        assertEquals(Mode.WATCH, BtUiState(prefs = Prefs(mode = "nonsense")).mode)
    }

    @Test
    fun thePracticeTabIsLitOnWatchAndTheWorksPageIsADrillDown() {
        assertEquals(Tab.PRACTICE, BtUiState(screen = Screen.WATCH).tab)
        assertEquals(Tab.PRACTICE, BtUiState(screen = Screen.PRACTICE).tab)
        assertNull(BtUiState(screen = Screen.WORKS).tab)
        assertTrue(BtUiState(screen = Screen.WATCH).watching)
        assertTrue(BtUiState(screen = Screen.WORKS).watching)
        assertFalse(BtUiState(screen = Screen.PRACTICE).watching)
        assertEquals(Screen.WATCH, Screen.byId("S21"))
        assertEquals(Screen.WORKS, Screen.byId("s22"))
    }

    @Test
    fun theStateLineCarriesTheWatchReadOuts() {
        val line = BtUiState(screen = Screen.WATCH, item = Item.char("永")).line()
        assertTrue(line, line.contains("screen=S21") && line.contains("mode=WATCH") && line.contains("view=desk"))
        assertFalse(BtUiState(screen = Screen.PRACTICE).line().contains("view="))
    }

    @Test
    fun speedAndViewCycle() {
        assertEquals(0.5f, WatchFlow.cycleSpeed(1f), 0f)
        assertEquals(0.25f, WatchFlow.cycleSpeed(0.5f), 0f)
        assertEquals(1f, WatchFlow.cycleSpeed(0.25f), 0f)
        assertEquals(0.25f, WatchFlow.snapSpeed(0.3f), 0f)
        assertEquals(1f, WatchFlow.snapSpeed(7f), 0f)
        assertEquals(listOf(WatchView.TOP, WatchView.SIDE, WatchView.CLOSE, WatchView.DESK), WatchView.values().map { it.next() })
        assertEquals(WatchView.SIDE, WatchView.byId("side"))
        assertNull(WatchView.byId("orbit"))
    }

    @Test
    fun keysSetWhatTheyExpectAndTheSceneCorrectsIt() {
        val w = WatchState()
        assertFalse(WatchFlow.expect(w, WatchCmd.Pause).playing)
        assertFalse(WatchFlow.expect(w, WatchCmd.Toggle).playing)
        assertTrue(WatchFlow.expect(w.copy(playing = false), WatchCmd.Toggle).playing)
        assertFalse(WatchFlow.expect(w, WatchCmd.Seek(1, 0.5f)).playing)
        // after the seal the middle key is [重播]: a new sheet
        val done = w.copy(done = true, playing = false)
        val again = WatchFlow.expect(done, WatchCmd.Replay)
        assertTrue(again.playing && !again.done && again.replayTick == done.replayTick + 1)
        assertSame(done, WatchFlow.expect(done, WatchCmd.Next))
        assertFalse(WatchFlow.expect(done, WatchCmd.Prev).done)
        // the scene's report: the same object when nothing changed (no recomposition), a new one otherwise
        val p = WatchProgress(true, PerformerPlayer.Phase.WRITING, 2, 5, PerfSeg.XING, false, false)
        val a = WatchFlow.report(w, p)
        assertEquals(2, a.stroke)
        assertEquals(PerfSeg.XING, a.seg)
        assertSame(a, WatchFlow.report(a, p))
    }

    @Test
    fun aFreshSheetKeepsTheSwitches() {
        val w = WatchState(playing = false, speed = 0.25f, view = WatchView.SIDE, curves = false, numbers = true, stroke = 3, strokes = 5, done = true, stepDone = true)
        val f = WatchFlow.fresh(w)
        assertEquals(0.25f, f.speed, 0f)
        assertEquals(WatchView.SIDE, f.view)
        assertFalse(f.curves)
        assertTrue(f.numbers)
        assertTrue(f.playing)
        assertFalse(f.done || f.stepDone)
        assertEquals(0, f.strokes)
    }
}
