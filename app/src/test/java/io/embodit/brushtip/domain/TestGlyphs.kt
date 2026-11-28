package io.embodit.brushtip.domain

import java.io.File

/** The bundled skeletons, read from the app's asset (tests run from the module directory). */
object TestGlyphs {
    val lib: GlyphLibrary by lazy {
        val f = listOf(File("src/main/assets/strokes/glyphs.json"), File("app/src/main/assets/strokes/glyphs.json")).first { it.exists() }
        GlyphLibrary.parse(f.readText(Charsets.UTF_8))
    }

    /** The steles' own characters (assets/rubbings, v0.3). */
    val rubbings: Rubbings by lazy {
        val dir = listOf(File("src/main/assets/rubbings"), File("app/src/main/assets/rubbings")).firstOrNull { it.isDirectory }
        Rubbings(Rubbings.ALL_STELES.mapNotNull { st -> dir?.resolve("$st.json")?.takeIf { it.exists() }?.let { st to RubbingLibrary.parse(st, it.readText(Charsets.UTF_8)) } }.toMap())
    }

    /** What the app shows: the rubbing when one exists, else the computed outline. */
    fun shown(item: Item, school: School): StyledGlyph =
        styled(item, school).let { sk -> Lessons.rubbingFor(item, rubbings, school)?.takeIf { it.strokes.size == sk.strokes.size }?.let { SchoolShapes.fromRubbing(it, sk) } ?: sk }

    fun styled(item: Item, school: School): StyledGlyph = SchoolShapes.style(Lessons.glyphFor(item, lib)!!.medians, school, Lessons.overridesFor(item))

    fun paths(item: Item, school: School, cellMm: Float = 80f): List<StrokePath> = styled(item, school).strokes.map { StrokePath.build(it, 0.72 * cellMm / 1024.0) }
}
