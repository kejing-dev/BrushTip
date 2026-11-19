package io.embodit.brushtip.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The performer fed by the app's own outline generator ([SchoolShapes.style]) instead of the sample's SVG outlines. */
class PerformerAppGlyphsTest {
    private fun timeline(ch: String, school: School): Timeline {
        val g = TestGlyphs.styled(Item.char(ch), school)
        return Performer.build(Performer.fromStyled(g, Performer.specsFor(ch, g)), ch, school.id)
    }

    @Test
    fun timelinesFromTheAppGeneratorAreSane() {
        for (school in School.ALL) for (ch in listOf("一", "永", "山", "水", "心", "人", "口", "春", "福")) {
            val id = "${school.id}:$ch"
            val tl = timeline(ch, school)
            val styled = TestGlyphs.styled(Item.char(ch), school)
            assertEquals(id, styled.strokes.size, tl.strokes.size)
            assertEquals(id, tl.size, tl.t.size)
            assertEquals(id, tl.size * tl.dt, tl.duration, 1e-6)
            assertTrue("$id lasts ${tl.duration} s", tl.duration in 3.0..120.0)
            for (i in 0 until tl.size) {
                for ((name, a) in listOf("t" to tl.t, "x" to tl.x, "z" to tl.z, "h" to tl.h, "p" to tl.p, "lean" to tl.lean, "ang" to tl.ang, "side" to tl.side, "v" to tl.v)) {
                    assertFalse("$id $name[$i]", a[i].isNaN() || a[i].isInfinite())
                }
                // the press after a tuck is the outline's p x 1.1 (performer.js), so the top is 1.1, not 1
                assertTrue("$id p[$i] = ${tl.p[i]}", tl.p[i] in 0f..1.1001f)
                assertTrue("$id h[$i] = ${tl.h[i]}", tl.h[i] >= 0f)
                if (i > 0) assertTrue("$id t[$i]", tl.t[i] > tl.t[i - 1])
            }
            var prevTo = -1
            for (s in tl.strokes) {
                assertTrue("$id #${s.index} order", s.from > prevTo && s.to > s.from)
                prevTo = s.to
                val contact = (s.from..s.to).count { tl.isContact(it) }
                assertTrue("$id #${s.index} has $contact contact frames", contact >= 10)
                assertTrue("$id #${s.index} contact range", s.contactFrom in s.from..s.contactTo && s.contactTo <= s.to)
                assertTrue("$id #${s.index} is ${s.lengthMm} mm", s.lengthMm in 5.0..260.0)
                assertTrue("$id #${s.index} stays near the paper", (s.contactFrom..s.contactTo).all { tl.x[it] in -125f..125f && tl.z[it] in -125f..125f })
                assertEquals("$id #${s.index} runs", (s.from..s.to).toList(), s.segments.flatMap { (it.from..it.to).toList() })
                assertEquals(PerfSeg.AIR, s.segments.first().seg)
                assertEquals(PerfSeg.LIFT, s.segments.last().seg)
            }
            assertEquals(id, PerfSeg.SEAL, tl.segAt(tl.sealFrom))
            assertEquals(id, 360, tl.size - tl.sealFrom)
            assertTrue("$id dips before writing", (0 until tl.strokes[0].from).any { tl.isRefill(it) })
        }
    }

    /** Custom pool / rest positions move the off-paper parts only. */
    @Test
    fun poolAndRestAreParameters() {
        val g = TestGlyphs.styled(Item.char("永"), School.YAN)
        val inputs = Performer.fromStyled(g, Performer.specsFor("永", g))
        val pool = PerfAnchor(180.0, -110.0, 30.0)
        val rest = PerfAnchor(-150.0, -150.0, 40.0)
        val tl = Performer.build(inputs, "永", "yan", pool, rest)
        assertEquals(rest.x.toFloat(), tl.x[0], 0f)
        assertEquals(rest.y.toFloat(), tl.h[0], 0f)
        val refill = (0 until tl.size).first { tl.isRefill(it) }
        assertEquals(pool.x.toFloat(), tl.x[refill], 0f)
        assertEquals(pool.z.toFloat(), tl.z[refill], 0f)
        assertEquals((pool.y - 14).toFloat(), tl.h[refill], 1e-4f)
        assertEquals(rest.x.toFloat(), tl.x[tl.size - 1], 0f)
        assertEquals(rest.z.toFloat(), tl.z[tl.size - 1], 0f)
    }

