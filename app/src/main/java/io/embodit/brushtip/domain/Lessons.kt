package io.embodit.brushtip.domain

import kotlin.math.max
import kotlin.math.min
import org.json.JSONObject

/** Skeleton data of one character: each stroke's median in Make Me a Hanzi coordinates (y up, 1024 per em). */
data class GlyphData(val ch: String, val medians: List<List<Pt>>) {
    val strokeCount: Int
        get() = medians.size
}

/**
 * The bundled skeletons (assets/strokes/glyphs.json, converted from Make Me a Hanzi graphics.txt; see the file's
 * `_conversion` note and assets/licenses/ARPHICPL.TXT). Only the medians are kept: every outline is regenerated per
 * school ([SchoolShapes]).
 */
class GlyphLibrary(private val map: Map<String, GlyphData>) {
    operator fun get(ch: String): GlyphData? = map[ch]

    val size: Int
        get() = map.size

    val chars: Collection<String>
        get() = map.keys

    fun contains(ch: String) = map.containsKey(ch)

    companion object {
        fun parse(json: String): GlyphLibrary {
            val o = JSONObject(json)
            val out = LinkedHashMap<String, GlyphData>()
            val chars = o.getJSONObject("chars")
            for (ch in chars.keys()) {
                val ms = chars.getJSONArray(ch)
                val meds = (0 until ms.length()).map { i ->
                    val m = ms.getJSONArray(i)
                    (0 until m.length()).map { j -> val p = m.getJSONArray(j); Pt(p.getDouble(0), p.getDouble(1)) }
                }
                out[ch] = GlyphData(ch, meds)
            }
            return GlyphLibrary(out)
        }
    }
}

/** A lesson item: a whole character, or one stroke taken out of a character (the 基本笔画 set). */
data class Item(val id: String, val ch: String, val strokeOf: Int? = null) {
    val isStroke: Boolean
        get() = strokeOf != null

    companion object {
        fun char(ch: String) = Item("c:$ch", ch)

        fun stroke(n: Int, ch: String, index: Int) = Item("s:$n:$ch:$index", ch, index)

        fun parse(id: String): Item? {
            val p = id.split(":")
            return when {
                p.size == 2 && p[0] == "c" -> char(p[1])
                p.size == 4 && p[0] == "s" -> stroke(p[1].toIntOrNull() ?: return null, p[2], p[3].toIntOrNull() ?: return null)
                else -> null
            }
        }
    }
}

/**
 * One copybook set. Names, slogans and source lines are string resources `set_<id>`, `set_<id>_slogan` and
 * `set_<id>_source`. [school] ties a classic-stele set to the school whose rules draw it ("yan" / "liu" / "ou" /
 * "zhao", see [School.byId]); null for the general sets, which follow whatever school the learner picked.
 */
data class LessonSet(val id: String, val items: List<Item>, val defaultSpeed: Speed = Speed.NORMAL, val school: String? = null)

object Lessons {
    /**
     * Single strokes taken out of real characters: the eight of v0.1 (横 竖 撇 捺 点 提 竖钩 横折), then the compound
     * ones (横撇 横钩 横折钩 竖提 竖弯钩 斜钩 卧钩). The index is the stroke's place in the source character's order.
     */
    val BASICS = LessonSet(
        "basics",
        listOf(
            Item.stroke(0, "一", 0), Item.stroke(1, "十", 1), Item.stroke(2, "人", 0), Item.stroke(3, "人", 1),
            Item.stroke(4, "方", 0), Item.stroke(5, "地", 2), Item.stroke(6, "可", 4), Item.stroke(7, "日", 1),
            Item.stroke(8, "名", 1), Item.stroke(9, "安", 2), Item.stroke(10, "月", 1),
            Item.stroke(12, "也", 2), Item.stroke(13, "成", 3), Item.stroke(14, "思", 6),
        ),
        Speed.SLOW,
    )

    /** The proper names of the [BASICS] strokes, in the set's order (the segment names would say 捺钩 for 斜钩 and 卧钩). */
    private val BASIC_NAMES: List<Pair<String, String>> = listOf(
        "横" to "horizontal", "竖" to "vertical", "撇" to "sweep left", "捺" to "sweep right",
        "点" to "dot", "提" to "rise", "竖钩" to "vertical hook", "横折" to "horizontal turn",
        "横撇" to "horizontal, sweep left", "横钩" to "horizontal hook", "横折钩" to "horizontal turn hook",
        "竖弯钩" to "vertical bend hook", "斜钩" to "slanted hook", "卧钩" to "lying hook",
    )

