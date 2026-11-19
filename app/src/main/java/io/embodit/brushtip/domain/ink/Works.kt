package io.embodit.brushtip.domain.ink

import org.json.JSONArray
import org.json.JSONObject

/** One saved demo sheet: the character, the school it was written in, when, and the PNG under `files/works/`. */
data class WorkEntry(
    val id: String,
    val char: String,
    val schoolId: String,
    val timestamp: Long,
    val fileName: String,
)

/**
 * The works index (ink-brush design `performer.save` / `dataModel.works`): newest first, the same character in the
 * same school keeps only its newest sheet, at most [MAX] sheets. Immutable: [add] and [remove] return the new index
 * and the entries that fell out, whose files the store deletes.
 */
class Works(entries: List<WorkEntry> = emptyList()) {
    val entries: List<WorkEntry> = normalise(entries).first

    data class Change(val works: Works, val removed: List<WorkEntry>)

    val size: Int
        get() = entries.size

    fun find(id: String): WorkEntry? = entries.firstOrNull { it.id == id }

    fun find(char: String, schoolId: String): WorkEntry? = entries.firstOrNull { it.char == char && it.schoolId == schoolId }

    fun add(entry: WorkEntry): Change {
        // the sheet just written wins over the one it replaces, whatever the clocks say
        val rest = entries.filterNot { it.id == entry.id || (it.char == entry.char && it.schoolId == entry.schoolId) }
        val (kept, dropped) = normalise(rest + entry, pinned = entry.id)
        val replaced = entries.filter { it.id != entry.id && it.char == entry.char && it.schoolId == entry.schoolId }
        return Change(Works(kept), replaced + dropped)
    }

    fun remove(id: String): Change {
        val gone = entries.filter { it.id == id }
        return Change(Works(entries - gone.toSet()), gone)
    }

    fun toJson(): String {
        val a = JSONArray()
        for (e in entries) {
            a.put(JSONObject().put("id", e.id).put("char", e.char).put("school", e.schoolId).put("at", e.timestamp).put("file", e.fileName))
        }
        return JSONObject().put("v", VERSION).put("works", a).toString()
    }

    override fun equals(other: Any?): Boolean = other is Works && other.entries == entries

    override fun hashCode(): Int = entries.hashCode()

    override fun toString(): String = "Works($entries)"

    companion object {
        const val MAX = 20
        const val VERSION = 1

        /** Reads an index; anything unreadable gives an empty one, a broken entry is skipped. */
        fun fromJson(text: String?): Works {
            if (text.isNullOrBlank()) return Works()
            return runCatching {
                val a = JSONObject(text).optJSONArray("works") ?: JSONArray()
                val list = ArrayList<WorkEntry>()
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    val id = o.optString("id", "")
                    val ch = o.optString("char", "")
                    val file = o.optString("file", "")
                    if (id.isEmpty() || ch.isEmpty() || !safeFile(file)) continue
                    list += WorkEntry(id, ch, o.optString("school", ""), o.optLong("at", 0L), file)
                }
                Works(list)
            }.getOrDefault(Works())
        }

        /** A new entry for a sheet written at [timestamp]: the id is unique per save and safe as a file name. */
        fun newEntry(char: String, schoolId: String, timestamp: Long): WorkEntry {
            val cps = char.codePoints().toArray().joinToString("") { Integer.toHexString(it) }
            val school = schoolId.filter { it.isLetterOrDigit() && it.code < 128 }.ifEmpty { "x" }
            val id = "${java.lang.Long.toString(timestamp, 36)}-u$cps-$school"
            return WorkEntry(id, char, schoolId, timestamp, "$id.png")
        }

        /** Index files only ever name a plain file inside the works folder. */
        fun safeFile(name: String): Boolean = name.isNotEmpty() && name.length <= 120 && !name.startsWith(".") && name.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }

        private fun normalise(list: List<WorkEntry>, pinned: String? = null): Pair<List<WorkEntry>, List<WorkEntry>> {
            val sorted = list.sortedWith(compareByDescending<WorkEntry> { it.id == pinned }.thenByDescending { it.timestamp })
            val kept = ArrayList<WorkEntry>()
            val dropped = ArrayList<WorkEntry>()
            for (e in sorted) {
                val twin = kept.any { it.id == e.id || (it.char == e.char && it.schoolId == e.schoolId) }
                if (twin || kept.size >= MAX) dropped += e else kept += e
            }
            return kept.sortedByDescending { it.timestamp } to dropped
        }
    }
}
