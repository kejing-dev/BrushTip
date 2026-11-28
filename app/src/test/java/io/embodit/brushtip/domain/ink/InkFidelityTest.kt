package io.embodit.brushtip.domain.ink

import io.embodit.brushtip.domain.Item
import io.embodit.brushtip.domain.Lessons
import io.embodit.brushtip.domain.Performer
import io.embodit.brushtip.domain.School
import io.embodit.brushtip.domain.StyledGlyph
import io.embodit.brushtip.domain.TestGlyphs
import io.embodit.brushtip.domain.Timeline
import io.embodit.brushtip.domain.WatchSession
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The ink the demo brush leaves against the copybook outline it was writing (user 2026-11-26: 「墨水出来的和字帖不一样」). */
class InkFidelityTest {
    class Score(val id: String, val miss: Double, val spill: Double, val target: Int)

    private fun targetMask(g: StyledGlyph, canvas: InkCanvas): ByteArray {
        val n = canvas.sizePx
        val out = ByteArray(n * n)
        for (st in g.strokes) {
            val polys = st.polys.filter { it.size > 2 }.map { poly ->
                FloatArray(poly.size * 2) { i ->
                    val mm = Performer.g2mm(poly[i / 2].x, poly[i / 2].y)
                    ((mm[i % 2] + canvas.paperMm / 2) * canvas.pxPerMm).toFloat()
                }
            }
            val one = ByteArray(n * n)
            InkRaster.fill(polys, n, one)
            for (i in one.indices) if (one[i].toInt() != 0) out[i] = 1
        }
        return out
    }

    private fun run(item: Item, school: School, dump: File? = null, templates: Boolean = true): Score {
        val g = TestGlyphs.shown(item, school)
        val ch = if (item.isStroke) item.id else item.ch
        val inputs = Performer.fromStyled(g, Performer.specsFor(ch, g))
        val tl: Timeline = Performer.build(inputs, ch, school.id)
        val canvas = InkCanvas(showGrid = false)
        if (System.getenv("INK_DEBUG") != null) println("INKDBG ${school.id}:${item.id} " + tl.strokes.joinToString { "#${it.index} ${it.end} len=${"%.1f".format(it.lengthMm)} corners=${it.corners} hook=${it.hook}" })
        val se = WatchSession(tl, canvas, emptyList(), autoplay = false, templates = if (templates) WatchSession.templates(canvas, inputs) else emptyList())
        se.deposit(se.player.inkEpoch, tl.sealFrom, Int.MAX_VALUE)
        canvas.settle()
        val n = canvas.sizePx
        val snap = canvas.snapshotArgb(false)
        val target = targetMask(g, canvas)
        var t = 0
        var miss = 0
        var spill = 0
        for (y in 0 until n) for (x in 0 until n) {
            val i = y * n + x
            val ink = ((snap[i] shr 8) and 0xFF) < 200
            if (target[i].toInt() != 0) {
                t++
                if (!ink) miss++
            } else if (ink) {
                // 2 px (0.5 mm) of slack round the outline
                var near = false
                for (dy in -2..2) for (dx in -2..2) {
                    val yy = y + dy
                    val xx = x + dx
                    if (yy in 0 until n && xx in 0 until n && target[yy * n + xx].toInt() != 0) near = true
                }
                if (!near) spill++
            }
        }
        if (dump != null) {
            val rgb = ByteArray(n * 2 * n * 3)
            fun put(x: Int, y: Int, c: Int) {
                val o = (y * n * 2 + x) * 3
                rgb[o] = (c shr 16).toByte()
                rgb[o + 1] = (c shr 8).toByte()
                rgb[o + 2] = c.toByte()
            }
            for (y in 0 until n) for (x in 0 until n) {
                val i = y * n + x
                put(x, y, if (target[i].toInt() != 0) 0x141414 else 0xF4EFE4)
                val ink = ((snap[i] shr 8) and 0xFF) < 200
                put(
                    n + x, y,
                    when {
                        target[i].toInt() != 0 && !ink -> 0x2060FF // missed
                        target[i].toInt() == 0 && ink -> 0xFF3020 // spilt
                        else -> snap[i] and 0xFFFFFF
                    },
                )
            }
            dump.parentFile.mkdirs()
            dump.outputStream().use {
                it.write("P6 ${n * 2} $n 255\n".toByteArray())
                it.write(rgb)
            }
        }
        return Score("${school.id}:${item.id}", miss.toDouble() / t.coerceAtLeast(1), spill.toDouble() / t.coerceAtLeast(1), t)
    }

