package io.embodit.brushtip.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * v0.3 (user 2026-11-25「改成公版拓本截字……全部都按最正宗的来，尤其是长宽比例要对」): the copybook characters are the
 * steles' own characters. assets/rubbings/<stele>.json is made by tools/build_rubbings.py from single-character crops
 * of public-domain rubbings / scrolls (tools/rubbings/<stele>/index.json names the scan, edition and licence):
 * each stroke's outline is the rubbing's own ink (split per stroke), its median is the Make Me a Hanzi median fitted
 * onto that ink. One scale per stele, so width : height and the size against the neighbours are the rubbing's.
 */
data class RubbingStroke(val polys: List<List<Pt>>, val median: List<Pt>)

data class RubbingGlyph(val ch: String, val stele: String, val strokes: List<RubbingStroke>)

class RubbingLibrary(val stele: String, val school: String, private val map: Map<String, RubbingGlyph>) {
    operator fun get(ch: String): RubbingGlyph? = map[ch]

    val chars: Set<String>
        get() = map.keys

    val size: Int
        get() = map.size

    companion object {
        private fun pts(a: JSONArray): List<Pt> = (0 until a.length()).map { i -> a.getJSONArray(i).let { Pt(it.getDouble(0), it.getDouble(1)) } }

        fun parse(stele: String, json: String): RubbingLibrary {
            val o = JSONObject(json)
            val school = o.optJSONObject("_source")?.optString("school").orEmpty()
            val chars = o.getJSONObject("chars")
            val out = LinkedHashMap<String, RubbingGlyph>()
            for (ch in chars.keys()) {
                val ss = chars.getJSONObject(ch).getJSONArray("strokes")
                val strokes = (0 until ss.length()).map { i ->
                    val s = ss.getJSONObject(i)
                    val ps = s.getJSONArray("polys")
                    RubbingStroke((0 until ps.length()).map { pts(ps.getJSONArray(it)) }, pts(s.getJSONArray("median")))
                }
                out[ch] = RubbingGlyph(ch, stele, strokes)
            }
            return RubbingLibrary(stele, school, out)
        }
    }
}

/** Which stele draws a character in which school. */
class Rubbings(private val libs: Map<String, RubbingLibrary>) {
    val steles: Collection<RubbingLibrary>
        get() = libs.values

    fun lib(stele: String): RubbingLibrary? = libs[stele]

    /**
     * The rubbing [ch] is shown with in [school]: the stele of its own set first ([prefer], e.g. 多宝塔碑 for the 多宝塔
     * set), then the school's steles in [ORDER]. Null when no stele of that school has it (only 写任意字 can ask that:
     * every lesson character is checked by RubbingsTest).
     */
    fun find(ch: String, school: String, prefer: String? = null): RubbingGlyph? {
        prefer?.let { libs[it]?.get(ch) }?.let { return it }
        for (st in ORDER[school].orEmpty()) libs[st]?.get(ch)?.let { return it }
        return null
    }

    fun has(ch: String, school: String) = find(ch, school) != null

    companion object {
        /** Each school's steles, most-used copybook first (颜勤礼碑 is the one most children start from). */
        val ORDER: Map<String, List<String>> = mapOf(
            "yan" to listOf("qinli", "duobao"),
            "liu" to listOf("xuanmi"),
            "ou" to listOf("jiucheng"),
            "zhao" to listOf("danba", "sanmen"),
        )

        val ALL_STELES: List<String> = ORDER.values.flatten()

        val EMPTY = Rubbings(emptyMap())
    }
}
