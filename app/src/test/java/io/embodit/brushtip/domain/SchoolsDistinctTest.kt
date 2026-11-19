package io.embodit.brushtip.domain

import kotlin.math.atan2
import org.junit.Assert.assertTrue
import org.junit.Test

/** q3-4 (profile B30): every school has its own structure and stroke shapes; any two differ in a measurable feature. */
class SchoolsDistinctTest {
    private fun box(ch: String, sc: School): DoubleArray {
        val pts = TestGlyphs.styled(Item.char(ch), sc).strokes.flatMap { it.polys.flatten() }
        return doubleArrayOf(pts.minOf { it.x }, pts.maxOf { it.x }, pts.minOf { it.y }, pts.maxOf { it.y })
    }

    private fun aspect(ch: String, sc: School): Double = box(ch, sc).let { (it[1] - it[0]) / (it[3] - it[2]) }

    /** Rise of the horizontal of 十 in degrees. */
    private fun rise(sc: School): Double {
        val m = TestGlyphs.styled(Item.char("十"), sc).strokes[0].median
        return Math.toDegrees(atan2(m.last().y - m.first().y, m.last().x - m.first().x))
    }

    private fun weight(ch: String, sc: School): Double = TestGlyphs.paths(Item.char(ch), sc).flatMap { it.w.toList() }.average()

    @Test
    fun shapeOfTheWholeCharacter() {
        for (ch in listOf("永", "十", "大")) {
            val a = School.ALL.associate { it.id to aspect(ch, it) }
            assertTrue("$ch: Ou is the tallest and narrowest $a", School.ALL.filter { it != School.OU }.all { a.getValue("ou") < a.getValue(it.id) - 0.06 })
            assertTrue("$ch: Zhao is the flattest $a", School.ALL.filter { it != School.ZHAO }.all { a.getValue("zhao") > a.getValue(it.id) + 0.06 })
        }
    }

    @Test
    fun horizontalsRiseDifferently() {
        val r = School.ALL.associate { it.id to rise(it) }
        assertTrue("Yan is the flattest, Ou the steepest: $r", r.getValue("yan") + 2 < r.getValue("liu") && r.getValue("liu") + 1 < r.getValue("ou"))
        assertTrue("Zhao rises too: $r", r.getValue("zhao") > r.getValue("yan") + 2)
    }

    @Test
    fun weightAndContrast() {
        val w = School.ALL.associate { it.id to weight("永", it) }
        assertTrue("Yan heaviest, Ou lightest: $w", w.getValue("yan") > w.getValue("liu") * 1.12 && w.getValue("liu") > w.getValue("ou") * 1.15 && w.getValue("zhao") > w.getValue("ou") * 1.08)
        // thick-thin contrast (vertical / horizontal): Yan and Liu strong, Zhao even
        fun contrast(sc: School) = sc.wV / sc.wH
        assertTrue(contrast(School.YAN) > 2.0 && contrast(School.LIU) > 1.9 && contrast(School.ZHAO) < 1.3 && contrast(School.OU) < 1.5)
    }

    @Test
    fun everyPairDiffersInAtLeastTwoFeatures() {
        fun features(sc: School) = doubleArrayOf(aspect("永", sc) / 0.06, rise(sc) / 2.0, weight("永", sc) / (0.12 * weight("永", School.OU)), sc.cap.ordinal.toDouble())
        for (a in School.ALL) for (b in School.ALL) if (a.id < b.id) {
            val fa = features(a)
            val fb = features(b)
            val n = fa.indices.count { kotlin.math.abs(fa[it] - fb[it]) >= 1.0 }
            assertTrue("${a.id} vs ${b.id}: $n features apart", n >= 2)
        }
    }
}
