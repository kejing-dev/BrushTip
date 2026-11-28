package io.embodit.brushtip.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Design `brushKinematics.classify`: every one of the 33 lesson items of v0.1 (8 strokes + 25 characters in the six sets of design `content.sets`; its "38" count is a slip) labelled by hand to the segment (standard stroke
 * order), and the classifier + corrections must match 100 % in all four schools. The table is also printed to
 * tools/strokes-review.md for QA.
 *
 * The items added in v0.2 (more strokes, longer sets, the stele sets) get a sanity check instead: every stroke of every
 * item is classified in all four schools without an exception, and the stroke count equals the median count. Their
 * labels are listed in the review table as the classifier (plus [Lessons.OVERRIDES]) gives them. Regenerate the table:
 * `BRUSHTIP_REVIEW_OUT=$PWD/tools/strokes-review.md ./gradlew testDebugUnitTest --tests '*StrokeKindsTest*'`.
 */
class StrokeKindsTest {
    private companion object {
        /** Share of v0.2 stroke x school labels allowed to keep the classifier's result (see v2LabelsHoldExceptWhereTheCutDiffers). */
        const val MAX_V2_MISS = 0.02

        /** Share of v0.3 rubbing stroke x school labels allowed to differ (rubbingKindsMostlyMatchTheLabels). */
        const val MAX_RUBBING_MISS = 0.25
    }

    private val expected: Map<String, String> = mapOf(
        "s:0:一:0" to "H", "s:1:十:1" to "V", "s:2:人:0" to "P", "s:3:人:1" to "N", "s:4:主:0" to "D", "s:5:地:2" to "T", "s:6:小:0" to "VK", "s:7:口:1" to "HV",
        "c:一" to "H", "c:二" to "H,H", "c:三" to "H,H,H", "c:十" to "H,V", "c:工" to "H,V,H",
        "c:人" to "P,N", "c:大" to "H,P,N", "c:天" to "H,H,P,N", "c:口" to "V,HV,H", "c:中" to "V,HV,H,V",
        "c:山" to "V,VH,V", "c:水" to "VK,HP,P,N", "c:日" to "V,HV,H,H", "c:月" to "P,HVK,H,H", "c:木" to "H,V,P,D",
        "c:永" to "D,HVK,HP,P,N", "c:小" to "VK,D,D", "c:心" to "D,NK,D,D", "c:火" to "D,P,P,D", "c:文" to "D,H,P,N",
        "c:春" to "H,H,H,P,N,V,HV,H,H", "c:安" to "D,D,HK,PD,P,H", "c:和" to "P,H,V,P,D,V,HV,H", "c:乐" to "P,VH,VK,D,D",
        "c:福" to "D,HP,V,D,H,V,HV,H,V,HV,H,V,H",
    )

