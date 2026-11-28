package io.embodit.brushtip.domain

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.2 content: the copybook sets, the stele sets' schools, readings and meanings, and the sets' string resources. */
class CopybooksTest {
    private fun file(rel: String): File = listOf(File("src/main/$rel"), File("app/src/main/$rel")).first { it.exists() }

    private val dict: CharDict by lazy {
        CharDict.parse(file("assets/dict/chars.json").readText(Charsets.UTF_8), file("assets/dict/lesson-gloss.json").readText(Charsets.UTF_8))
    }

    private val curated: Set<String> by lazy {
        org.json.JSONObject(file("assets/dict/lesson-gloss.json").readText(Charsets.UTF_8)).getJSONObject("chars").keys().asSequence().toSet()
    }

    /** `<string name="…">` names of both resource files of one language. */
    private fun stringNames(dir: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (name in listOf("strings.xml", "strings_copybooks.xml")) {
            val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file("res/$dir/$name"))
            val nodes = doc.getElementsByTagName("string")
            for (i in 0 until nodes.length) {
                val key = nodes.item(i).attributes.getNamedItem("name").nodeValue
                assertNull("$dir: $key defined twice", out.put(key, nodes.item(i).textContent))
            }
        }
        return out
    }

    @Test
    fun atLeastElevenSetsOfTenWithUniqueIds() {
        // v0.3: 11 sets (basics + 5 general + 5 steles); 三门记 left out (only a Meiji-era recut is public domain)
        assertTrue("${Lessons.SETS.size} sets", Lessons.SETS.size >= 11)
        assertEquals(Lessons.SETS.size, Lessons.SETS.map { it.id }.toSet().size)
        for (set in Lessons.SETS) assertTrue("${set.id}: ${set.items.size} items", set.items.size >= if (set.id == "basics") 14 else 10)
        assertEquals("basics", Lessons.SETS.first().id)
        assertEquals(listOf("basics", "count", "people", "nature", "daily", "door"), Lessons.SETS.map { it.id }.filter { it in setOf("basics", "count", "people", "nature", "daily", "door") })
        // item ids are unique across the sets, so next() and setOf() are unambiguous
        assertEquals(Lessons.ALL.size, Lessons.ALL.map { it.id }.toSet().size)
        for (item in Lessons.ALL) assertEquals(item, Item.parse(item.id))
    }

    @Test
    fun everyItemIsInTheGlyphLibrary() {
        for (set in Lessons.SETS) for (item in set.items) {
            val g = TestGlyphs.lib[item.ch]
            assertNotNull("${set.id} ${item.id}", g)
            item.strokeOf?.let { assertTrue("${item.id}: stroke $it of ${g!!.strokeCount}", it in 0 until g!!.strokeCount) }
            assertNotNull(Lessons.glyphFor(item, TestGlyphs.lib))
            assertEquals(set, Lessons.setOf(item))
        }
        assertTrue(Lessons.BASICS.items.all { it.isStroke })
        assertTrue(Lessons.SETS.drop(1).all { s -> s.items.none { it.isStroke } })
    }

    @Test
    fun nextWalksEverySetInOrder() {
        var item: Item? = Lessons.ALL.first()
        val seen = ArrayList<String>()
        while (item != null) {
            seen += item.id
            item = Lessons.next(item)
        }
        assertEquals(Lessons.ALL.map { it.id }, seen)
        assertNull(Lessons.next(Lessons.ALL.last()))
        assertNull(Lessons.next(Item.char("龘")))
    }

    @Test
    fun steleSetsHaveASchoolAndComeAfterTheGeneralSets() {
        val steles = Lessons.SETS.filter { it.school != null }
        assertEquals(setOf("duobao", "qinli", "xuanmi", "jiucheng", "danba"), steles.map { it.id }.toSet())
        assertEquals(steles, Lessons.STELES)
        assertEquals(steles, Lessons.SETS.takeLast(steles.size))
        val ids = School.ALL.map { it.id }.toSet()
        for (s in steles) {
            assertTrue("${s.id}: ${s.school}", s.school in ids)
            assertEquals(s.school, School.byId(s.school).id)
            for (item in s.items) assertTrue("${s.id} ${item.ch} not curated", item.ch in curated)
        }
        assertEquals(ids, steles.map { it.school }.toSet())
        assertEquals("yan", Lessons.byId("qinli")?.school)
        assertEquals("liu", Lessons.byId("xuanmi")?.school)
        assertEquals("ou", Lessons.byId("jiucheng")?.school)
        assertEquals("zhao", Lessons.byId("danba")?.school)
        assertNull(Lessons.byId("count")?.school)
    }

    @Test
    fun everySetCharacterHasPinyinAndBothMeanings() {
        val tones = Regex("[āáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜ]")
        for (item in Lessons.ALL) {
            val i = dict.info(item.ch)
            assertNotNull(item.id, i)
            i!!
            assertTrue("${item.ch} curated", item.ch in curated && i.curated)
            assertTrue("${item.ch} pinyin '${i.pinyin}'", i.pinyin.isNotEmpty() && i.pinyin == i.pinyin.lowercase() && (tones.containsMatchIn(i.pinyin) || item.ch in setOf("了", "的")))
            assertTrue("${item.ch} zh '${i.zh}'", !i.zh.isNullOrEmpty() && i.zh!!.length <= 8)
            assertTrue("${item.ch} en '${i.en}'", i.en.isNotEmpty() && i.en.length <= 24)
        }
        // nothing curated that no set uses
        assertEquals(Lessons.ALL.map { it.ch }.toSet(), curated)
    }

    @Test
    fun dictionaryCoversTheLibrary() {
        val lib = TestGlyphs.lib
        val withPinyin = lib.chars.count { !dict.info(it)?.pinyin.isNullOrEmpty() }
        assertTrue("$withPinyin of ${lib.size}", withPinyin >= lib.size * 0.99)
        val withGloss = lib.chars.count { !dict.info(it)?.en.isNullOrEmpty() }
        assertTrue("$withGloss of ${lib.size}", withGloss >= lib.size * 0.99)
        assertTrue(lib.chars.all { (dict.info(it)?.en?.length ?: 0) <= 40 })
        val raw = org.json.JSONObject(file("assets/dict/chars.json").readText(Charsets.UTF_8))
        assertTrue(raw.getString("_license").contains("Lesser General Public License"))
        assertTrue(raw.getString("_conversion").startsWith("Modified"))
        assertTrue(raw.getString("_source").contains("Make Me a Hanzi"))
        assertTrue(file("assets/dict/chars.json").length() < 400_000)
    }

    @Test
    fun labelFormats() {
        assertEquals("大 dà · 个头大", dict.label("大", true))
        assertEquals("大 dà · big", dict.label("大", false))
        // the reading follows the curated line, not the dictionary's first reading
        assertEquals("都 dū · 都城，都督", dict.label("都", true))
        // not a lesson character: pinyin + the dictionary's English gloss in both languages
        val cang = dict.info("藏")!!
        assertNull(cang.zh)
        assertEquals("藏 cáng · ${cang.en}", dict.label("藏", true))
        assertEquals(dict.label("藏", true), dict.label("藏", false))
        assertTrue(cang.en.isNotEmpty())
        // unknown: just the character
        assertEquals("龘", dict.label("龘", true))
        assertNull(dict.info("龘"))
        assertEquals("永", CharDict.EMPTY.label("永", false))
        val only = CharDict.parse(null, """{"chars":{"永":{"p":"yǒng","zh":"长久，永远","en":"forever"}}}""")
        assertEquals("永 yǒng · forever", only.label("永", false))
        assertEquals(1, only.size)
    }

    @Test
    fun basicStrokesHaveProperNames() {
        for (item in Lessons.BASICS.items) {
            assertTrue(item.id, !Lessons.basicStrokeName(item, true).isNullOrEmpty() && !Lessons.basicStrokeName(item, false).isNullOrEmpty())
        }
        assertEquals("横", Lessons.basicStrokeName(Lessons.BASICS.items[0], true))
        assertEquals("卧钩", Lessons.basicStrokeName(Item.stroke(14, "思", 6), true))
        assertEquals("slanted hook", Lessons.basicStrokeName(Item.stroke(13, "成", 3), false))
        assertEquals("竖弯钩", Lessons.basicStrokeName(Item.stroke(12, "也", 2), true))
        assertNull(Lessons.basicStrokeName(Item.char("永"), true))
    }

    @Test
    fun everySetHasItsStringsInBothLanguages() {
        for (dir in listOf("values", "values-zh")) {
            val names = stringNames(dir)
            for (set in Lessons.SETS) for (key in listOf("set_${set.id}", "set_${set.id}_slogan", "set_${set.id}_source")) {
                assertTrue("$dir: $key missing", !names[key].isNullOrBlank())
            }
            for (sc in School.ALL) assertTrue("$dir: school_${sc.id}_stele_note", !names["school_${sc.id}_stele_note"].isNullOrBlank())
            assertTrue(!names["about_dict"].isNullOrBlank() && names.getValue("about_dict").contains("Lesser General Public License"))
            // the stele sets say what is and is not shipped
            for (set in Lessons.STELES) assertTrue("$dir ${set.id}", names.getValue("set_${set.id}_source").contains("Make Me a Hanzi"))
        }
        // an unescaped apostrophe breaks aapt
        for (dir in listOf("values", "values-zh")) {
            val text = file("res/$dir/strings_copybooks.xml").readText(Charsets.UTF_8)
            assertTrue(dir, !Regex("(?<!\\\\)'").containsMatchIn(text.substringAfter("<resources>")))
        }
        assertEquals(stringNames("values").keys.filter { it.startsWith("set_") || it.startsWith("about_") }.toSet(), stringNames("values-zh").keys.filter { it.startsWith("set_") || it.startsWith("about_") }.toSet())
    }

    @Test
    fun licenceTextsShip() {
        assertTrue(file("assets/licenses/MAKEMEAHANZI-COPYING.txt").readText().contains("GNU\nLesser General Public License"))
        assertTrue(file("assets/licenses/MAKEMEAHANZI-LGPL.txt").readText().contains("GNU LESSER GENERAL PUBLIC LICENSE"))
        assertTrue(file("assets/licenses/GPL-3.0.txt").readText().contains("GNU GENERAL PUBLIC LICENSE"))
    }
}