    /**
     * [Performer.specFor] against the hand-made table of the five sample characters, on the app's own styled glyphs
     * (kinds as corrected by Lessons.OVERRIDES). It must agree everywhere except the documented cases below.
     */
    @Test
    fun specForAgreesWithTheHandTable() {
        // "<school>:<char>#<stroke>" -> why the rule and the table differ.
        val exceptions: Map<String, String> = mapOf(
            // 柳 / 欧 draw a last 竖 as a needle (School.needle), so the rule flicks it out (出锋); the hand table was
            // written for the sample's outlines and keeps 回锋. The table wins for 山 (Performer.specsFor).
            "liu:山#2" to "cang/chu by rule vs table cang/hui",
            "ou:山#2" to "cang/chu by rule vs table cang/hui",
        )
        val diffs = LinkedHashMap<String, String>()
        for (school in School.ALL) for ((ch, rows) in Performer.TABLE) {
            val g = TestGlyphs.styled(Item.char(ch), school)
            assertEquals("${school.id}:$ch strokes", rows.size, g.strokes.size)
            assertEquals(rows, Performer.specsFor(ch, g)) // the table wins for these five
            for ((i, st) in g.strokes.withIndex()) {
                val got = Performer.specFor(st.kinds, st.needle)
                val want = rows[i]
                if (got.start != want.start || got.end != want.end || got.dot != want.dot) {
                    diffs["${school.id}:$ch#$i"] = "${got.start.id}/${got.end.id}${if (got.dot) " dot" else ""} by rule vs table ${want.start.id}/${want.end.id}${if (want.dot) " dot" else ""}"
                }
                // names: the rule gives the same Chinese name as the table except 卧钩 (rule: 捺钩)
                if (want.zh != "卧钩") assertEquals("${school.id}:$ch#$i name", want.zh, got.zh)
            }
        }
        println("specFor vs TABLE differences: " + if (diffs.isEmpty()) "none" else diffs.entries.joinToString("; ") { "${it.key}: ${it.value}" })
        assertEquals(exceptions, diffs)
    }

    @Test
    fun specForRules() {
        fun spec(kinds: String, needle: Boolean = false) = Performer.specFor(kinds.map { SegKind.valueOf(it.toString()) }, needle)
        assertEquals(PerfStart.CANG to PerfEnd.HUI, spec("H").let { it.start to it.end })
        assertEquals(PerfStart.CANG to PerfEnd.HUI, spec("V").let { it.start to it.end })
        assertEquals(PerfStart.CANG to PerfEnd.CHU, spec("V", needle = true).let { it.start to it.end })
        assertEquals(PerfStart.CANG to PerfEnd.HUI, spec("HV", needle = false).let { it.start to it.end })
        assertEquals(PerfStart.LU to PerfEnd.HUI, spec("D").let { it.start to it.end })
        assertTrue(spec("D").dot)
        assertFalse(spec("PD").dot)
        assertEquals(PerfStart.DUN to PerfEnd.HUI, spec("PD").let { it.start to it.end })
        assertEquals(PerfStart.LU to PerfEnd.NA, spec("N").let { it.start to it.end })
        assertEquals(PerfStart.LU to PerfEnd.CHU, spec("NK").let { it.start to it.end })
        assertEquals(PerfStart.DUN to PerfEnd.CHU, spec("P").let { it.start to it.end })
        assertEquals(PerfStart.DUN to PerfEnd.CHU, spec("T").let { it.start to it.end })
        assertEquals(PerfStart.CANG to PerfEnd.CHU, spec("HVK").let { it.start to it.end })
        assertEquals(PerfStart.CANG to PerfEnd.CHU, spec("HP").let { it.start to it.end })
        assertEquals("横折钩", spec("HVK").zh)
        assertEquals("my name", Performer.specFor(listOf(SegKind.H), false, zh = "横", en = "my name").en)
        // the school's entry replaces a 藏锋 start: 欧 cuts in, 赵 touches down
        val g = TestGlyphs.styled(Item.char("一"), School.OU)
        assertEquals(PerfStart.QIE, Performer.build(Performer.fromStyled(g, Performer.specsFor("一", g)), "一", "ou").strokes[0].start)
        assertEquals(PerfStart.LU, Performer.build(Performer.fromStyled(g, Performer.specsFor("一", g)), "一", "zhao").strokes[0].start)
    }

    @Test
    fun segmentNamesAreBilingual() {
        assertEquals(17, PerfSeg.ALL.size)
        assertEquals(PerfSeg.ALL.size, PerfSeg.ALL.map { it.id }.toSet().size)
        assertEquals("藏锋：先往回缩一下", PerfSeg.byId("cang")!!.label(true))
        assertEquals("Stop, then kick up", PerfSeg.GOU.label(false))
        assertEquals(setOf("yan", "liu", "ou", "zhao"), Performer.SCHOOLS.keys)
        assertEquals(School.ALL.map { it.id }.toSet(), Performer.SCHOOLS.keys)
    }
}
