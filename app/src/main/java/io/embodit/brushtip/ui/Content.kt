package io.embodit.brushtip.ui

import android.content.Context
import android.os.SystemClock
import io.embodit.brushtip.domain.CharDict
import io.embodit.brushtip.domain.GlyphData
import io.embodit.brushtip.domain.GlyphLibrary
import io.embodit.brushtip.domain.Item
import io.embodit.brushtip.domain.Lessons
import io.embodit.brushtip.domain.RubbingLibrary
import io.embodit.brushtip.domain.Rubbings
import io.embodit.brushtip.domain.School
import io.embodit.brushtip.domain.SchoolShapes
import io.embodit.brushtip.domain.StrokePath
import io.embodit.brushtip.domain.StyledGlyph
import io.embodit.brushtip.platform.BtLog

/**
 * The bundled skeletons and the per-school outlines made from them (design N13: built on first use and cached; the 38
 * lesson items of the chosen school are warmed up in the background at start). Thread-safe; cheap to call from Compose.
 */
object Content {
    @Volatile var lib: GlyphLibrary = GlyphLibrary(emptyMap())
        private set

    private val styled = object : LinkedHashMap<String, StyledGlyph>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StyledGlyph>?) = size > 400
    }
    private val paths = object : LinkedHashMap<String, List<StrokePath>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<StrokePath>>?) = size > 24
    }

    /** The steles' own characters (v0.3, assets/rubbings). */
    @Volatile var rubbings: Rubbings = Rubbings.EMPTY
        private set

    /** Pinyin + one-line meanings (assets/dict, q3-2). */
    @Volatile var dict: CharDict = CharDict.EMPTY
        private set

    private fun asset(context: Context, name: String): String? = runCatching { context.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull()

    fun load(context: Context) {
        if (dict.size == 0) dict = runCatching { CharDict.parse(asset(context, "dict/chars.json"), asset(context, "dict/lesson-gloss.json")) }.onFailure { BtLog.e("CONTENT dict failed: $it", it) }.getOrDefault(CharDict.EMPTY)
        if (rubbings.steles.isEmpty()) {
            val t0 = SystemClock.elapsedRealtime()
            rubbings = Rubbings(Rubbings.ALL_STELES.mapNotNull { st -> asset(context, "rubbings/$st.json")?.let { j -> runCatching { st to RubbingLibrary.parse(st, j) }.onFailure { BtLog.e("CONTENT rubbings $st failed: $it", it) }.getOrNull() } }.toMap())
            BtLog.i("CONTENT rubbings ${rubbings.steles.joinToString { "${it.stele}=${it.size}" }} in ${SystemClock.elapsedRealtime() - t0} ms")
        }
        if (lib.size > 0) return
        val t0 = SystemClock.elapsedRealtime()
        lib = runCatching { GlyphLibrary.parse(context.assets.open("strokes/glyphs.json").bufferedReader(Charsets.UTF_8).use { it.readText() }) }
            .onFailure { BtLog.e("CONTENT load failed: $it", it) }.getOrDefault(GlyphLibrary(emptyMap()))
        BtLog.i("CONTENT glyphs=${lib.size} in ${SystemClock.elapsedRealtime() - t0} ms")
    }

    fun glyph(item: Item): GlyphData? = Lessons.glyphFor(item, lib)

    fun styled(item: Item, school: School): StyledGlyph? {
        val key = "${school.id}|${item.id}"
        synchronized(this) { styled[key]?.let { return it } }
        val overrides = Lessons.overridesFor(item)
        val r = Lessons.rubbingFor(item, rubbings, school)
        val g = glyph(item)
        if (g == null) return null
        val s = runCatching {
            val skeleton = SchoolShapes.style(g!!.medians, school, overrides)
            if (r != null && r.strokes.size == skeleton.strokes.size) SchoolShapes.fromRubbing(r, skeleton) else skeleton
        }.onFailure { BtLog.e("CONTENT style ${item.id} ${school.id} failed: $it", it) }.getOrNull() ?: return null
        synchronized(this) { styled[key] = s }
        return s
    }

    /** True when [item] is shown with a stele's own character in [school], false when it is computed (写任意字). */
    fun isRubbing(item: Item, school: School): Boolean = Lessons.rubbingFor(item, rubbings, school)?.strokes?.size == glyph(item)?.strokeCount

    /** The stroke paths of [item] laid out in a cell of [cellMm] (character height = 0.72 x cell, design `cells.charSize`). */
    fun paths(item: Item, school: School, cellMm: Float): List<StrokePath> {
        val key = "${school.id}|${item.id}|$cellMm"
        synchronized(this) { paths[key]?.let { return it } }
        val st = styled(item, school) ?: return emptyList()
        val mmPerUnit = 0.72 * cellMm / 1024.0
        val out = st.strokes.map { StrokePath.build(it, mmPerUnit) }
        synchronized(this) { paths[key] = out }
        return out
    }

    /** Background warm-up of one school's lesson items (design N13). */
    fun warm(school: School) {
        val t0 = SystemClock.elapsedRealtime()
        Lessons.ALL.forEach { styled(it, school) }
        BtLog.i("CONTENT warm school=${school.id} items=${Lessons.ALL.size} in ${SystemClock.elapsedRealtime() - t0} ms")
    }
}
