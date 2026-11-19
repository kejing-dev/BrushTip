package io.embodit.brushtip.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** q3-1 (D58): the permission page moves on by itself within 3 s of the grant, without ON_RESUME. */
class PermPollTest {
    /** Simulates the poll loop: the grant arrives at [grantAtMs]; returns when the page moved on (ms), or -1. */
    private fun run(grantAtMs: Long, leavePageAtMs: Long = Long.MAX_VALUE, untilMs: Long = 60_000): Long {
        var t = 0L
        while (PermPoll.keepLooking(t < leavePageAtMs) && t < untilMs) {
            t += PermPoll.INTERVAL_MS
            if (PermPoll.advance(t < leavePageAtMs, t >= grantAtMs)) return t
        }
        return -1
    }

    @Test
    fun movesOnWithinThreeSecondsOfTheGrant() {
        for (grant in longArrayOf(0, 1, 999, 1000, 1001, 12_345, 40_000)) {
            val moved = run(grant)
            assertTrue("grant at $grant ms: moved at $moved", moved >= grant && moved - grant <= 3000)
            assertTrue(moved - grant <= PermPoll.worstCaseMs())
        }
    }

    @Test
    fun staysWhileNotGrantedAndStopsOffThePage() {
        assertEquals(-1, run(grantAtMs = Long.MAX_VALUE, untilMs = 40_000))
        assertEquals(-1, run(grantAtMs = 5000, leavePageAtMs = 3000))
        assertFalse(PermPoll.advance(onPermissionPage = false, granted = true))
        assertFalse(PermPoll.keepLooking(false))
    }
}
