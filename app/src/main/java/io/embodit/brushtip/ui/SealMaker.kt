package io.embodit.brushtip.ui

import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Typeface
import io.embodit.brushtip.domain.Item
import io.embodit.brushtip.domain.Lessons
import io.embodit.brushtip.domain.School
import io.embodit.brushtip.domain.SchoolShapes
import io.embodit.brushtip.domain.ink.SealName
import io.embodit.brushtip.platform.BtLog

/**
 * Cuts the user's name seal (v0.3.1). A character the app has strokes for is drawn in its own regular script (the
 * computed 颜-style outline: full strokes read well cut into the stone); anything else (rare characters, Latin
 * letters) comes from the system serif font, so every name can be cut.
 */
object SealMaker {
    /** The seal text in use: the user's name, or 「永」 until one is set. */
    @Volatile
    var name: String = SealName.DEFAULT
        private set

    @Volatile private var cached: Pair<String, List<FloatArray>>? = null

    fun use(text: String) {
        name = SealName.clean(text).ifEmpty { SealName.DEFAULT }
    }

    /** The face of the seal in use, for `stampSeal(polyExtentMm = SealName.EXTENT, glyphFill = SealName.FILL)`. */
    fun face(): List<FloatArray> = face(name)

    /** The face of a seal reading [text]; empty when none of it can be drawn. */
    fun face(text: String): List<FloatArray> {
        cached?.let { if (it.first == text) return it.second }
        val chars = SealName.chars(SealName.clean(text))
        val glyphs = chars.map { outline(it) }
        val usable = glyphs.filter { it.isNotEmpty() }
        val f = if (usable.isEmpty()) emptyList() else SealName.face(usable, SealName.isRow(chars))
        cached = text to f
        return f
    }

    /** Closed outlines of one character, x right, y down. */
    private fun outline(ch: String): List<FloatArray> {
        val item = Item.char(ch)
        val g = Content.glyph(item)
        if (g != null) {
            runCatching {
                val st = SchoolShapes.style(g.medians, School.YAN, Lessons.overridesFor(item))
                return st.strokes.flatMap { s -> s.polys.filter { it.size > 2 }.map { poly -> FloatArray(poly.size * 2) { i -> if (i % 2 == 0) poly[i / 2].x.toFloat() else (900 - poly[i / 2].y).toFloat() } } }
            }.onFailure { BtLog.w("SEAL outline $ch failed: $it") }
        }
        return runCatching { fontOutline(ch) }.onFailure { BtLog.w("SEAL font outline $ch failed: $it") }.getOrDefault(emptyList())
    }

    private fun fontOutline(ch: String): List<FloatArray> {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textSize = 400f
        }
        val path = Path()
        paint.getTextPath(ch, 0, ch.length, 0f, 0f, path)
        val pm = PathMeasure(path, true)
        val out = ArrayList<FloatArray>()
        val pos = FloatArray(2)
        do {
            val len = pm.length
            if (len < 4f) continue
            val n = (len / 3f).toInt().coerceIn(8, 600)
            val q = FloatArray(n * 2)
            for (i in 0 until n) {
                pm.getPosTan(len * i / n, pos, null)
                q[i * 2] = pos[0]
                q[i * 2 + 1] = pos[1]
            }
            out += q
        } while (pm.nextContour())
        return out
    }
}
