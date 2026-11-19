package io.embodit.brushtip.domain

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** The sample's glyphs (outline SVG paths + medians per school) and the golden timelines made from them. */
object PerfFixtures {
    private fun res(name: String): String =
        listOf(File("src/test/resources/performer/$name"), File("app/src/test/resources/performer/$name")).first { it.exists() }.readText(Charsets.UTF_8)

    val glyphs: JSONObject by lazy { JSONObject(res("ib-glyphs.json")) }
    val golden: JSONObject by lazy { JSONObject(res("golden-timeline.json")) }

    /** Builds "<school>:<char>" exactly the way the sample page does: performer.js TABLE rows on the SVG outlines. */
    fun build(key: String): Timeline {
        val (school, ch) = key.split(":")
        val g = glyphs.getJSONObject(school).getJSONObject(ch)
        val paths = g.getJSONArray("strokes").let { a -> List(a.length()) { a.getString(it) } }
        val medians = g.getJSONArray("medians").let { a ->
            List(a.length()) { i -> a.getJSONArray(i).let { m -> List(m.length()) { j -> m.getJSONArray(j).let { doubleArrayOf(it.getDouble(0), it.getDouble(1)) } } } }
        }
        return Performer.build(Performer.fromSvg(paths, medians, Performer.tableSpecs(ch, paths.size)), ch, school)
    }
}

/**
 * Design `performer.golden`: the Kotlin port against design/golden-timeline.json (5 characters x 4 schools, made by
 * performer.js at 1x, dt = 1/120 s). The design asks for the same segment sequence, starts / ends within 5 % and p
 * within 0.05; the port is exact, so the checks here are much tighter: frame counts are equal and every time is
 * within one frame.
 */
class PerformerGoldenTest {
    private val chars: JSONObject = PerfFixtures.golden.getJSONObject("chars")
    private val keys: List<String> = chars.keys().asSequence().toList()

    /** Golden times are rounded to 1 ms: half a frame of slack covers the rounding. */
    private val tTol = Performer.DT * 0.5 + 0.0006

    private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

    @Test
    fun allTwentyKeysAreThere() {
        assertEquals(20, keys.size)
        for (school in listOf("yan", "liu", "ou", "zhao")) for (ch in listOf("一", "永", "山", "水", "心")) assertTrue("$school:$ch", "$school:$ch" in keys)
    }

    @Test
    fun timelinesMatchTheGolden() {
        val wrong = ArrayList<String>()
        fun near(what: String, got: Double, want: Double, tol: Double) {
            if (abs(got - want) > tol) wrong += "$what: got $got want $want (+-$tol)"
        }
        for (key in keys) {
            val g = chars.getJSONObject(key)
            val tl = PerfFixtures.build(key)
            // exact frame counts: the golden's duration is frames / 120 rounded to 1 ms
            if (tl.size != (g.getDouble("duration") * 120).roundToInt()) wrong += "$key frames: got ${tl.size} want ${g.getDouble("duration") * 120}"
            near("$key duration", tl.duration, g.getDouble("duration"), tTol)
            near("$key sealFrom", tl.sealFrom * tl.dt, g.getDouble("sealFrom"), tTol)
            val gs = g.getJSONArray("strokes").objects()
            if (gs.size != tl.strokes.size) {
                wrong += "$key strokes: got ${tl.strokes.size} want ${gs.size}"
                continue
            }
            for ((i, w) in gs.withIndex()) {
                val s = tl.strokes[i]
                val id = "$key #$i"
                if (s.index != w.getInt("i") || s.zh != w.getString("name") || s.en != w.getString("en")) wrong += "$id name: got ${s.zh} / ${s.en}"
                if (s.start.id != w.getString("start") || s.end.id != w.getString("end")) wrong += "$id start / end: got ${s.start.id} / ${s.end.id} want ${w.getString("start")} / ${w.getString("end")}"
                near("$id lengthMm", s.lengthMm, w.getDouble("lengthMm"), 0.26)
                if (s.corners != w.getInt("corners")) wrong += "$id corners: got ${s.corners} want ${w.getInt("corners")}"
                if (s.hook != w.getBoolean("hook")) wrong += "$id hook: got ${s.hook}"
                near("$id t0", tl.t[s.from].toDouble(), w.getDouble("t0"), tTol)
                near("$id t1", tl.t[s.to].toDouble(), w.getDouble("t1"), tTol)
                near("$id pMin", s.pMin, w.getDouble("pMin"), 0.001)
                near("$id pMax", s.pMax, w.getDouble("pMax"), 0.001)
                val wr = w.getJSONArray("segments").objects()
                val got = s.segments.joinToString(",") { it.seg.id }
                val want = wr.joinToString(",") { it.getString("seg") }
                if (got != want) {
                    wrong += "$id segments: got $got want $want"
                    continue
                }
                for ((j, r) in wr.withIndex()) {
                    near("$id ${r.getString("seg")}[$j] t0", s.segments[j].t0, r.getDouble("t0"), tTol)
                    near("$id ${r.getString("seg")}[$j] t1", s.segments[j].t1, r.getDouble("t1"), tTol)
                }
            }
        }
        assertTrue(wrong.size.toString() + " mismatches:\n" + wrong.take(60).joinToString("\n"), wrong.isEmpty())
    }

