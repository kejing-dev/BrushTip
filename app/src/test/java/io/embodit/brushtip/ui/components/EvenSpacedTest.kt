package io.embodit.brushtip.ui.components

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QA #1 (8 short pages over the 25 % blank rule): a page's content shares the leftover height evenly above, between and
 * below its items, so no single band grows past 20 % of the window and the margin above the first item stays small.
 */
class EvenSpacedTest {
    private val density = Density(1f)

    private fun arrange(total: Int, vararg sizes: Int): IntArray {
        val out = IntArray(sizes.size)
        with(EvenSpaced) { density.arrange(total, sizes, out) }
        return out
    }

    @Test
    fun shortContentSharesTheSpaceEvenly() {
        // the confirm page before round 2: question 28 + sub 22 in a 372 dp content area
        val pos = arrange(372, 28, 22)
        val lead = pos[0]
        val between = pos[1] - (pos[0] + 28)
        val tail = 372 - (pos[1] + 22)
        assertEquals(lead, between)
        assertTrue(kotlin.math.abs(tail - lead) <= 2)
    }

    @Test
    fun windowBlankAndBandStayInsideTheLimitsForTheRound2Pages() {
        // window 480 dp, 16 dp padding, 64 dp key row + 12 dp: content area 372; contents >= 200 dp tall (round 2 pages)
        for (items in listOf(intArrayOf(64, 28, 22, 112), intArrayOf(56, 22, 152), intArrayOf(72, 72, 60, 22), intArrayOf(28, 22, 150))) {
            val pos = arrange(372, *items)
            val lead = pos[0]
            val bands = items.indices.drop(1).map { pos[it] - (pos[it - 1] + items[it - 1]) } + (372 - (pos.last() + items.last()))
            val outer = (16 + lead + 16) / 480f
            assertTrue("outer ${outer * 100} %", outer <= 0.25f)
            assertTrue("band ${bands.maxOrNull()!! / 480f * 100} %", bands.maxOrNull()!! / 480f <= 0.20f)
        }
    }

    @Test
    fun fullContentIsAPlainStackWithTheMinimumGap() {
        val pos = arrange(300, 100, 100, 70)
        assertEquals(16, pos[1] - 100 - pos[0])
        assertEquals(16, pos[2] - 100 - pos[1])
    }
}