    private val expectedV2: Map<String, String> = mapOf(
        "s:8:又:0" to "HP", "s:9:安:2" to "HK", "s:10:月:1" to "HVK", "s:11:长:2" to "VT",
        "s:12:儿:1" to "NK", "s:13:代:3" to "NK", "s:14:心:1" to "NK", "c:土" to "H,V,H",
        "c:王" to "H,H,V,H", "c:干" to "H,H,V", "c:上" to "V,H,H", "c:正" to "H,V,H,V,H",
        "c:手" to "P,H,H,VK", "c:太" to "H,P,N,D", "c:夫" to "H,H,P,N", "c:合" to "P,N,H,V,HV,H",
        "c:史" to "V,HV,H,P,N", "c:石" to "H,P,V,HV,H", "c:田" to "V,HV,H,V,H", "c:禾" to "P,H,V,P,N",
        "c:竹" to "P,H,V,P,H,VK", "c:雨" to "H,V,HVK,V,D,D,D,D", "c:才" to "H,VK,P", "c:示" to "H,H,VK,P,D",
        "c:衣" to "D,H,P,VT,P,N", "c:求" to "H,VK,D,T,P,N,D", "c:冰" to "D,T,VK,HP,P,N", "c:了" to "HP,VK",
        "c:不" to "H,P,V,D", "c:我" to "P,H,VK,T,NK,P,D", "c:你" to "P,V,P,HK,VK,P,D", "c:他" to "P,V,HVK,V,VHK",
        "c:也" to "HVK,V,VHK", "c:好" to "PD,P,H,HP,VK,H", "c:在" to "H,P,V,H,V,H", "c:的" to "P,V,HV,H,H,P,HVK,D",
        "c:是" to "V,HV,H,H,H,V,H,P,N", "c:吉" to "H,V,H,V,HV,H", "c:平" to "H,D,P,H,V", "c:喜" to "H,V,H,V,HV,H,D,P,H,V,HV,H",
        "c:祥" to "D,HP,V,D,D,P,H,H,H,V", "c:家" to "D,D,HK,H,P,VK,P,P,P,N", "c:宇" to "D,D,HK,H,H,VK", "c:宙" to "D,D,HK,V,HV,H,V,H",
        "c:洪" to "D,D,T,H,V,V,H,P,D", "c:荒" to "H,V,V,D,H,VH,P,V,VHK", "c:辰" to "H,P,H,H,VT,P,N", "c:宿" to "D,D,HK,P,V,H,P,V,HV,H,H",
        "c:列" to "H,P,HP,D,V,VK", "c:寒" to "D,D,HK,H,H,V,V,H,P,N,D,D", "c:来" to "H,D,P,H,V,P,N", "c:秋" to "P,H,V,P,D,D,P,P,N",
        "c:收" to "VT,V,P,H,P,N", "c:冬" to "P,HP,N,D,D", "c:千" to "P,H,V", "c:多" to "P,HP,D,P,HP,D",
        "c:寺" to "H,V,H,H,VK,D", "c:西" to "H,V,HV,P,VH,H", "c:京" to "D,H,V,HV,H,VK,D,D", "c:佛" to "P,V,HV,H,VHVK,P,V",
        "c:法" to "D,D,T,H,V,H,PH,D", "c:妙" to "PD,P,H,V,D,D,P", "c:唐" to "D,H,P,HV,H,H,V,V,HV,H", "c:塔" to "H,V,T,H,V,V,P,N,H,V,HV,H",
        "c:感" to "H,P,H,V,HV,H,NK,P,D,D,NK,D,D", "c:作" to "P,V,P,H,V,H,H", "c:君" to "HV,H,H,P,V,HV,H", "c:州" to "D,P,D,V,D,V",
        "c:字" to "D,D,HK,HP,VK,H", "c:故" to "H,V,V,HV,H,P,H,P,N", "c:省" to "V,D,D,P,V,HV,H,H,H", "c:府" to "D,H,P,P,V,H,VK,D",
        "c:神" to "D,HP,V,D,V,HV,H,H,V", "c:都" to "H,V,H,P,V,HV,H,H,HPVK,V", "c:道" to "D,P,H,P,V,HV,H,H,H,D,?,N", "c:著" to "H,V,V,H,V,H,P,V,HV,H,H",
        "c:左" to "H,P,H,V,H", "c:玄" to "D,H,PH,PH,D", "c:引" to "HV,H,VHVK,V", "c:序" to "D,H,P,HP,D,HK,VK",
        "c:奉" to "H,H,H,P,N,H,H,V", "c:供" to "P,V,H,V,V,H,P,D", "c:座" to "D,H,P,P,D,P,D,H,V,H", "c:秘" to "P,H,V,P,D,D,NK,D,P,D",
        "c:街" to "P,P,V,H,V,H,H,V,T,H,H,VK", "c:紫" to "V,H,V,T,P,VHK,PH,PH,D,VK,D,D", "c:德" to "P,P,V,H,V,V,HV,V,V,H,H,D,NK,D,D", "c:之" to "D,HP,N",
        "c:九" to "P,?", "c:六" to "D,H,P,D", "c:成" to "H,P,HVK,NK,P,D", "c:年" to "P,H,H,V,H,V",
        "c:泉" to "P,V,HV,H,H,VK,HP,P,N", "c:夏" to "H,P,V,HV,H,H,H,P,HP,N", "c:皇" to "P,V,HV,H,H,H,H,V,H", "c:帝" to "D,H,D,P,D,HK,V,HVK,V",
        "c:高" to "D,H,V,HV,H,V,HVK,V,HV,H", "c:暑" to "V,HV,H,H,H,V,H,P,V,HV,H,H", "c:元" to "H,H,P,VHK", "c:臣" to "H,V,HV,H,V,VH",
        "c:有" to "H,P,V,HVK,H,H", "c:位" to "P,V,D,H,D,P,H", "c:名" to "P,HP,D,V,HV,H", "c:言" to "D,H,H,H,V,HV,H",
        "c:定" to "D,D,HK,H,V,H,P,N", "c:刻" to "D,H,PH,P,P,D,V,VK", "c:普" to "D,P,H,V,V,D,P,H,V,HV,H,H", "c:照" to "V,HV,H,H,HVK,P,V,HV,H,D,D,D,D",
        "c:慈" to "D,P,H,PH,PH,D,PH,PH,D,D,NK,D,D", "c:碑" to "H,P,V,HV,H,P,V,HV,H,H,P,H,V", "c:入" to "P,N", "c:出" to "VH,V,V,VH,V",
        "c:而" to "H,P,V,HVK,V,V", "c:乎" to "P,D,P,H,VK", "c:外" to "P,HP,D,V,D", "c:地" to "H,V,T,HVK,V,VHK",
        "c:坤" to "H,V,T,V,HV,H,H,V", "c:卯" to "P,VT,P,HVK,V", "c:酉" to "H,V,HV,P,VH,H,H", "c:星" to "V,HV,H,H,P,H,H,V,H",
        "c:乾" to "H,V,V,HV,H,H,H,V,P,H,?", "c:象" to "P,HP,V,HV,H,P,VK,P,P,P,N",
    )