    /** "斜钩" / "slanted hook" for an item of [BASICS], null for anything else. */
    fun basicStrokeName(item: Item, zh: Boolean): String? {
        val i = BASICS.items.indexOfFirst { it.id == item.id }
        return BASIC_NAMES.getOrNull(i)?.let { if (zh) it.first else it.second }
    }

    private fun chars(id: String, text: String, school: String? = null) = LessonSet(id, text.map { Item.char(it.toString()) }, school = school)

    /**
     * The general sets, easy to hard (v0.3). Every character is on all four schools' steles (颜勤礼碑 or 多宝塔碑 /
     * 玄秘塔碑 / 九成宫醴泉铭 / 胆巴碑) in its usual form, so whichever school is picked it is that stele's own character
     * (RubbingsTest). A character appears in one set only, so item ids are unique across [ALL].
     */
    val GENERAL: List<LessonSet> = listOf(
        BASICS,
        chars("count", "一三五十上下中王士田"),
        chars("people", "人大天夫太子也不在方"),
        chars("nature", "日月山金出生地海来可"),
        chars("daily", "是我其如事者至相思理"),
        chars("door", "安福家善光有名言成道"),
    )

    /**
     * Classic steles: characters cut from public-domain scans of the stele itself (tools/rubbings/<id>/index.json names
     * the edition and the scan). 三门记 is not here: the only public-domain scan is a Meiji-era Japanese recut.
     */
    val STELES: List<LessonSet> = listOf(
        // 颜真卿《多宝塔碑》 752，明拓本 · 故宫博物院藏
        chars("duobao", "千多寺西佛法妙塔感花", "yan"),
        // 颜真卿《颜勤礼碑》 779，初拓本
        chars("qinli", "作君州字故省府神都著", "yan"),
        // 柳公权《玄秘塔碑》 841，整拓本
        chars("xuanmi", "左玄引序奉供座秘街紫清", "liu"),
        // 欧阳询《九成宫醴泉铭》 632，宋拓本 · 台北故宫博物院藏（高 is carved 髙）
        chars("jiucheng", "之九六年泉夏皇帝高暑", "ou"),
        // 赵孟頫《帝师胆巴碑》 1316，墨迹卷 · 故宫博物院藏
        chars("danba", "元臣位定刻普照慈碑土", "zhao"),
    )

    val SETS: List<LessonSet> = GENERAL + STELES

    /** All built-in items in order: the single strokes of [BASICS], then every set's characters (ids are unique). */
    val ALL: List<Item> = SETS.flatMap { it.items }

    fun byId(id: String): LessonSet? = SETS.firstOrNull { it.id == id }

    fun setOf(item: Item): LessonSet? = SETS.firstOrNull { s -> s.items.any { it.id == item.id } }

    /** The item after [item] in its set, then the next set; null after the last one ("我的" items have none). */
    fun next(item: Item): Item? {
        val i = ALL.indexOfFirst { it.id == item.id }
        return if (i < 0) null else ALL.getOrNull(i + 1)
    }

    /**
     * A single stroke shown on its own (design `content.sets[basics].note`): centred and enlarged so its larger side is
     * 0.8 of the em, at most 3 x; the other strokes of the source character are not shown.
     */
    fun isolate(g: GlyphData, index: Int): GlyphData {
        val m = g.medians.getOrNull(index) ?: return g
        val minX = m.minOf { it.x }
        val maxX = m.maxOf { it.x }
        val minY = m.minOf { it.y }
        val maxY = m.maxOf { it.y }
        val size = max(max(maxX - minX, maxY - minY), 1.0)
        val k = min(3.0, 0.8 * 1024 / size).coerceAtLeast(1.0)
        val cx = (minX + maxX) / 2
        val cy = (minY + maxY) / 2
        return GlyphData(g.ch, listOf(m.map { Pt(512 + (it.x - cx) * k, 388 + (it.y - cy) * k) }))
    }

    /** The stele a lesson set is cut from (its id), or null for the general sets. */
    fun steleOf(item: Item): String? = setOf(item)?.id?.takeIf { it in Rubbings.ALL_STELES }

