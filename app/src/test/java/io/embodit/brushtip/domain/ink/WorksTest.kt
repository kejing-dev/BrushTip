package io.embodit.brushtip.domain.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Works policy (design `performer.save`): the same character + school keeps the newest only, at most 20 sheets. */
class WorksTest {
    private val chars = "永山水心一二三十土王上下大小天人口日月木火石田目中".map { it.toString() }

    @Test
    fun theSameCharacterAndSchoolKeepsOnlyTheNewest() {
        var w = Works()
        val first = Works.newEntry("永", "yan", 1000)
        w = w.add(first).works
        w = w.add(Works.newEntry("永", "liu", 2000)).works
        w = w.add(Works.newEntry("山", "yan", 3000)).works
        assertEquals(3, w.size)
        val again = Works.newEntry("永", "yan", 4000)
        val change = w.add(again)
        assertEquals(listOf(first), change.removed)
        assertEquals(3, change.works.size)
        assertEquals(again, change.works.entries.first())
        assertEquals(again, change.works.find("永", "yan"))
        assertNull(change.works.find(first.id))
        assertEquals(listOf(4000L, 3000L, 2000L), change.works.entries.map { it.timestamp })
        assertNotEquals(first.fileName, again.fileName)
    }

    @Test
    fun atMostTwentyAndTheOldestGoes() {
        var w = Works()
        val removed = ArrayList<WorkEntry>()
        for ((i, ch) in chars.take(24).withIndex()) {
            val c = w.add(Works.newEntry(ch, "yan", 1000L + i))
            w = c.works
            removed += c.removed
        }
        assertEquals(Works.MAX, w.size)
        assertEquals(chars.take(4), removed.map { it.char })
        assertEquals(chars[23], w.entries.first().char)
        assertEquals(chars[4], w.entries.last().char)
        // a sheet saved with a clock that jumped back still stays: it is the one just written
        val late = Works.newEntry("字", "ou", 5L)
        val c = w.add(late)
        assertTrue(late in c.works.entries)
        assertEquals(Works.MAX, c.works.size)
        assertEquals(listOf(chars[4]), c.removed.map { it.char })
    }

    @Test
    fun removeDropsOneEntry() {
        val a = Works.newEntry("永", "yan", 1)
        val b = Works.newEntry("水", "zhao", 2)
        val w = Works().add(a).works.add(b).works
        val c = w.remove(a.id)
        assertEquals(listOf(a), c.removed)
        assertEquals(listOf(b), c.works.entries)
        assertTrue(w.remove("nope").removed.isEmpty())
    }

    @Test
    fun jsonRoundTrip() {
        var w = Works()
        for ((i, ch) in chars.take(7).withIndex()) w = w.add(Works.newEntry(ch, listOf("yan", "liu", "ou", "zhao")[i % 4], 1_763_000_000_000L + i * 60_000L)).works
        val text = w.toJson()
        val back = Works.fromJson(text)
        assertEquals(w.entries, back.entries)
        assertEquals(w, back)
        assertEquals(text, back.toJson())
        assertEquals("永", back.entries.last().char)
    }

    @Test
    fun aBrokenIndexReadsAsEmptyAndBadEntriesAreSkipped() {
        assertEquals(0, Works.fromJson(null).size)
        assertEquals(0, Works.fromJson("").size)
        assertEquals(0, Works.fromJson("{not json").size)
        val text = """{"v":1,"works":[
            {"id":"a","char":"永","school":"yan","at":5,"file":"a.png"},
            {"id":"b","char":"山","school":"yan","at":6,"file":"../../etc/passwd"},
            {"id":"","char":"水","school":"yan","at":7,"file":"c.png"},
            {"id":"d","char":"永","school":"yan","at":9,"file":"d.png"},
            42]}"""
        val w = Works.fromJson(text)
        assertEquals(listOf("d"), w.entries.map { it.id })
    }

    @Test
    fun idsAreSafeFileNames() {
        val e = Works.newEntry("永", "yan", 1_763_000_000_000L)
        assertTrue(e.fileName.endsWith(".png"))
        assertTrue(e.fileName, e.fileName.all { it.code < 128 })
        assertTrue(Works.safeFile(e.fileName))
        assertFalse(Works.safeFile("a/b.png"))
        assertFalse(Works.safeFile(".hidden"))
        assertTrue(Works.safeFile(Works.newEntry("𠀀", "../x", 3).fileName))
    }
}
