package io.embodit.brushtip.domain.ink

import io.embodit.brushtip.domain.Item
import io.embodit.brushtip.domain.School
import io.embodit.brushtip.domain.TestGlyphs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** The user's name seal (v0.3.1). */
class SealNameTest {
    private fun glyph(ch: String): List<FloatArray> = TestGlyphs.styled(Item.char(ch), School.YAN).strokes.flatMap { s ->
        s.polys.filter { it.size > 2 }.map { poly -> FloatArray(poly.size * 2) { i -> if (i % 2 == 0) poly[i / 2].x.toFloat() else (900 - poly[i / 2].y).toFloat() } }
    }

    private fun face(name: String) = SealName.face(SealName.chars(name).map { glyph(it) })

    @Test
    fun theNameIsCutToFourCharactersWithoutBlanks() {
        assertEquals("王小明", SealName.clean(" 王 小明\n"))
        assertEquals("欧阳修之", SealName.clean("欧阳修之印"))
        assertEquals("", SealName.clean("   "))
        // a character outside the basic plane counts as one
        assertEquals(listOf("𠮷", "田"), SealName.chars(SealName.clean("𠮷田")))
    }

    @Test
    fun aNameSealReadsInColumnsFromTheRight() {
        assertEquals(1, SealName.cells(1).size)
        val two = SealName.cells(2)
        assertTrue(two[0].b <= two[1].t && two[0].l == 0f && two[0].r == 1f)
        val three = SealName.cells(3)
        assertTrue("the first character fills the right column", three[0].l == 0.5f && three[0].t == 0f && three[0].b == 1f)
        assertTrue(three[1].r <= 0.5f && three[2].r <= 0.5f && three[1].b <= three[2].t)
        val four = SealName.cells(4)
        assertTrue(four[0].l == 0.5f && four[1].l == 0.5f && four[0].b <= four[1].t)
        assertTrue(four[2].r == 0.5f && four[3].r == 0.5f && four[2].b <= four[3].t)
        val row = SealName.cells(3, row = true)
        assertTrue(row[0].r <= row[1].l + 1e-6f && row[1].r <= row[2].l + 1e-6f && row.all { it.t == 0f && it.b == 1f })
        assertTrue(SealName.isRow(listOf("T", "o", "m")))
        assertFalse(SealName.isRow(listOf("王", "明")))
    }

    @Test
    fun everyCharacterStaysInItsCell() {
        for (name in listOf("永", "王明", "王小明", "欧阳修之", "一")) {
            val chars = SealName.chars(name)
            val cells = SealName.cells(chars.size)
            chars.forEachIndexed { k, ch ->
                val one = SealName.face(List(chars.size) { if (it == k) glyph(ch) else emptyList() })
                assertTrue("$name #$k", one.isNotEmpty())
                val c = cells[k]
                val h = SealName.EXTENT / 2
                for (q in one) for (i in q.indices) {
                    val v = q[i]
                    val lo = ((if (i % 2 == 0) c.l else c.t) - 0.5f) * SealName.EXTENT
                    val hi = ((if (i % 2 == 0) c.r else c.b) - 0.5f) * SealName.EXTENT
                    assertTrue("$name #$k $v in $lo..$hi", v >= lo - 1e-3f && v <= hi + 1e-3f && abs(v) <= h)
                }
            }
        }
    }

    @Test
    fun thePrintShowsTheNameInWhiteOnRed() {
        val dir = System.getenv("INK_DUMP")?.let { File(it) }
        for (name in listOf("永", "王明", "王小明", "欧阳修之")) {
            val s = 144
            val art = SealStamp.art(face(name), s, SealName.EXTENT, SealName.FILL)
            val red = art.count { (it and 0xFFFFFF) != InkModel.PAPER_RGB }
            assertTrue("$name red=$red", red > s * s * 0.45 && red < s * s * 0.93)
            // every cell has white cut into it
            for (c in SealName.cells(SealName.chars(name).size)) {
                var white = 0
                var all = 0
                for (y in (c.t * s).toInt() + 14 until (c.b * s).toInt() - 14) for (x in (c.l * s).toInt() + 14 until (c.r * s).toInt() - 14) {
                    all++
                    if ((art[y * s + x] and 0xFFFFFF) == InkModel.PAPER_RGB) white++
                }
                assertTrue("$name cell white=$white of $all", white > all * 0.08)
            }
            if (dir != null) {
                dir.mkdirs()
                File(dir, "seal_$name.ppm").outputStream().use { o ->
                    o.write("P6 $s $s 255\n".toByteArray())
                    o.write(ByteArray(s * s * 3) { i -> (art[i / 3] shr (16 - 8 * (i % 3))).toByte() })
                }
            }
        }
    }

    /** A sheet saved without its seal gets the same print the canvas would have made. */
    @Test
    fun aSavedSheetIsSealedLikeTheCanvas() {
        val f = face("王明")
        val c = InkCanvas(showGrid = false)
        val plain = c.snapshotArgb()
        assertTrue(c.stampSeal(f, 78f, 86f, polyExtentMm = SealName.EXTENT, glyphFill = SealName.FILL))
        assertTrue("the unsealed snapshot leaves the seal out", c.snapshotArgb(withSeal = false).contentEquals(plain))
        val sealed = c.snapshotArgb()
        SealStamp.stamp(plain, c.sizePx, c.paperMm, f, 78f, 86f, polyExtentMm = SealName.EXTENT, glyphFill = SealName.FILL)
        assertTrue(plain.contentEquals(sealed))
    }
}
