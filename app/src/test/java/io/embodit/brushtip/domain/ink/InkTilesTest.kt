package io.embodit.brushtip.domain.ink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Display tiles (design `brushModel.render`): dirty tiles only, gutters equal to the neighbour's edge, the seal. */
class InkTilesTest {
    private val dt = 1f / 120f

    private fun InkCanvas.clean() {
        val buf = IntArray(tileStride * tileStride)
        dirtyTiles().forEach { copyTile(it, buf) }
    }

    private fun InkCanvas.dot(x: Float, z: Float, p: Float = 0.3f, stroke: Int = 0) {
        deposit(InkSample(x, z, p, 0f, 0f, dt, stroke))
        deposit(InkSample(x, z, p, 0f, 20f, dt, stroke))
    }

    @Test
    fun aNewCanvasIsAllDirtyAndCopyingCleansATile() {
        val c = InkCanvas()
        assertEquals(960, c.sizePx)
        assertEquals(240, c.tilePx)
        assertEquals(242, c.tileStride)
        assertArrayEquals(IntArray(16) { it }, c.dirtyTiles())
        c.copyTile(5, IntArray(c.tileStride * c.tileStride))
        assertFalse(c.isDirty(5))
        assertEquals(15, c.dirtyTiles().size)
        c.markAllDirty()
        assertEquals(16, c.dirtyTiles().size)
    }

    @Test
    fun onlyTheTilesTheInkLandedOnAreDirty() {
        val c = InkCanvas()
        c.clean()
        // tile edge = 60 mm; (−90, −90) mm is the middle of tile 0, (30, 90) the middle of row 3, column 2
        c.dot(-90f, -90f)
        assertArrayEquals(intArrayOf(0), c.dirtyTiles())
        c.clean()
        c.dot(30f, 90f)
        assertArrayEquals(intArrayOf(3 * 4 + 2), c.dirtyTiles())
        c.clean()
        // a bar along z = −30 mm from x −100 to 100 crosses all four columns of row 1
        var x = -100f
        while (x <= 100f) {
            c.deposit(InkSample(x, -30f, 0.2f, 110f, 0f, dt, 1))
            x += 0.9f
        }
        c.deposit(InkSample(100f, -30f, 0.2f, 110f, 20f, dt, 1))
        assertArrayEquals(intArrayOf(4, 5, 6, 7), c.dirtyTiles())
        c.clean()
        // ink on the seam between two tiles dirties both (each shows the other's edge in its gutter)
        c.dot(0f, 30f, p = 0.05f)
        assertArrayEquals(intArrayOf(2 * 4 + 1, 2 * 4 + 2), c.dirtyTiles())
        c.clean()
        // air frames with nothing drying touch nothing
        repeat(600) { c.deposit(InkSample(0f, 0f, 0f, 100f, 25f, dt, -1)) }
        assertEquals(0, c.dirtyTiles().size)
    }

    @Test
    fun theGutterIsTheNeighboursEdge() {
        val c = InkCanvas()
        // ink across every seam: a thick diagonal and a cross through the centre
        var t = -110f
        while (t <= 110f) {
            c.deposit(InkSample(t, t * 0.9f, 0.7f, 110f, 0f, dt, 0))
            t += 0.9f
        }
        c.deposit(InkSample(0f, 0f, 0f, 0f, 20f, dt, 0))
        t = -110f
        while (t <= 110f) {
            c.deposit(InkSample(t, -t, 0.4f, 110f, 0f, dt, 1))
            t += 0.9f
        }
        c.settle()
        val s = c.tileStride
        val p = c.tilePx
        val tiles = Array(16) { c.copyTile(it, IntArray(s * s)) }
        val whole = c.snapshotArgb()
        for (i in 0 until 16) {
            val row = i / 4
            val col = i % 4
            val tile = tiles[i]
            // the inside of the tile is the sheet
            for (y in 0 until p) for (x in 0 until p step 7) {
                assertEquals(whole[(row * p + y) * c.sizePx + col * p + x], tile[(y + 1) * s + x + 1])
            }
            for (k in 1..p) {
                // right gutter = the first column of the tile to the right (or the own edge at the paper border)
                val right = if (col < 3) tiles[i + 1][k * s + 1] else tile[k * s + p]
                assertEquals("tile $i right gutter row $k", right, tile[k * s + p + 1])
                val left = if (col > 0) tiles[i - 1][k * s + p] else tile[k * s + 1]
                assertEquals("tile $i left gutter row $k", left, tile[k * s])
                val below = if (row < 3) tiles[i + 4][1 * s + k] else tile[p * s + k]
                assertEquals("tile $i bottom gutter col $k", below, tile[(p + 1) * s + k])
                val above = if (row > 0) tiles[i - 4][p * s + k] else tile[1 * s + k]
                assertEquals("tile $i top gutter col $k", above, tile[k])
            }
        }
        // corners come from the diagonal neighbour
        assertEquals(tiles[10][1 * s + 1], tiles[5][(p + 1) * s + p + 1])
        assertEquals(tiles[5][p * s + p], tiles[10][0])
    }

