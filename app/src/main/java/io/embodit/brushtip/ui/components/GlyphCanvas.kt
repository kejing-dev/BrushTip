package io.embodit.brushtip.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.unit.Dp
import io.embodit.brushtip.domain.Item
import io.embodit.brushtip.domain.School
import io.embodit.brushtip.domain.StyledGlyph
import io.embodit.brushtip.domain.StyledStroke
import io.embodit.brushtip.ui.Content

/**
 * A character drawn from its school outlines (design `schools.ui`: the window shows the chosen school's form, not a
 * font). [highlight] >= 0 draws that stroke in [accent], the others in [color]; strokes after [upTo] are left out.
 */
@Composable
internal fun GlyphCanvas(item: Item, school: School, size: Dp, color: Color, modifier: Modifier = Modifier, highlight: Int = -1, accent: Color = color, upTo: Int = Int.MAX_VALUE, only: Int? = null) {
    val g = remember(item.id, school.id, Content.lib.size) { Content.styled(item, school) } ?: return
    GlyphCanvas(g, size, color, modifier, highlight, accent, upTo, only)
}

@Composable
internal fun GlyphCanvas(g: StyledGlyph, size: Dp, color: Color, modifier: Modifier = Modifier, highlight: Int = -1, accent: Color = color, upTo: Int = Int.MAX_VALUE, only: Int? = null) {
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension / 1024f
        g.strokes.forEachIndexed { i, st ->
            if (i > upTo) return@forEachIndexed
            if (only != null && i != only) return@forEachIndexed
            drawPath(strokePath(st, s, if (only != null) centreOf(st) else null), if (i == highlight) accent else color)
        }
    }
}

/** A single stroke centred and enlarged in its box (the stroke list on the practice page). */
private fun centreOf(st: StyledStroke): FloatArray {
    var minX = Double.MAX_VALUE
    var maxX = -Double.MAX_VALUE
    var minY = Double.MAX_VALUE
    var maxY = -Double.MAX_VALUE
    st.polys.forEach { p -> p.forEach { q -> minX = minOf(minX, q.x); maxX = maxOf(maxX, q.x); minY = minOf(minY, q.y); maxY = maxOf(maxY, q.y) } }
    val size = maxOf(maxX - minX, maxY - minY, 200.0)
    val k = (860.0 / size).coerceAtMost(2.5)
    return floatArrayOf(((minX + maxX) / 2).toFloat(), ((minY + maxY) / 2).toFloat(), k.toFloat())
}

private fun strokePath(st: StyledStroke, s: Float, centre: FloatArray?): Path {
    val path = Path()
    path.fillType = PathFillType.NonZero
    for (poly in st.polys) {
        poly.forEachIndexed { i, q ->
            var x = q.x.toFloat()
            var y = q.y.toFloat()
            if (centre != null) {
                x = 512f + (x - centre[0]) * centre[2]
                y = 388f + (y - centre[1]) * centre[2]
            }
            // glyph y points up with its origin 900 below the top of the em box
            val px = x * s
            val py = (900f - y) * s
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
    }
    return path
}