    @Test
    fun theInkCoversTheCopybookCharacter() {
        val dir = System.getenv("INK_DUMP")?.let { File(it) }
        val scores = ArrayList<Score>()
        for (school in School.ALL) for (item in Lessons.ALL) scores += run(item, school)
        val worstMiss = scores.sortedByDescending { it.miss }.take(12)
        val worstSpill = scores.sortedByDescending { it.spill }.take(12)
        println("INK items=${scores.size} meanMiss=${scores.map { it.miss }.average()} meanSpill=${scores.map { it.spill }.average()}")
        println("INK worst miss  " + worstMiss.joinToString { "${it.id}=${"%.3f".format(it.miss)}" })
        println("INK worst spill " + worstSpill.joinToString { "${it.id}=${"%.3f".format(it.spill)}" })
        if (dir != null) {
            val byId = Lessons.ALL.associateBy { it.id }
            for (s in (worstMiss.take(6) + worstSpill.take(6)).distinctBy { it.id }) {
                val (sc, id) = s.id.split(":", limit = 2)
                run(byId.getValue(id), School.ALL.first { it.id == sc }, File(dir, "${s.id.replace(':', '_')}.ppm"))
            }
        }
        assertTrue("ink misses the outline: " + worstMiss.first().let { "${it.id} ${it.miss}" }, worstMiss.first().miss < MAX_MISS)
        assertTrue("ink outside the outline: " + worstSpill.first().let { "${it.id} ${it.spill}" }, worstSpill.first().spill < MAX_SPILL)
    }

    /**
     * The brush tip should stay on the ink of its own stroke: a centre line that crosses bare paper drags the brush
     * there. Not all do yet (v0.3.1: about 6 % of the strokes leave their ink for more than 4 mm: weathered strokes
     * with a real gap in the rubbing, and characters whose stele form the fitted medians do not match, e.g. 泉 定 理).
     * The ink is whole either way ([theInkCoversTheCopybookCharacter]); this keeps the share from growing.
     */
    @Test
    fun theTipStaysOnItsStroke() {
        class Off(val id: String, val runMm: Double, val share: Double)
        val canvas = InkCanvas(showGrid = false)
        val n = canvas.sizePx
        val offs = ArrayList<Off>()
        var strokes = 0
        for (school in School.ALL) for (item in Lessons.ALL) {
            val g = TestGlyphs.shown(item, school)
            val ch = if (item.isStroke) item.id else item.ch
            val inputs = Performer.fromStyled(g, Performer.specsFor(ch, g))
            inputs.forEachIndexed { si, input ->
                val geom = Performer.strokeGeom(input.polys, input.median)
                val mask = ByteArray(n * n)
                InkRaster.fill(input.polys.map { poly -> FloatArray(poly.size * 2) { ((poly[it / 2][it % 2] + canvas.paperMm / 2) * canvas.pxPerMm).toFloat() } }, n, mask)
                var run = 0
                var worst = 0
                var off = 0
                for (p in geom.pts) {
                    val x = ((p[0] + canvas.paperMm / 2) * canvas.pxPerMm).toInt()
                    val y = ((p[1] + canvas.paperMm / 2) * canvas.pxPerMm).toInt()
                    var on = false
                    // 1 mm of slack
                    for (dy in -4..4) for (dx in -4..4) {
                        val yy = y + dy
                        val xx = x + dx
                        if (yy in 0 until n && xx in 0 until n && mask[yy * n + xx].toInt() != 0) on = true
                    }
                    if (on) run = 0 else {
                        run++
                        off++
                        if (run > worst) worst = run
                    }
                }
                strokes++
                offs += Off("${school.id}:${item.id}#$si", worst * Performer.STEP, off.toDouble() / geom.pts.size)
            }
        }
        val bad = offs.filter { it.runMm > MAX_OFF_MM }.sortedByDescending { it.runMm }
        println("TIP strokes=$strokes off>${MAX_OFF_MM}mm=${bad.size}: " + bad.take(60).joinToString { "${it.id}=${"%.1f".format(it.runMm)}" })
        assertTrue("the tip leaves its stroke on ${bad.size} of $strokes strokes: " + bad.take(8).joinToString { "${it.id} ${it.runMm} mm" }, bad.size <= MAX_OFF_SHARE * strokes)
    }

    companion object {
        const val MAX_MISS = 0.02
        const val MAX_SPILL = 0.02
        const val MAX_OFF_MM = 4.0
        const val MAX_OFF_SHARE = 0.065
    }
}
