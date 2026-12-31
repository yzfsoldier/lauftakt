package de.lauftakt.test

import de.lauftakt.test.history.RunParser
import de.lauftakt.test.place.PlaceClient
import de.lauftakt.test.place.PlaceStore
import de.lauftakt.test.place.RunName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlaceTest {
    @get:Rule val folder = TemporaryFolder()
    private val run = RunParser.parse(RunParserTest.sensorRun().lineSequence())!!
    private val indoor = RunParser.parse(RunParserTest.file(500, RunParserTest.START).lineSequence())!!
    private val zone = ZoneId.of("Europe/Berlin")

    private fun at(hour: Int, minute: Int = 0) =
        run.copy(startedAtMs = LocalDateTime.of(2026, 7, 1, hour, minute).atZone(zone).toInstant().toEpochMilli())

    @Test fun nameFollowsTimeOfDay() {
        val places = mapOf(PlaceStore.cell(run)!! to "Bottrop")
        assertEquals("Mittagslauf in Bottrop", RunName.of(at(12), places, zone))
        val names = listOf(4 to 59, 5 to 0, 9 to 59, 10 to 0, 12 to 0, 13 to 59, 14 to 0, 18 to 0, 21 to 59, 22 to 0, 0 to 0)
            .map { (h, m) -> RunName.of(at(h, m), emptyMap(), zone) }
        assertEquals(
            listOf("Nachtlauf", "Morgenlauf", "Morgenlauf", "Vormittagslauf", "Mittagslauf", "Mittagslauf", "Nachmittagslauf",
                "Abendlauf", "Abendlauf", "Nachtlauf", "Nachtlauf"), names,
        )
        assertFalse(" in " in RunName.of(run, mapOf(PlaceStore.cell(run)!! to ""), zone))
        assertFalse(" in " in RunName.of(indoor, places, zone))
    }

    @Test fun onlyRoundedStartIsSent() {
        val cell = PlaceStore.cell(run)!!
        assertTrue(cell, cell.matches(Regex("52\\.\\d\\d,13\\.\\d\\d")))
        assertTrue(PlaceClient.url(cell).contains("&lat=${cell.substringBefore(',')}&lon=${cell.substringAfter(',')}&zoom=10"))
        assertNull(PlaceStore.cell(indoor))
    }

    @Test fun answersAreRead() {
        assertEquals("Koblenz", PlaceClient.parse("""{"address":{"city":"Koblenz","state":"Rheinland-Pfalz"}}"""))
        assertEquals("Uelsen", PlaceClient.parse("""{"address":{"village":"Uelsen","municipality":"Samtgemeinde Uelsen"}}"""))
        assertEquals("", PlaceClient.parse("""{"address":{"country":"Deutschland"}}"""))
        assertEquals("", PlaceClient.parse("""{"error":"Unable to geocode"}"""))
        for (bad in listOf("<html>", "{}")) assertThrows(IOException::class.java) { PlaceClient.parse(bad) }
    }

    @Test fun placeIsFetchedOncePerAreaAndForgotten() {
        var calls = 0
        PlaceStore.load(folder.root)
        PlaceStore.update(folder.root, listOf(run), PlaceClient { throw IOException("offline") }, 0)
        assertTrue(PlaceStore.places.isEmpty())
        val client = PlaceClient { calls++; """{"address":{"town":"Musterstadt"}}""" }
        repeat(2) { PlaceStore.update(folder.root, listOf(run, at(8), indoor), client, 0) }
        assertEquals(1, calls)
        PlaceStore.load(folder.root)
        assertEquals(mapOf(PlaceStore.cell(run) to "Musterstadt"), PlaceStore.places)
        PlaceStore.prune(folder.root, listOf(run))
        assertEquals(1, PlaceStore.places.size)
        PlaceStore.prune(folder.root, listOf(indoor))
        PlaceStore.load(folder.root)
        assertTrue(PlaceStore.places.isEmpty())
        File(folder.root, "orte.json").writeText("kaputt")
        PlaceStore.load(folder.root)
        assertTrue(PlaceStore.places.isEmpty())
    }
}