    /**
     * The rubbing an item shows in [school] (v0.3), or null when no stele of that school has the character (写任意字
     * only; RubbingsTest checks every lesson item). A single stroke ([BASICS]) is cut out of its character's rubbing
     * and centred / enlarged like [isolate], using the ink's own box.
     */
    fun rubbingFor(item: Item, rubbings: Rubbings, school: School): RubbingGlyph? {
        val r = rubbings.find(item.ch, school.id, steleOf(item)) ?: return null
        val i = item.strokeOf ?: return r
        val s = r.strokes.getOrNull(i) ?: return null
        val all = s.polys.flatten().ifEmpty { s.median }
        val minX = all.minOf { it.x }
        val maxX = all.maxOf { it.x }
        val minY = all.minOf { it.y }
        val maxY = all.maxOf { it.y }
        val size = max(max(maxX - minX, maxY - minY), 1.0)
        val k = min(3.0, 0.86 * 1024 / size).coerceAtLeast(1.0)
        val cx = (minX + maxX) / 2
        val cy = (minY + maxY) / 2
        fun t(p: Pt) = Pt(512 + (p.x - cx) * k, 388 + (p.y - cy) * k)
        return RubbingGlyph(r.ch, r.stele, listOf(RubbingStroke(s.polys.map { it.map(::t) }, s.median.map(::t))))
    }

    /** The glyph an item shows. */
    fun glyphFor(item: Item, lib: GlyphLibrary): GlyphData? {
        val g = lib[item.ch] ?: return null
        return item.strokeOf?.let { isolate(g, it) } ?: g
    }