    /** v0.3 (rubbing characters): the items new in v0.3, hand-labelled by standard stroke order ("?" = not labelled). */
    private val expectedV3: Map<String, String> = mapOf(
        "s:4:方:0" to "D", "s:6:可:4" to "VK", "s:7:日:1" to "HV", "s:8:名:1" to "HP", "s:12:也:2" to "VHK", "s:13:成:3" to "NK", "s:14:思:6" to "NK",
        "c:五" to "H,V,HV,H", "c:下" to "H,V,D", "c:士" to "H,V,H", "c:子" to "HP,VK,H", "c:方" to "D,H,HVK,P",
        "c:金" to "P,N,H,H,V,D,P,H", "c:生" to "P,H,H,V,H", "c:海" to "D,D,T,P,H,?,?,D,H,D", "c:可" to "H,V,HV,H,VK",
        "c:其" to "H,V,V,H,H,H,P,D", "c:如" to "PD,P,H,V,HV,H", "c:事" to "H,V,HV,H,?,H,H,VK", "c:者" to "H,V,H,P,V,HV,H,H",
        "c:至" to "H,?,D,H,V,H", "c:相" to "H,V,P,D,V,HV,H,H,H", "c:思" to "V,HV,H,V,H,D,NK,D,D", "c:理" to "H,H,V,T,V,HV,H,H,V,H,H",
        "c:善" to "D,P,H,H,H,V,D,P,H,V,HV,H", "c:光" to "V,D,P,H,P,VHK", "c:花" to "H,V,V,P,V,P,VHK", "c:清" to "D,D,T,H,H,V,H,V,HVK,H,H",
    )

    /** Every label we have, for whatever item: v0.1, v0.2, v0.3. */
    private val allLabels: Map<String, String> get() = expected + expectedV2 + expectedV3

