package io.embodit.brushtip.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Design `brushKinematics.classify`: every one of the 33 lesson items (8 strokes + 25 characters in the six sets of design `content.sets`; its "38" count is a slip) labelled by hand to the segment (standard stroke
 * order), and the classifier + corrections must match 100 % in all four schools. The table is also printed to
 * tools/strokes-review.md for QA.
 */
class StrokeKindsTest {
    private val expected: Map<String, String> = mapOf(
        "s:0:一:0" to "H", "s:1:十:1" to "V", "s:2:人:0" to "P", "s:3:人:1" to "N", "s:4:主:0" to "D", "s:5:地:2" to "T", "s:6:小:0" to "VK", "s:7:口:1" to "HV",
        "c:一" to "H", "c:二" to "H,H", "c:三" to "H,H,H", "c:十" to "H,V", "c:工" to "H,V,H",
        "c:人" to "P,N", "c:大" to "H,P,N", "c:天" to "H,H,P,N", "c:口" to "V,HV,H", "c:中" to "V,HV,H,V",
        "c:山" to "V,VH,V", "c:水" to "VK,HP,P,N", "c:日" to "V,HV,H,H", "c:月" to "P,HVK,H,H", "c:木" to "H,V,P,D",
        "c:永" to "D,HVK,HP,P,N", "c:小" to "VK,D,D", "c:心" to "D,NK,D,D", "c:火" to "D,P,P,D", "c:文" to "D,H,P,N",
        "c:春" to "H,H,H,P,N,V,HV,H,H", "c:安" to "D,D,HK,PD,P,H", "c:和" to "P,H,V,P,D,V,HV,H", "c:乐" to "P,VH,VK,D,D",
        "c:福" to "D,HP,V,D,H,V,HV,H,V,HV,H,V,H",
    )

    @Test
    fun allLessonItemsLabelled() {
        assertEquals(33, Lessons.ALL.size)
        assertEquals(Lessons.ALL.map { it.id }.toSet(), expected.keys)
    }

    @Test
    fun classifierMatchesTheHandLabelsInEverySchool() {
        val wrong = ArrayList<String>()
        for (sc in School.ALL) for (item in Lessons.ALL) {
            val got = SchoolShapes.kindStrings(TestGlyphs.styled(item, sc)).joinToString(",")
            if (got != expected[item.id]) wrong += "${sc.id} ${item.id}: got $got want ${expected[item.id]}"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test
    fun strokeCountsMatchTheData() {
        for (item in Lessons.ALL) {
            val n = TestGlyphs.styled(item, School.YAN).strokes.size
            assertEquals(item.id, expected.getValue(item.id).split(",").size, n)
        }
        // design `content.countCheck`: 福 has 13 strokes
        assertEquals(13, TestGlyphs.lib["福"]!!.strokeCount)
    }

    @Test
    fun strokeNamesAreTheCompoundNames() {
        val yong = TestGlyphs.styled(Item.char("永"), School.YAN)
        assertEquals("横折钩", StrokeWords.name(yong.strokes[1].kinds, true))
        assertEquals("横撇", StrokeWords.name(yong.strokes[2].kinds, true))
        assertEquals("horizontal · turn · hook", StrokeWords.name(yong.strokes[1].kinds, false))
        assertEquals("horizontal (横 héng)", StrokeWords.nameWithPinyin(listOf(SegKind.H), false))
    }
}
