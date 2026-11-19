package io.embodit.brushtip.domain

import java.io.File
import org.junit.Test

/**
 * Tool (q3-4, profile B30): with BRUSHTIP_STYLES_OUT set, writes the outlines of BRUSHTIP_STYLES_CHARS (default 永十大)
 * in all four schools as JSON for tools/styles_compare.py, which draws apps/brush-tip/build/styles-compare.png.
 */
class StylesCompareExport {
    @Test
    fun export() {
        val out = System.getenv("BRUSHTIP_STYLES_OUT")?.takeIf { it.isNotBlank() } ?: return
        val chars = (System.getenv("BRUSHTIP_STYLES_CHARS")?.takeIf { it.isNotBlank() } ?: "永十大").map { it.toString() }
        val sb = StringBuilder("{")
        chars.forEachIndexed { ci, ch ->
            if (ci > 0) sb.append(",")
            sb.append("\"$ch\":{")
            School.ALL.forEachIndexed { si, sc ->
                if (si > 0) sb.append(",")
                val g = TestGlyphs.styled(Item.char(ch), sc)
                sb.append("\"${sc.id}\":[")
                sb.append(g.strokes.flatMap { it.polys }.joinToString(",") { poly -> poly.joinToString(",", "[", "]") { "[%.1f,%.1f]".format(java.util.Locale.US, it.x, it.y) } })
                sb.append("]")
            }
            sb.append("}")
        }
        sb.append("}")
        File(out).writeText(sb.toString())
    }
}
