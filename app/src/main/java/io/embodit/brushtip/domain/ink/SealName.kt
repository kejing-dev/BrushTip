package io.embodit.brushtip.domain.ink

import kotlin.math.max
import kotlin.math.min

/**
 * The user's name seal (v0.3.1, user 2026-11-26「作品盖章最好能有个让用户自己署名的功能，在作品 UI 里让用户输入名字，
 * 生成印章」): up to four characters cut white into the cinnabar face (白文), laid out the way a name seal reads:
 * columns from the right, each from the top. A name in Latin letters reads in one row from the left.
 */
object SealName {
    const val MAX_CHARS = 4

    /** The seal every sheet carries until the user signs: 「永」, as before. */
    const val DEFAULT = "永"

    /** What was typed, as a seal text: no blanks, at most [MAX_CHARS] characters (whole code points). */
    fun clean(text: String): String {
        val out = StringBuilder()
        var n = 0
        var i = 0
        while (i < text.length && n < MAX_CHARS) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.isWhitespace(cp) || Character.isISOControl(cp)) continue
            out.appendCodePoint(cp)
            n++
        }
        return out.toString()
    }

    /** The characters of a seal text, one string per code point. */
    fun chars(text: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            out += String(Character.toChars(cp))
        }
        return out
    }

    /** Left, top, right, bottom of a cell in the unit face (x right, y down). */
    class Cell(val l: Float, val t: Float, val r: Float, val b: Float)

    /**
     * Where [n] characters sit, in reading order. Chinese: 1 = the whole face; 2 = one column, top then bottom; 3 = the
     * first fills the right column, the other two share the left; 4 = right column top, bottom, then the left column.
     * [row] (Latin letters): one row from the left.
     */
    fun cells(n: Int, row: Boolean = false): List<Cell> = when {
        n <= 0 -> emptyList()
        row -> (0 until n).map { Cell(it / n.toFloat(), 0f, (it + 1) / n.toFloat(), 1f) }
        n == 1 -> listOf(Cell(0f, 0f, 1f, 1f))
        n == 2 -> listOf(Cell(0f, 0f, 1f, 0.5f), Cell(0f, 0.5f, 1f, 1f))
        n == 3 -> listOf(Cell(0.5f, 0f, 1f, 1f), Cell(0f, 0f, 0.5f, 0.5f), Cell(0f, 0.5f, 0.5f, 1f))
        else -> listOf(Cell(0.5f, 0f, 1f, 0.5f), Cell(0.5f, 0.5f, 1f, 1f), Cell(0f, 0f, 0.5f, 0.5f), Cell(0f, 0.5f, 0.5f, 1f))
    }

    /** One row from the left when every character is a Latin letter or a digit. */
    fun isRow(chars: List<String>): Boolean = chars.size > 1 && chars.all { it.length == 1 && it[0].code < 0x250 }

    /**
     * The face of the seal: [glyphs] holds each character's closed outlines (x right, y down, any unit); every
     * character is fitted into its cell, stretched to fill it the way seal characters are (never by more than
     * [MAX_STRETCH] one way). Returns outlines in a square of [EXTENT] about the centre, ready for
     * [SealStamp] / `InkCanvas.stampSeal` with `polyExtentMm = EXTENT, glyphFill = FILL`.
     */
    fun face(glyphs: List<List<FloatArray>>, row: Boolean = false): List<FloatArray> {
        val cells = cells(glyphs.size, row)
        val out = ArrayList<FloatArray>()
        glyphs.forEachIndexed { k, polys ->
            var x0 = Float.MAX_VALUE
            var y0 = Float.MAX_VALUE
            var x1 = -Float.MAX_VALUE
            var y1 = -Float.MAX_VALUE
            for (q in polys) for (i in q.indices) {
                val v = q[i]
                if (i % 2 == 0) {
                    x0 = min(x0, v)
                    x1 = max(x1, v)
                } else {
                    y0 = min(y0, v)
                    y1 = max(y1, v)
                }
            }
            if (x1 <= x0 && y1 <= y0) return@forEachIndexed
            val c = cells[k]
            val cw = (c.r - c.l) * EXTENT * (1 - 2 * GAP)
            val ch = (c.b - c.t) * EXTENT * (1 - 2 * GAP)
            val w = max(x1 - x0, 1e-3f)
            val h = max(y1 - y0, 1e-3f)
            var sx = cw / w
            var sy = ch / h
            if (sx > sy * MAX_STRETCH) sx = sy * MAX_STRETCH
            if (sy > sx * MAX_STRETCH) sy = sx * MAX_STRETCH
            val cx = ((c.l + c.r) / 2 - 0.5f) * EXTENT
            val cy = ((c.t + c.b) / 2 - 0.5f) * EXTENT
            val mx = (x0 + x1) / 2
            val my = (y0 + y1) / 2
            for (q in polys) out += FloatArray(q.size) { i -> if (i % 2 == 0) cx + (q[i] - mx) * sx else cy + (q[i] - my) * sy }
        }
        return out
    }

    const val EXTENT = 100f

    /** The characters take this share of the face (the rest is the rim and its white line). */
    const val FILL = 0.8f

    /** Blank round each character, as a share of its cell. */
    const val GAP = 0.06f
    const val MAX_STRETCH = 1.6f
}