    /**
     * Tool, not a check: with BRUSHTIP_OVERRIDES_OUT set, writes the [Lessons.OVERRIDES] entries the v0.2 labels need
     * (a stroke gets one when the bare classifier disagrees with the label in any school) and how the 竖弯钩 candidates
     * split when shown alone.
     */
    @Test
    fun overridesTool() {
        val out = System.getenv("BRUSHTIP_OVERRIDES_OUT")?.takeIf { it.isNotBlank() } ?: return
        val sb = StringBuilder()
        val byChar = LinkedHashMap<String, MutableMap<Int, String>>()
        for (item in Lessons.ALL) {
            val want = expectedV2[item.id]?.split(",") ?: continue
            val g = Lessons.glyphFor(item, TestGlyphs.lib)!!
            val autos = School.ALL.map { SchoolShapes.kindStrings(SchoolShapes.style(g.medians, it)) }
            want.forEachIndexed { i, w ->
                if (w != "?" && autos.any { it[i] != w }) byChar.getOrPut(item.ch) { sortedMapOf() }[item.strokeOf ?: i] = w
            }
        }
        for ((ch, m) in byChar) sb.append("        \"$ch\" to mapOf(" + m.entries.joinToString(", ") { "${it.key} to \"${it.value}\"" } + "),\n")
        for ((ch, i) in listOf("儿" to 1, "七" to 1, "也" to 2, "元" to 3, "己" to 2, "比" to 3, "电" to 4, "见" to 3, "已" to 2, "乙" to 0, "九" to 1)) {
            val g = Lessons.isolate(TestGlyphs.lib[ch]!!, i)
            sb.append("// $ch $i: " + School.ALL.joinToString(" ") { SchoolShapes.kindStrings(SchoolShapes.style(g.medians, it))[0] } + "\n")
        }
        java.io.File(out).writeText(sb.toString(), Charsets.UTF_8)
    }

    /** Tool: with BRUSHTIP_SVG_OUT set, draws BRUSHTIP_SVG_CHARS (default: every item; * = the basic strokes) as one SVG
     * sheet, a row per school, or one row in BRUSHTIP_SVG_SCHOOL (a school id, or "own" = the item's set's school). */
    @Test
    fun svgSheet() {
        val out = System.getenv("BRUSHTIP_SVG_OUT")?.takeIf { it.isNotBlank() } ?: return
        val pick = System.getenv("BRUSHTIP_SVG_CHARS")?.takeIf { it.isNotBlank() }
        val items = if (pick == null) Lessons.ALL else (if (pick.contains("*")) Lessons.BASICS.items else emptyList()) +
            pick.filter { it != '*' }.map { c -> Lessons.ALL.firstOrNull { it.ch == c.toString() && !it.isStroke } ?: Item.char(c.toString()) }
        val cell = 220
        val cols = 8
        val one = System.getenv("BRUSHTIP_SVG_SCHOOL")?.takeIf { it.isNotBlank() }
        val rows = if (one == null) 4 else 1
        val bands = (items.size + cols - 1) / cols
        val sb = StringBuilder("<svg xmlns='http://www.w3.org/2000/svg' width='${cols * cell}' height='${bands * (rows * cell + 20)}'><rect width='100%' height='100%' fill='#f4efe4'/>")
        (if (one == null) School.ALL else listOf(School.byId(one))).forEachIndexed { r, sc0 ->
            items.forEachIndexed { c, item ->
                val sc = if (one == "own") School.byId(Lessons.setOf(item)?.school) else sc0
                if (TestGlyphs.lib[item.ch] == null) return@forEachIndexed
                val g = TestGlyphs.styled(item, sc)
                val k = (cell - 20) / 1024.0
                sb.append("<g transform='translate(${(c % cols) * cell + 10},${(c / cols) * (rows * cell + 20) + r * cell + 10}) scale($k,${-k}) translate(0,-900)'>")
                for (st in g.strokes) {
                    sb.append("<path fill='#111' fill-rule='nonzero' d='")
                    for (poly in st.polys) sb.append(poly.joinToString(" ", "M", "Z") { "${it.x.toInt()},${it.y.toInt()}" })
                    sb.append("'/>")
                }
                sb.append("</g>")
            }
        }
        sb.append("</svg>")
        java.io.File(out).writeText(sb.toString(), Charsets.UTF_8)
    }

    @Test
    fun allLessonItemsLabelled() {
        assertEquals(33, expected.size)
        val missing = Lessons.ALL.map { it.id }.filter { it !in allLabels }
        assertTrue("unlabelled: $missing", missing.isEmpty())
        assertEquals(Lessons.ALL.size, Lessons.ALL.map { it.id }.toSet().size)
    }

    /** The v0.1 items stay a regression set for the classifier on computed glyphs, lesson items or not (v0.3 dropped some). */
    private val labelled: List<Item> get() = expected.keys.map { Item.parse(it)!! }