    /**
     * Human corrections of the segment classifier (design `content.source` "人工校正字段", tools/strokes-review.md):
     * char -> stroke index -> kinds, checked stroke by stroke by StrokeKindsTest for the 33 items of v0.1 in all four schools; the items added in
     * v0.2 are listed in tools/strokes-review.md as the classifier labels them.
     */
    val OVERRIDES: Map<String, Map<Int, String>> = mapOf(
        "主" to mapOf(0 to "D"),
        "中" to mapOf(1 to "HV"),
        "木" to mapOf(3 to "D"),
        "小" to mapOf(1 to "D", 2 to "D"),
        "心" to mapOf(0 to "D", 1 to "NK", 3 to "D"),
        "火" to mapOf(3 to "D"),
        "春" to mapOf(4 to "N"),
        "安" to mapOf(1 to "D", 2 to "HK", 3 to "PD"),
        "和" to mapOf(6 to "HV"),
        "乐" to mapOf(3 to "D", 4 to "D"),
        "福" to mapOf(5 to "V", 6 to "HV"),
        // v0.2: the strokes where the bare classifier and the hand labels (StrokeKindsTest.expectedV2) disagree in some school
        "儿" to mapOf(1 to "NK"),
        "代" to mapOf(3 to "NK"),
        "土" to mapOf(1 to "V"),
        "上" to mapOf(0 to "V", 1 to "H"),
        "合" to mapOf(4 to "HV"),
        "史" to mapOf(1 to "HV", 4 to "N"),
        "石" to mapOf(3 to "HV"),
        "禾" to mapOf(0 to "P"),
        "雨" to mapOf(6 to "D"),
        "示" to mapOf(3 to "P", 4 to "D"),
        "衣" to mapOf(4 to "P"),
        "了" to mapOf(0 to "HP"),
        "不" to mapOf(3 to "D"),
        "我" to mapOf(3 to "T", 4 to "NK"),
        "你" to mapOf(3 to "HK", 5 to "P", 6 to "D"),
        "他" to mapOf(2 to "HVK", 4 to "VHK"),
        "也" to mapOf(0 to "HVK", 2 to "VHK"),
        "好" to mapOf(0 to "PD"),
        "的" to mapOf(4 to "H"),
        "是" to mapOf(3 to "H", 8 to "N"),
        "吉" to mapOf(4 to "HV"),
        "平" to mapOf(2 to "P"),
        "喜" to mapOf(3 to "V", 4 to "HV", 7 to "P", 10 to "HV"),
        "祥" to mapOf(5 to "P"),
        "家" to mapOf(1 to "D", 8 to "P"),
        "宇" to mapOf(1 to "D"),
        "宙" to mapOf(1 to "D"),
        "洪" to mapOf(8 to "D"),
        "荒" to mapOf(2 to "V", 8 to "VHK"),
        "辰" to mapOf(5 to "P"),
        "宿" to mapOf(1 to "D", 6 to "P", 8 to "HV"),
        "寒" to mapOf(1 to "D", 9 to "N", 11 to "D"),
        "来" to mapOf(2 to "P"),
        "秋" to mapOf(6 to "P"),
        "收" to mapOf(0 to "VT", 2 to "P", 3 to "H"),
        "冬" to mapOf(2 to "N", 3 to "D", 4 to "D"),
        "西" to mapOf(2 to "HV", 3 to "P"),
        "京" to mapOf(3 to "HV", 6 to "D", 7 to "D"),
        "佛" to mapOf(2 to "HV", 3 to "H", 4 to "VHVK", 5 to "P"),
        "法" to mapOf(7 to "D"),
        "妙" to mapOf(0 to "PD", 4 to "D", 5 to "D"),
        "唐" to mapOf(3 to "HV", 8 to "HV"),
        "塔" to mapOf(7 to "N", 10 to "HV"),
        "感" to mapOf(3 to "V", 4 to "HV", 5 to "H", 10 to "NK"),
        "君" to mapOf(5 to "HV"),
        "字" to mapOf(1 to "D", 3 to "HP"),
        "故" to mapOf(3 to "HV", 5 to "P", 6 to "H"),
        "省" to mapOf(2 to "D", 5 to "HV"),
        "都" to mapOf(6 to "H", 8 to "HPVK"),
        "道" to mapOf(1 to "P", 3 to "P", 5 to "HV", 11 to "N"),
        "著" to mapOf(2 to "V", 8 to "HV"),
        "玄" to mapOf(4 to "D"),
        "引" to mapOf(0 to "HV", 2 to "VHVK"),
        "序" to mapOf(3 to "HP"),
        "供" to mapOf(7 to "D"),
        "秘" to mapOf(5 to "D"),
        "街" to mapOf(8 to "T", 9 to "H"),
        "紫" to mapOf(1 to "H", 2 to "V", 3 to "T", 4 to "P", 5 to "VHK", 11 to "D"),
        "德" to mapOf(5 to "V", 6 to "HV", 7 to "V", 8 to "V", 11 to "D", 12 to "NK"),
        "之" to mapOf(2 to "N"),
        "六" to mapOf(3 to "D"),
        "成" to mapOf(2 to "HVK", 3 to "NK"),
        "泉" to mapOf(0 to "P", 2 to "HV", 4 to "H", 7 to "P"),
        "夏" to mapOf(1 to "P", 3 to "HV", 9 to "N"),
        "皇" to mapOf(0 to "P"),
        "帝" to mapOf(3 to "P", 4 to "D"),
        "高" to mapOf(2 to "V", 3 to "HV", 7 to "V"),
        "暑" to mapOf(9 to "HV"),
        "元" to mapOf(3 to "VHK"),
        "臣" to mapOf(1 to "V", 2 to "HV", 4 to "V"),
        "名" to mapOf(4 to "HV"),
        "言" to mapOf(5 to "HV"),
        "定" to mapOf(1 to "D", 7 to "N"),
        "刻" to mapOf(5 to "D"),
        "普" to mapOf(1 to "P", 6 to "P", 9 to "HV"),
        "照" to mapOf(2 to "H", 3 to "H", 6 to "V", 7 to "HV", 9 to "D", 12 to "D"),
        "慈" to mapOf(1 to "P", 9 to "D", 10 to "NK"),
        "碑" to mapOf(4 to "H", 5 to "P"),
        "出" to mapOf(2 to "V"),
        "而" to mapOf(1 to "P"),
        "乎" to mapOf(2 to "P"),
        "外" to mapOf(4 to "D"),
        "地" to mapOf(0 to "H", 3 to "HVK", 5 to "VHK"),
        "坤" to mapOf(2 to "T"),
        "卯" to mapOf(0 to "P", 1 to "VT"),
        "酉" to mapOf(3 to "P"),
        "乾" to mapOf(4 to "H", 5 to "H", 9 to "H"),
        "象" to mapOf(0 to "P", 2 to "V", 3 to "HV", 9 to "P", 10 to "N"),
    )

    /** The corrections for an item: a single stroke taken out of a character keeps its character's correction. */
    fun overridesFor(item: Item): Map<Int, String> {
        val o = OVERRIDES[item.ch] ?: return emptyMap()
        val i = item.strokeOf ?: return o
        return o[i]?.let { mapOf(0 to it) } ?: emptyMap()
    }
}

/** Bilingual stroke names and the one-line mnemonic of the practice page (design `brushKinematics.classify`, R2-6). */
object StrokeWords {
    private val ZH = mapOf(SegKind.H to "横", SegKind.V to "竖", SegKind.P to "撇", SegKind.N to "捺", SegKind.T to "提", SegKind.D to "点", SegKind.K to "钩")
    private val EN = mapOf(SegKind.H to "horizontal", SegKind.V to "vertical", SegKind.P to "sweep left", SegKind.N to "sweep right", SegKind.T to "rise", SegKind.D to "dot", SegKind.K to "hook")
    private val PINYIN = mapOf(SegKind.H to "héng", SegKind.V to "shù", SegKind.P to "piě", SegKind.N to "nà", SegKind.T to "tí", SegKind.D to "diǎn", SegKind.K to "gōu")

