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

/** One copybook set (design `content.sets`). Names / slogans are string resources `set_<id>` / `set_<id>_slogan`. */
data class LessonSet(val id: String, val items: List<Item>, val defaultSpeed: Speed = Speed.NORMAL)

object Lessons {
    val BASICS = LessonSet(
        "basics",
        listOf(
            Item.stroke(0, "一", 0), Item.stroke(1, "十", 1), Item.stroke(2, "人", 0), Item.stroke(3, "人", 1),
            Item.stroke(4, "主", 0), Item.stroke(5, "地", 2), Item.stroke(6, "小", 0), Item.stroke(7, "口", 1),
        ),
        Speed.SLOW,
    )

    val SETS: List<LessonSet> = listOf(
        BASICS,
        LessonSet("count", "一二三十工".map { Item.char(it.toString()) }),
        LessonSet("people", "人大天口中".map { Item.char(it.toString()) }),
        LessonSet("nature", "山水日月木".map { Item.char(it.toString()) }),
        LessonSet("yong", "永小心火文".map { Item.char(it.toString()) }),
        LessonSet("door", "春安和乐福".map { Item.char(it.toString()) }),
    )

    /** All 33 built-in items in order (8 strokes + 25 characters, the six sets of design `content.sets`). */
    val ALL: List<Item> = SETS.flatMap { it.items }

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

    /** The glyph an item shows. */
    fun glyphFor(item: Item, lib: GlyphLibrary): GlyphData? {
        val g = lib[item.ch] ?: return null
        return item.strokeOf?.let { isolate(g, it) } ?: g
    }

    /**
     * Human corrections of the segment classifier (design `content.source` "人工校正字段", tools/strokes-review.md):
     * char -> stroke index -> kinds, checked by StrokeKindsTest for all 33 items in all four schools.
     */
    val OVERRIDES: Map<String, Map<Int, String>> = mapOf(
        "主" to mapOf(0 to "D"),
        "中" to mapOf(1 to "HV"),
        "木" to mapOf(3 to "D"),
        "小" to mapOf(1 to "D", 2 to "D"),
        "心" to mapOf(0 to "D", 1 to "NK", 3 to "D"),
        "火" to mapOf(3 to "D"),
        "春" to mapOf(4 to "N"),
        "安" to mapOf(1 to "D", 3 to "PD"),
        "和" to mapOf(6 to "HV"),
        "乐" to mapOf(3 to "D", 4 to "D"),
        "福" to mapOf(5 to "V", 6 to "HV"),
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