    @Test
    fun aSolidBlackSheetHasNoLightPixelInAnyTile() {
        // design q1-1: the full-black test canvas must not show a light line at a tile edge
        val c = InkCanvas(showGrid = false)
        var z = -115f
        var k = 0
        while (z <= 115f) {
            var x = -115f
            while (x <= 115f) {
                c.refill()
                c.deposit(InkSample(x, z, 1f, 100f, 0f, dt, k))
                x += 2f
            }
            c.deposit(InkSample(0f, 0f, 0f, 0f, 20f, dt, k))
            k++
            z += 8f
        }
        val s = c.tileStride
        val buf = IntArray(s * s)
        // inside the inked area (5 mm margin + stamp radius away from the border tiles' outer edges)
        for (i in listOf(5, 6, 9, 10)) {
            c.copyTile(i, buf)
            for (v in buf) assertTrue("tile $i has a light pixel", (v and 0xFF) < 0x30)
        }
    }

    @Test
    fun theSealPrintsRedInsideItsSquareOnly() {
        val c = InkCanvas(showGrid = false)
        c.clean()
        val before = c.snapshotArgb()
        // a fat plus sign as the "glyph", in a 200 mm cell
        val plus = listOf(
            floatArrayOf(-80f, -15f, 80f, -15f, 80f, 15f, -80f, 15f),
            floatArrayOf(-15f, -80f, 15f, -80f, 15f, 80f, -15f, 80f),
        )
        assertTrue(c.stampSeal(plus, 78f, 86f, sizeMm = 36f, progress = 1f))
        val after = c.snapshotArgb()
        val n = c.sizePx
        val x0 = ((78f - 18f + 120f) * 4).toInt()
        val y0 = ((86f - 18f + 120f) * 4).toInt()
        var red = 0
        for (y in 0 until n) for (x in 0 until n) {
            val a = after[y * n + x]
            if (a == before[y * n + x]) continue
            assertTrue("changed pixel ($x, $y) outside the seal", x in x0 until x0 + 144 && y in y0 until y0 + 144)
            val r = (a shr 16) and 0xFF
            val g = (a shr 8) and 0xFF
            val b = a and 0xFF
            assertTrue("pixel ($x, $y) is not red: ${Integer.toHexString(a)}", r > 150 && r > g + 80 && r > b + 80)
            red++
        }
        assertEquals(red, c.sealPixelCount())
        assertTrue("red $red", red > 144 * 144 * 0.5f && red < 144 * 144 * 0.9f)
        // white-on-red: the glyph is left as paper, the ground beside it is red
        val cx = x0 + 72
        val cy = y0 + 72
        assertEquals(before[cy * n + cx], after[cy * n + cx])
        assertTrue(after[(cy + 40) * n + cx + 40] != before[(cy + 40) * n + cx + 40])
        // only the tiles at the seal are dirty: z 188..224 mm → row 3; x 180..216 mm → column 3, and column 2 because
        // the seal starts on the seam at 180 mm, which column 2 shows in its gutter
        assertArrayEquals(intArrayOf(14, 15), c.dirtyTiles())
        assertEquals(0, c.inkPixelCount())
    }