    /** 横折钩, 竖钩, 横撇 …: the first segment's name, then 折 for a corner into 横 / 竖, else the segment's own name. */
    fun name(kinds: List<SegKind>, zh: Boolean): String {
        if (kinds.isEmpty()) return if (zh) "笔" else "stroke"
        if (zh) return ZH.getValue(kinds[0]) + kinds.drop(1).joinToString("") { if (it == SegKind.H || it == SegKind.V) "折" else ZH.getValue(it) }
        return EN.getValue(kinds[0]) + kinds.drop(1).joinToString("") { " · " + if (it == SegKind.H || it == SegKind.V) "turn" else EN.getValue(it) }
    }

    /** "横 héng · horizontal" for a single-segment stroke (design i18n note), the plain name otherwise. */
    fun nameWithPinyin(kinds: List<SegKind>, zh: Boolean): String =
        if (!zh && kinds.size == 1) "${EN.getValue(kinds[0])} (${ZH.getValue(kinds[0])} ${PINYIN.getValue(kinds[0])})" else name(kinds, zh)

    private fun move(k: SegKind, first: Boolean, last: Boolean, zh: Boolean, entry: SchoolMotion.Entry, needle: Boolean): String {
        val start = if (!first) "" else when {
            k == SegKind.P || k == SegKind.T -> if (zh) "落笔顿一下，" else "Press down, "
            entry == SchoolMotion.Entry.CANG -> if (zh) "先往回缩一下，" else "Tuck back first, "
            entry == SchoolMotion.Entry.QIE -> if (zh) "笔尖斜着切进纸，" else "Cut in at an angle, "
            else -> if (zh) "笔尖顺势落下，" else "Touch down and go, "
        }
        val body = when (k) {
            SegKind.H -> if (zh) "往右走（横）" else "run right (horizontal)"
            SegKind.V -> if (needle && last) (if (zh) "往下走，越走越轻（悬针）" else "run down and lighten to a point (needle)") else if (zh) "往下走（竖）" else "run down (vertical)"
            SegKind.P -> if (zh) "往左下越走越快，甩出去（撇）" else "sweep down-left, faster and lighter (sweep left)"
            SegKind.N -> if (zh) "越走越重，压住再送出去（捺）" else "heavier as you go, press, then push out (sweep right)"
            SegKind.T -> if (zh) "往右上挑出去（提）" else "flick up to the right (rise)"
            SegKind.D -> if (zh) "压下去，回锋提起（点）" else "press, turn back, lift (dot)"
            SegKind.K -> if (zh) "顿一下，挑出去（钩）" else "stop, then flick out (hook)"
        }
        val corner = if (!first && k != SegKind.K) (if (zh) "顿一下转向，" else "stop and turn, ") else ""
        val end = if (!last) "" else when (k) {
            SegKind.H, SegKind.V -> if (needle) "" else if (entry == SchoolMotion.Entry.LU) (if (zh) "，轻顿就起" else ", light stop, lift") else if (zh) "，到头顿一下、缩回来" else ", stop, tuck back"
            else -> ""
        }
        val s = start + corner + body + end
        return if (zh) s else s.replaceFirstChar { it.uppercase() }
    }

    /** "先往回缩一下，往右走（横），到头顿一下、缩回来" — segments joined with " · ". */
    fun mnemonic(kinds: List<SegKind>, zh: Boolean, entry: SchoolMotion.Entry, needle: Boolean = false): String =
        kinds.mapIndexed { i, k -> move(k, i == 0, i == kinds.size - 1, zh, entry, needle) }.joinToString(" · ")

    /** 永 has eight techniques on its five strokes (design `content.sets[yong].note`): the classic names per stroke. */
    fun yongTerms(stroke: Int, zh: Boolean): String? {
        val zhT = listOf("侧（点）", "勒 · 努 · 趯（横折钩）", "策 · 掠（横撇）", "啄（短撇）", "磔（捺）")
        val enT = listOf("cè, the dot", "lè · nǔ · tì, across, down, hook", "cè · lüè, rise and sweep", "zhuó, the peck", "zhé, the long sweep right")
        return (if (zh) zhT else enT).getOrNull(stroke)
    }
}
