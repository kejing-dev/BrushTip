package io.embodit.brushtip.domain

import java.io.File

/** The bundled skeletons, read from the app's asset (tests run from the module directory). */
object TestGlyphs {
    val lib: GlyphLibrary by lazy {
        val f = listOf(File("src/main/assets/strokes/glyphs.json"), File("app/src/main/assets/strokes/glyphs.json")).first { it.exists() }
        GlyphLibrary.parse(f.readText(Charsets.UTF_8))
    }

    fun styled(item: Item, school: School): StyledGlyph = SchoolShapes.style(Lessons.glyphFor(item, lib)!!.medians, school, Lessons.overridesFor(item))

    fun paths(item: Item, school: School, cellMm: Float = 80f): List<StrokePath> = styled(item, school).strokes.map { StrokePath.build(it, 0.72 * cellMm / 1024.0) }
}
