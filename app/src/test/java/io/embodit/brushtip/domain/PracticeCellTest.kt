package io.embodit.brushtip.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** QA #2 q2-3: after a new sheet the practice cell restarts at 1 and the reading "N / M" never has N > M. */
class PracticeCellTest {
    private val pose = PaperPose(Vec3(0f, 0.75f, -0.45f), 0f)
    private val virtualDesk = PaperFrame(pose, 280f, 280f, virtual = true)
    private val a4 = PaperFrame(pose, 210f, 297f)

    private fun cells(f: PaperFrame, cellMm: Float = 80f) = CellGrid.layout(f.widthMm, f.heightMm, cellMm, Hand.RIGHT).practice.size

    /** Mirrors BtController.written(): the pointer moves on until the last cell, then the sheet is full. */
    private fun write(index: Int, cells: Int): Pair<Int, Boolean> {
        val cur = PracticeCell.fit(index, cells)
        val next = cur + 1
        val full = next >= cells
        return (if (full) cur else next) to full
    }

    @Test
    fun virtualDeskToA4StartsAtCellOneAndTheFirstCharacterDoesNotFillTheSheet() {
        val deskCells = cells(virtualDesk)
        assertEquals("28 x 28 virtual paper: 3 x 3 minus the demo cell", 8, deskCells)
        var idx = 0
        repeat(6) { idx = write(idx, deskCells).first }
        assertEquals("six characters written: cell 7", 6, idx)

        val a4Cells = cells(a4)
        assertEquals(5, a4Cells)
        idx = PracticeCell.afterAlign(idx, a4Cells, previous = virtualDesk, next = a4, realign = false)
        assertEquals(0, idx)
        assertEquals(1 to 5, PracticeCell.reading(idx, a4Cells))
        val (after, full) = write(idx, a4Cells)
        assertEquals(1, after)
        assertTrue("one character on a fresh A4 is not a full sheet", !full)
    }

    @Test
    fun realigningTheSameSheetKeepsThePlace() {
        val n = cells(a4)
        assertEquals(3, PracticeCell.afterAlign(3, n, previous = a4, next = a4.copy(pose = PaperPose(Vec3(0.01f, 0.75f, -0.45f), 0.02f)), realign = true))
    }

    @Test
    fun aDifferentSizeOrTheVirtualPaperIsANewSheet() {
        val x34 = PaperFrame(pose, 340f, 340f)
        assertEquals(0, PracticeCell.afterAlign(3, cells(x34), previous = a4, next = x34, realign = true))
        assertEquals(0, PracticeCell.afterAlign(3, cells(a4), previous = virtualDesk, next = a4, realign = true))
        assertEquals(0, PracticeCell.afterAlign(3, cells(a4), previous = null, next = a4, realign = false))
    }

    @Test
    fun readingNeverExceedsTheCellCountForAnyPointerOrCellSize() {
        for (cellMm in listOf(50f, 60f, 80f, 100f, 120f)) for (f in listOf(virtualDesk, a4, PaperFrame(pose, 340f, 340f))) {
            val n = cells(f, cellMm)
            for (i in -1..20) {
                val (shown, of) = PracticeCell.reading(i, n)
                assertTrue("$i on $n cells -> $shown / $of", shown in 1..of)
            }
        }
    }
}
