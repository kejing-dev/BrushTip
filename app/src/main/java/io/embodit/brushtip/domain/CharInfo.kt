package io.embodit.brushtip.domain

import org.json.JSONObject

/**
 * What the app can say about one character: its reading and a one-line meaning. [zh] is only there for the lesson
 * characters (hand-written, assets/dict/lesson-gloss.json); every other bundled character has the reading and a short
 * English gloss from Make Me a Hanzi's dictionary (assets/dict/chars.json, LGPL, see the file's `_license` note).
 */
data class CharInfo(val ch: String, val pinyin: String, val zh: String?, val en: String) {
    /** True when the meaning is the app's own curated one-liner (both languages), not the dictionary gloss. */
    val curated: Boolean
        get() = zh != null
}

/** Readings and meanings of the bundled characters, parsed from the two JSON assets under assets/dict/. */
class CharDict(private val map: Map<String, CharInfo>) {
    val size: Int
        get() = map.size

    fun info(ch: String): CharInfo? = map[ch]

    /**
     * "永 yǒng · 长久，永远" / "永 yǒng · forever". Without a curated Chinese line both languages show the reading and
     * the English gloss ("藏 cáng · to conceal, to hide"); an unknown character is returned as it is.
     */
    fun label(ch: String, zh: Boolean): String {
        val i = map[ch] ?: return ch
        val meaning = (if (zh) i.zh else null) ?: i.en
        return listOf(i.pinyin, meaning).filter { it.isNotEmpty() }.joinToString(SEP).let { if (it.isEmpty()) ch else "$ch $it" }
    }

    companion object {
        const val SEP = " · "

        val EMPTY = CharDict(emptyMap())

        /**
         * [charsJson]: assets/dict/chars.json (`{"chars": {"永": {"p": "yǒng", "d": "long"}}}`); [glossJson]:
         * assets/dict/lesson-gloss.json (`{"chars": {"永": {"p": "yǒng", "zh": "长久，永远", "en": "forever"}}}`), whose
         * entries win over the dictionary's. Either may be null or empty.
         */
        fun parse(charsJson: String?, glossJson: String? = null): CharDict {
            val out = LinkedHashMap<String, CharInfo>()
            if (!charsJson.isNullOrBlank()) {
                val chars = JSONObject(charsJson).optJSONObject("chars")
                if (chars != null) for (ch in chars.keys()) {
                    val o = chars.getJSONObject(ch)
                    out[ch] = CharInfo(ch, o.optString("p"), null, o.optString("d"))
                }
            }
            if (!glossJson.isNullOrBlank()) {
                val chars = JSONObject(glossJson).optJSONObject("chars")
                if (chars != null) for (ch in chars.keys()) {
                    val o = chars.getJSONObject(ch)
                    val base = out[ch]
                    out[ch] = CharInfo(
                        ch,
                        o.optString("p").ifEmpty { base?.pinyin ?: "" },
                        o.optString("zh").ifEmpty { null },
                        o.optString("en").ifEmpty { base?.en ?: "" },
                    )
                }
            }
            return CharDict(out)
        }
    }
}