    @Test
    fun theSealComesUpWithThePressAndThereIsOnlyOne() {
        val c = InkCanvas()
        val bar = listOf(floatArrayOf(-60f, -20f, 60f, -20f, 60f, 20f, -60f, 20f))
        assertFalse(c.stampSeal(bar, 78f, 86f, progress = 0f))
        assertEquals(0, c.sealPixelCount())
        var last = 0
        for (k in 1..10) {
            assertTrue(c.stampSeal(bar, 78f, 86f, progress = k / 10f))
            val now = c.sealPixelCount()
            assertTrue("progress $k: $now after $last", now > last)
            last = now
        }
        val full = c.snapshotArgb()
        // pressing again at full does not add a second layer
        c.stampSeal(bar, 78f, 86f, progress = 1f)
        assertTrue(full.contentEquals(c.snapshotArgb()))
        // a mirrored outline gives the mirrored print
        val l = listOf(floatArrayOf(-70f, -70f, -30f, -70f, -30f, 40f, 70f, 40f, 70f, 70f, -70f, 70f))
        val mirrored = l.map { q -> FloatArray(q.size) { i -> if (i % 2 == 0) -q[i] else q[i] } }
        val a = InkCanvas().also { it.stampSeal(l, 0f, 0f) }.snapshotArgb()
        val b = InkCanvas().also { it.stampSeal(mirrored, 0f, 0f) }.snapshotArgb()
        assertFalse(a.contentEquals(b))
        c.clear()
        assertEquals(0, c.sealPixelCount())
        c.stampSeal(bar, 0f, 0f)
        c.clearSeal()
        assertEquals(0, c.sealPixelCount())
    }

    @Test
    fun theSnapshotCarriesTheGridOnlyWhenAsked() {
        val c = InkCanvas()
        val n = c.sizePx
        val with = c.snapshotArgb()
        val without = c.snapshotArgb(withGrid = false)
        // the cell frame runs at 20 mm from the paper edge: (20 mm, 120 mm) is on its left side
        val i = (n / 2 + 37) * n + 20 * 4
        val g = with[i]
        assertTrue(Integer.toHexString(g), ((g shr 16) and 0xFF) > ((g shr 8) and 0xFF) + 40)
        val p = without[i]
        assertTrue(Integer.toHexString(p), ((p shr 16) and 0xFF) - ((p shr 8) and 0xFF) < 20)
        assertEquals(-0x1000000, with[0] and -0x1000000)
        c.clean()
        c.showGrid = false
        assertEquals(16, c.dirtyTiles().size)
        assertTrue(without.contentEquals(c.snapshotArgb()))
    }

    @Test
    fun aTileCopiedWhileTheWriterRunsNeverHoldsHalfAStamp() {
        // every stamp is a full-pressure disc inside tile 5: while the writer runs, each copy of the tile must hold whole discs only
        val c = InkCanvas(showGrid = false)
        val stop = AtomicBoolean(false)
        val centres = listOf(-45f to -45f, -15f to -45f, -45f to -15f, -15f to -15f)
        val writer = thread {
            var k = 0
            while (!stop.get()) {
                c.clear()
                for ((x, z) in centres) {
                    c.deposit(InkSample(x, z, 1f, 0f, 0f, dt, k++))
                    c.deposit(InkSample(x, z, 1f, 0f, 20f, dt, k))
                }
            }
        }
        val s = c.tileStride
        val buf = IntArray(s * s)
        var torn = 0
        var seen = 0
        val end = System.nanoTime() + 400_000_000L
        while (System.nanoTime() < end) {
            c.copyTile(5, buf)
            for ((x, z) in centres) {
                // tile 5 spans −60..0 mm: the disc centre and a point 8 mm above it (radius 9 mm) are inked together
                val px = ((x + 60f) * 4).toInt() + 1
                val py = ((z + 60f) * 4).toInt() + 1
                val centre = (buf[py * s + px] and 0xFF) < 0x40
                val rim = (buf[(py - 32) * s + px] and 0xFF) < 0x40
                if (centre) seen++
                if (centre != rim) torn++
            }
        }
        stop.set(true)
        writer.join()
        assertEquals(0, torn)
        assertTrue(seen > 0)
    }
}
