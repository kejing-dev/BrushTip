package io.embodit.brushtip.ui

import io.embodit.brushtip.platform.BackKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** D60: BACK / controller B never exits; a closed window is reopened, sub-pages go one step back. */
class BackRuleTest {
    @Test
    fun closedWindowIsReopenedOnEveryScreen() {
        for (s in Screen.values()) assertEquals(BackRule.Act.REOPEN, BackRule.of(s, false, more = true, schoolPicker = true, settingsSub = 'd'))
    }

    @Test
    fun subPagesGoOneStepBack() {
        assertEquals(BackRule.Act.CLOSE_MORE, BackRule.of(Screen.PRACTICE, true, true, false, null))
        assertEquals(BackRule.Act.CLOSE_SCHOOLS, BackRule.of(Screen.COPYBOOK, true, false, true, null))
        assertEquals(BackRule.Act.SETTINGS_UP, BackRule.of(Screen.SETTINGS, true, false, false, 's'))
        assertEquals(BackRule.Act.CANCEL_CONFIRM, BackRule.of(Screen.CONFIRM, true, false, false, null))
        assertEquals(BackRule.Act.WORKS_BACK, BackRule.of(Screen.WORKS, true, false, false, null))
        assertEquals('d', BackRule.parentOf('s'))
        assertEquals('d', BackRule.parentOf('l'))
        assertEquals('c', BackRule.parentOf('d'))
        assertEquals(null, BackRule.parentOf('a'))
    }

    @Test
    fun mainPagesEatTheKey() {
        for (s in listOf(Screen.WELCOME, Screen.COPYBOOK, Screen.PRACTICE, Screen.WATCH, Screen.DONE, Screen.SETTINGS, Screen.ALIGN, Screen.VIRTUAL_DESK))
            assertEquals(BackRule.Act.NONE, BackRule.of(s, true, false, false, null))
    }

    @Test
    fun backAndBAreRoutedOncePerPress() {
        var fired = 0
        BackKeys.reset()
        BackKeys.handler = { fired++ }
        assertTrue(BackKeys.route(BackKeys.KEYCODE_BUTTON_B, BackKeys.ACTION_DOWN, 100, false, "t"))
        assertTrue(BackKeys.route(BackKeys.KEYCODE_BUTTON_B, BackKeys.ACTION_UP, 100, false, "t"))
        assertTrue(BackKeys.route(BackKeys.KEYCODE_BUTTON_B, BackKeys.ACTION_UP, 100, false, "other layer"))
        assertEquals(1, fired)
        assertTrue(BackKeys.route(BackKeys.KEYCODE_BACK, BackKeys.ACTION_UP, 200, false, "t"))
        assertEquals(2, fired)
        assertFalse(BackKeys.route(29, BackKeys.ACTION_UP, 300, false, "t"))
        BackKeys.handler = {}
    }
}
