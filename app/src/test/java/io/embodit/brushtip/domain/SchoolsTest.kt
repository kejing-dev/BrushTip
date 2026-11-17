package io.embodit.brushtip.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Design `schools` + M9: four schools generated from the same skeleton, with each school's signature traits. */
class SchoolsTest {
    @Test
    fun everyItemStylesInEverySchool() {
        for (sc in School.ALL) for (item in Lessons.ALL) {
            val g = TestGlyphs.styled(item, sc)
            assertTrue("${sc.id} ${item.id}", g.strokes.isNotEmpty())
            g.strokes.forEach { st -> assertTrue("${sc.id} ${item.id} polys", st.polys.isNotEmpty() && st.polys.all { it.size >= 3 }) }
        }
    }

    @Test
    fun liuAndOuEndShiAndZhongWithANeedle() {
        for (sc in listOf(School.LIU, School.OU)) for (ch in listOf("十", "中")) {
            val g = TestGlyphs.styled(Item.char(ch), sc)
            assertTrue("${sc.id} $ch last stroke is a needle", g.strokes.last().needle)
        }
        for (sc in listOf(School.YAN, School.ZHAO)) assertFalse(TestGlyphs.styled(Item.char("十"), sc).strokes.last().needle)
    }

    @Test
    fun yanShiVerticalIsAtLeastOneAndAHalfTimesTheHorizontal() {
        val ps = TestGlyphs.paths(Item.char("十"), School.YAN)
        val heng = ps[0]
        val shu = ps[1]
        val wh = heng.w.copyOfRange(heng.w.size / 3, heng.w.size * 2 / 3).average()
        val wv = shu.w.copyOfRange(shu.w.size / 4, shu.w.size / 2).average()
        assertTrue("yan 十: vertical $wv vs horizontal $wh", wv >= 1.5 * wh)
    }

    @Test
    fun schoolsDifferInWeight() {
        fun meanW(sc: School) = TestGlyphs.paths(Item.char("永"), sc).flatMap { it.w.toList() }.average()
        assertTrue(meanW(School.YAN) > meanW(School.OU))
    }

    @Test
    fun zhaoLiftsOnly14mmBetweenStrokes() {
        assertEquals(14.0, School.ZHAO.k.hoverMm, 1e-9)
        assertEquals(170.0, School.ZHAO.k.airMmS, 1e-9)
        School.ALL.filter { it != School.ZHAO }.forEach { assertEquals(25.0, it.k.hoverMm, 1e-9) }
    }

    @Test
    fun defaultSchoolIsYan() {
        assertEquals("yan", School.byId(null).id)
        assertEquals("yan", School.byId("nonsense").id)
    }
}
