package io.embodit.brushtip.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.3: every lesson item is a stele's own character, in every school, with the rubbing's proportions. */
class RubbingsTest {
    private val rub = TestGlyphs.rubbings

    @Test
    fun allFiveStelesAreBundled() {
        assertEquals(Rubbings.ALL_STELES.toSet() - "sanmen", rub.steles.map { it.stele }.toSet())
    }

    @Test
    fun everyLessonItemIsARubbingInEverySchool() {
        for (set in Lessons.SETS) for (item in set.items) {
            val schools = set.school?.let { listOf(School.byId(it)) } ?: School.ALL
            for (sc in schools) {
                val r = Lessons.rubbingFor(item, rub, sc)
                assertNotNull("${set.id} ${item.id} ${sc.id}: no rubbing", r)
                set.school?.let { assertEquals("${item.ch} must come from its own stele", set.id, r!!.stele) }
                val g = TestGlyphs.lib[item.ch]!!
                if (!item.isStroke) assertEquals("${item.ch} ${sc.id}: stroke count", g.strokeCount, r!!.strokes.size)
                assertTrue("${item.id} ${sc.id}: no ink", r!!.strokes.sumOf { it.polys.size } > 0)
            }
        }
    }

    @Test
    fun theOutlineIsTheRubbingsInkWithItsOwnProportions() {
        // 一 is flat (胆巴碑 十 is wide too: 200 x 116 px on the scroll) on every stele: one scale per stele, never stretched to a square
        for (sc in School.ALL) {
            fun aspect(ch: String): Double {
                val pts = Lessons.rubbingFor(Item.char(ch), rub, sc)!!.strokes.flatMap { it.polys.flatten() }
                return (pts.maxOf { it.x } - pts.minOf { it.x }) / (pts.maxOf { it.y } - pts.minOf { it.y })
            }
            assertTrue("${sc.id} 一 ${aspect("一")}", aspect("一") > 3.0)
            assertTrue("${sc.id} 十 ${aspect("十")}", aspect("十") in 0.6..2.0)
        }
    }

    @Test
    fun shownGlyphsStyleAndBuildPaths() {
        for (item in Lessons.ALL) for (sc in School.ALL) {
            if (Lessons.rubbingFor(item, rub, sc) == null) continue
            val g = TestGlyphs.shown(item, sc)
            for (st in g.strokes) {
                val p = StrokePath.build(st, 0.72 * 80 / 1024.0)
                assertTrue("${item.id} ${sc.id}: path", p.len > 0.5)
            }
        }
    }
}
