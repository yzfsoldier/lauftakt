package de.lauftakt

import de.lauftakt.history.RunFilter
import de.lauftakt.history.RunFilter.Length
import de.lauftakt.history.RunParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class RunFilterTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun run(meters: Int, start: String) = RunParser.parse(RunSamples.file(meters, Instant.parse(start).toEpochMilli()).lineSequence())!!
    // In Berlin schon der 1. Januar.
    private val newYear = run(900, "2026-12-31T23:30:00Z")
    private fun RunFilter.finds() = matches(newYear, "Nachtlauf in Köln", "Leichter Regen", "Beine schwer, trotzdem schön", zone)

    @Test fun everyWordMustOccurSomewhere() {
        for (text in listOf("", "  ", "köln", "KÖLN januar", "regen beine", "2027", "1. jan", "00:30", "schön")) assertTrue(text, RunFilter(text).finds())
        for (text in listOf("berlin", "köln dezember", "2026", "sonne")) assertFalse(text, RunFilter(text).finds())
        assertFalse(RunFilter("regen").matches(newYear, "Nachtlauf", null, null, zone))
    }

    @Test fun yearFollowsTheTimeZone() {
        assertTrue(RunFilter(year = 2027).finds())
        assertFalse(RunFilter(year = 2026).finds())
        assertEquals(2026, RunFilter.year(newYear, ZoneId.of("UTC")))
    }

    @Test fun lengthsCoverEverythingOnce() {
        for ((meters, expected) in listOf(900 to Length.SHORT, 4960 to Length.MEDIUM, 9950 to Length.LONG, 21_100 to Length.HALF_MARATHON)) {
            val run = run(meters, "2026-12-30T10:00:00Z")
            assertEquals("$meters", listOf(expected), Length.entries.filter { RunFilter(length = it).matches(run, "", null, null, zone) })
        }
        for ((a, b) in Length.entries.zipWithNext()) assertEquals(a.to, b.from)
    }

    @Test fun activeOnlyWithSelection() {
        assertFalse(RunFilter("  ").active)
        assertTrue(RunFilter("a").active && RunFilter(year = 2026).active && RunFilter(length = Length.SHORT).active)
    }
}