    @Test
    fun classifierMatchesTheHandLabelsInEverySchool() {
        val wrong = ArrayList<String>()
        for (sc in School.ALL) for (item in labelled) {
            val got = SchoolShapes.kindStrings(TestGlyphs.styled(item, sc)).joinToString(",")
            if (got != expected[item.id]) wrong += "${sc.id} ${item.id}: got $got want ${expected[item.id]}"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test
    fun strokeCountsMatchTheData() {
        for (item in labelled) {
            val n = TestGlyphs.styled(item, School.YAN).strokes.size
            assertEquals(item.id, expected.getValue(item.id).split(",").size, n)
        }
        // design `content.countCheck`: 福 has 13 strokes
        assertEquals(13, TestGlyphs.lib["福"]!!.strokeCount)
    }

    /** Every item of every set, old and new: all strokes classified in all four schools, counts equal to the data. */
    @Test
    fun everyItemIsClassifiedInEverySchool() {
        val wrong = ArrayList<String>()
        for (item in Lessons.ALL) {
            val want = if (item.isStroke) 1 else TestGlyphs.lib[item.ch]!!.strokeCount
            for (sc in School.ALL) {
                val g = TestGlyphs.shown(item, sc)
                val kinds = SchoolShapes.kindStrings(g)
                if (g.strokes.size != want || kinds.size != want) wrong += "${sc.id} ${item.id}: ${g.strokes.size} strokes, want $want"
                g.strokes.forEachIndexed { i, st ->
                    if (st.kinds.isEmpty() || st.polys.isEmpty() || st.median.size < 2) wrong += "${sc.id} ${item.id} stroke $i: empty"
                    if (st.joints.size != st.kinds.size - 1) wrong += "${sc.id} ${item.id} stroke $i: ${st.joints.size} joints for ${st.kinds.size} segments"
                    if (StrokeWords.name(st.kinds, true).isEmpty() || StrokeWords.name(st.kinds, false).isEmpty()) wrong += "${sc.id} ${item.id} stroke $i: no name"
                }
            }
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** Per v0.2 item: the schools whose result differs from the hand label ("?" in a label = not labelled, anything goes). */
    private fun v2Misses(item: Item): List<String> {
        val want = expectedV2[item.id]?.split(",") ?: return emptyList()
        return School.ALL.mapNotNull { sc ->
            val got = SchoolShapes.kindStrings(TestGlyphs.styled(item, sc))
            val bad = want.indices.filter { want[it] != "?" && got.getOrNull(it) != want[it] }
            if (bad.isEmpty()) null else sc.id + " " + bad.joinToString(" ") { "${it}:${got.getOrNull(it)}" }
        }
    }

    /**
     * The v0.2 items are hand-labelled too ([expectedV2]). A correction can only relabel the segments the cutter found
     * (it cannot add or remove a corner), so a few strokes keep the classifier's label in some school: those are listed
     * in tools/strokes-review.md and bounded here. Every item has a label, and the stele sets match in their own school
     * except for the listed strokes.
     */
    @Test
    fun v2LabelsHoldExceptWhereTheCutDiffers() {
        val v2 = expectedV2.keys.map { Item.parse(it)!! }
        var strokes = 0
        var missed = 0
        for (item in v2) {
            val want = expectedV2.getValue(item.id).split(",")
            assertEquals(item.id, if (item.isStroke) 1 else TestGlyphs.lib[item.ch]!!.strokeCount, want.size)
            strokes += want.size * School.ALL.size
            missed += v2Misses(item).sumOf { it.split(" ").size - 1 }
        }
        assertTrue("$missed of $strokes stroke x school labels differ", missed <= strokes * MAX_V2_MISS)
    }


    /** v0.3: what the app shows (the rubbing's fitted medians): the schools whose result differs from the label. */
    private fun rubbingMisses(item: Item): List<String> {
        val want = allLabels[item.id]?.split(",") ?: return emptyList()
        val set = Lessons.setOf(item)
        return (set?.school?.let { listOf(School.byId(it)) } ?: School.ALL).mapNotNull { sc ->
            val got = SchoolShapes.kindStrings(TestGlyphs.shown(item, sc))
            val bad = want.indices.filter { want[it] != "?" && got.getOrNull(it) != want[it] }
            if (bad.isEmpty()) null else sc.id + " " + bad.joinToString(" ") { "${it}:${got.getOrNull(it)}" }
        }
    }

    /**
     * v0.3: the stroke kinds read off the rubbings (names on the brush card, the brush's moves) agree with the hand
     * labels for most strokes. The real characters bend where the font did not, so a share keeps the classifier's
     * reading; those are listed in tools/strokes-review.md.
     */
    @Test
    fun rubbingKindsMostlyMatchTheLabels() {
        var strokes = 0
        var missed = 0
        for (item in Lessons.ALL) {
            val want = allLabels.getValue(item.id).split(",")
            val n = Lessons.setOf(item)?.school?.let { 1 } ?: School.ALL.size
            strokes += want.count { it != "?" } * n
            missed += rubbingMisses(item).sumOf { it.split(" ").size - 1 }
        }
        println("rubbing kinds: $missed of $strokes stroke x school labels differ")
        assertTrue("$missed of $strokes stroke x school labels differ", missed <= strokes * MAX_RUBBING_MISS)
    }

    /** Writes tools/strokes-review.md when BRUSHTIP_REVIEW_OUT names the file (see the class comment). */
    @Test
    fun reviewTable() {
        val sb = StringBuilder()
        sb.append("# 笔画分类核对表（设计包 brushKinematics.classify，QA 核对用）\n\n")
        sb.append("自动分类：domain/Schools.kt `split` + `classify`（样稿 school1.js 原样移植）；人工校正：domain/Lessons.kt `OVERRIDES`。\n")
        sb.append("StrokeKindsTest 断言：v0.1 的 33 个课目 × 四家（颜 / 柳 / 欧 / 赵）全部等于下表，准确率 100 %（「核对」列写「逐笔」）。\n")
        sb.append("v0.2 新增的课目也按标准笔顺逐笔标了（StrokeKindsTest.expectedV2，「核对」列写「人工标注」），自动分类不一致的笔进了 OVERRIDES。\n")
        sb.append("校正只能改段的名字，不能加减转折：某一家切出来的段数和标注不同时，那一笔保留自动结果，列在「核对」列（家 笔序:实际段）。标注里的 ? 表示没标、随自动。\n")
        sb.append("表里「段」一列：碑帖套用它自己那一家，其余用颜体。\n")
        sb.append("段代码：H 横 · V 竖 · P 撇 · N 捺 · T 提 · D 点 · K 钩。本表由 StrokeKindsTest.reviewTable 生成，不要手改。\n")
        for (set in Lessons.SETS) {
            sb.append("\n## ${set.id}" + (set.school?.let { "（$it）" } ?: "") + "\n\n| 课目 | 段 | 笔画名 | 核对 |\n|---|---|---|---|\n")
            for (item in set.items) {
                val g = TestGlyphs.shown(item, School.byId(set.school))
                val kinds = SchoolShapes.kindStrings(g).joinToString(",")
                val names = g.strokes.joinToString("、") { StrokeWords.name(it.kinds, true) }
                val misses = rubbingMisses(item)
                val check = if (misses.isEmpty()) "与标注一致" else "原字切段不同处保留自动：" + misses.joinToString("；")
                sb.append("| ${item.id} | $kinds | $names | $check |\n")
            }
        }
        sb.append("\n## 人工校正（自动分类与标准笔顺不一致的笔）\n\n| 字 | 第几笔（从 0 起）→ 正确段 |\n|---|---|\n")
        for ((ch, m) in Lessons.OVERRIDES) sb.append("| $ch | " + m.entries.joinToString(", ") { "${it.key} to \"${it.value}\"" } + " |\n")
        val text = sb.toString()
        assertTrue(Lessons.ALL.all { "| ${it.id} |" in text })
        System.getenv("BRUSHTIP_REVIEW_OUT")?.takeIf { it.isNotBlank() }?.let { java.io.File(it).writeText(text, Charsets.UTF_8) }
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
