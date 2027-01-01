package de.lauftakt.shoes

import de.lauftakt.sync.SharedSetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ShoeBoxTest {
    private val red = Shoe("rot", "Pegasus 41", "43", 412_500)
    private val blue = Shoe("blau", "Novablast")
    private val box = ShoeBox().save(red, true, 1000).save(blue, false, 1100)

    @Test fun activeShoeCountsRunsFromThenOn() {
        assertEquals(red, box.active)
        assertEquals(listOf(red, blue), box.shoes)
        val later = box.save(blue, true, 5000)
        assertEquals(listOf(null, red, red, blue), listOf(999L, 1000L, 4999L, 5000L).map(later::of))
        assertEquals(mapOf("rot" to 417_500, "blau" to 3_000), later.distances(listOf(500L to 9_000, 2000L to 5_000, 6000L to 3_000)))
        // Ein später nachgeholter älterer Lauf zählt beim damaligen Schuh.
        assertEquals(418_500, later.distances(listOf(2000L to 5_000, 3000L to 1_000))["rot"])
        assertNull(later.save(blue, false, 7000).of(8000))
    }

    @Test fun editingKeepsTheActivation() {
        val edited = box.save(red.copy(size = "44"), true, 3000)
        assertEquals("44", edited.active!!.size)
        assertEquals(1, edited.entries.keys.count { it.startsWith("aktiv/") })
    }

    @Test fun runsCanBeAssignedByHand() {
        val changed = box.assign(500, "blau", 2000).assign(1500, null, 2000)
        assertEquals(blue, changed.of(500))
        assertNull(changed.of(1500))
        assertEquals(red, changed.assign(1500, "rot", 2001).of(1500))
    }

    @Test fun deletedShoesDisappear() {
        val gone = box.delete("rot", 2000)
        assertNull(gone.active)
        assertNull(gone.of(1500))
        assertEquals(mapOf("blau" to 0), gone.distances(listOf(1500L to 5_000)))
    }

    @Test fun laterChangeWinsInBothDirections() {
        val phone = box.save(red.copy(model = "Handy"), true, 2000).assign(1500, "blau", 2000)
        val web = box.save(red.copy(model = "Web"), true, 3000).save(blue, true, 2500)
        val both = phone.merge(web.entries)
        assertEquals(both.entries, web.merge(phone.entries).entries)
        assertEquals("Web", both["rot"]!!.model)
        assertEquals(blue, both.active)
        assertEquals(blue, both.of(1500))
        // Gelöschtes bleibt gelöscht.
        assertEquals(listOf(blue), box.delete("rot", 4000).merge(web.entries).shoes)
        // Auch wenn die Uhr eines Geräts vorging, zählt die nächste Änderung.
        assertEquals("neu", box.save(red, true, 99_000).save(red.copy(model = "neu"), true, 3000).merge(box.save(red, true, 99_000).entries)["rot"]!!.model)
    }

    @Test fun surviveJsonAndRejectNonsense() {
        assertEquals(box.entries, de.lauftakt.sync.SharedSetting.parse(box.toJson()))
        assertNull(de.lauftakt.sync.SharedSetting.parse("kein JSON"))
        val bad = mapOf("schuh/../x" to "{}", "schuh/a" to "{}", "schuh/b" to """{"modell":"x","startM":-1}""", "aktiv/x" to "rot", "lauf/5" to "", "anderes" to "x")
        assertTrue(ShoeBox().merge(bad.mapValues { SharedSetting(it.value, 5) }).entries.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { box.save(Shoe("a", " "), true, 1) }
    }

    @Test fun kilometersAreRead() {
        assertEquals(listOf(0, 412_000, 412_500, 412_530, 0), listOf("", "412", " 412,5 ", "412.53", "0").map(Shoe::parseKm))
        for (bad in listOf("abc", "-5", "1,234", "123456", "5 km")) assertNull(bad, Shoe.parseKm(bad))
    }
}