    /** The design's own tolerances (5 % with a floor of two frames, p +-0.05), stated separately so a future change of the rules still has a readable bar. */
    @Test
    fun designTolerancesHold() {
        for (key in keys) {
            val g = chars.getJSONObject(key)
            val tl = PerfFixtures.build(key)
            fun rel(what: String, got: Double, want: Double) = assertTrue("$key $what: got $got want $want", abs(got - want) <= max(0.05 * abs(want), 2 * Performer.DT))
            rel("duration", tl.duration, g.getDouble("duration"))
            rel("sealFrom", tl.sealFrom * tl.dt, g.getDouble("sealFrom"))
            for ((i, w) in g.getJSONArray("strokes").objects().withIndex()) {
                val s = tl.strokes[i]
                assertEquals("$key #$i segments", w.getJSONArray("segments").objects().map { it.getString("seg") }, s.segments.map { it.seg.id })
                rel("#$i t0", tl.t[s.from].toDouble(), w.getDouble("t0"))
                rel("#$i t1", tl.t[s.to].toDouble(), w.getDouble("t1"))
                for ((j, r) in w.getJSONArray("segments").objects().withIndex()) {
                    rel("#$i seg $j t0", s.segments[j].t0, r.getDouble("t0"))
                    rel("#$i seg $j t1", s.segments[j].t1, r.getDouble("t1"))
                }
                assertEquals("$key #$i pMin", w.getDouble("pMin"), s.pMin, 0.05)
                assertEquals("$key #$i pMax", w.getDouble("pMax"), s.pMax, 0.05)
                assertEquals("$key #$i vMax", w.getDouble("vMax"), s.vMax, max(1.0, 0.05 * w.getDouble("vMax")))
                assertEquals("$key #$i length", w.getDouble("lengthMm"), s.lengthMm, 1.0)
            }
        }
    }

    /** 永 in 颜: every 4th frame of the golden ([t, x, z, h, p, lean, seg, stroke]). */
    @Test
    fun sampledFramesMatch() {
        assertEquals(listOf("t", "x", "z", "h", "p", "lean", "seg", "stroke"), PerfFixtures.golden.getJSONArray("frames4Columns").let { a -> List(a.length()) { a.getString(it) } })
        var checked = 0
        for (key in keys) {
            val rows = chars.getJSONObject(key).optJSONArray("frames4") ?: continue
            val tl = PerfFixtures.build(key)
            assertEquals("$key sampled rows", (tl.size + 3) / 4, rows.length())
            for (r in 0 until rows.length()) {
                val row = rows.getJSONArray(r)
                val i = r * 4
                val id = "$key frame $i"
                assertEquals("$id t", row.getDouble(0), tl.t[i].toDouble(), 0.001)
                assertEquals("$id x", row.getDouble(1), tl.x[i].toDouble(), 0.011)
                assertEquals("$id z", row.getDouble(2), tl.z[i].toDouble(), 0.011)
                assertEquals("$id h", row.getDouble(3), tl.h[i].toDouble(), 0.011)
                assertEquals("$id p", row.getDouble(4), tl.p[i].toDouble(), 0.0011)
                assertEquals("$id lean", row.getDouble(5), tl.lean[i].toDouble(), 0.11)
                assertEquals("$id seg", row.getString(6), tl.segAt(i).id)
                assertEquals("$id stroke", row.getInt(7), tl.stroke[i])
                checked++
            }
        }
        assertTrue("the golden carries sampled frames for at least one key", checked > 500)
    }

    /** Design `performer.unitTests`: corners and hooks of the sample characters. */
    @Test
    fun cornersAndHooks() {
        for (school in listOf("yan", "liu", "ou", "zhao")) {
            val yong = PerfFixtures.build("$school:永")
            val gy = chars.getJSONObject("$school:永").getJSONArray("strokes")
            for (i in yong.strokes.indices) {
                assertEquals("$school 永 #$i corners", gy.getJSONObject(i).getInt("corners"), yong.strokes[i].corners)
                assertEquals("$school 永 #$i hook", gy.getJSONObject(i).getBoolean("hook"), yong.strokes[i].hook)
            }
        }
        val yong = PerfFixtures.build("yan:永")
        assertEquals(2, yong.strokes[1].corners)
        assertTrue(yong.strokes[1].hook)
        assertEquals(1, yong.strokes[2].corners)
        val shui = PerfFixtures.build("yan:水")
        assertTrue(shui.strokes[0].hook)
        assertTrue(PerfFixtures.build("yan:心").strokes[1].hook)
        assertEquals(1, PerfFixtures.build("yan:山").strokes[1].corners)
    }

    /** Design `performer.unitTests`: 永 in 颜 at 1x writes for 10..14 s and lasts 16..20 s in all. */
    @Test
    fun yongYanTiming() {
        val tl = PerfFixtures.build("yan:永")
        val writing = (tl.strokes.last().to - tl.strokes.first().contactFrom) * tl.dt
        assertTrue("writing $writing s", writing in 10.0..14.0)
        assertTrue("whole ${tl.duration} s", tl.duration in 16.0..20.0)
    }

    /** Design `performer.unitTests`: contact p in 0.04..1.1, neighbouring contact samples at most 3 mm apart. */
    @Test
    fun contactFramesAreContinuous() {
        for (key in keys) {
            val tl = PerfFixtures.build(key)
            for (s in tl.strokes) {
                for (i in s.from + 1..s.to) {
                    if (tl.h[i] > 0f || tl.h[i - 1] > 0f || tl.segAt(i) == PerfSeg.AIR) continue
                    assertTrue("$key #${s.index} p ${tl.p[i]}", tl.p[i] in 0.04f..1.1f)
                    val d = kotlin.math.hypot((tl.x[i] - tl.x[i - 1]).toDouble(), (tl.z[i] - tl.z[i - 1]).toDouble())
                    assertTrue("$key #${s.index} frame $i moved $d mm", d <= 3.0)
                }
            }
        }
    }
}
