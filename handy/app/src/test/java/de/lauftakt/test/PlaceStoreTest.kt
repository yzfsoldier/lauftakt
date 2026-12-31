package de.lauftakt.test

import de.lauftakt.test.history.RunParser
import de.lauftakt.test.place.PlaceClient
import de.lauftakt.test.place.PlaceStore
import org.junit.Assert.assertEquals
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
class PlaceStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
    private val indoor = RunParser.parse(RunSamples.file(500, RunSamples.START).lineSequence())!!
    private val zone = ZoneId.of("Europe/Berlin")

    private fun at(hour: Int, minute: Int = 0) =
        run.copy(startedAtMs = LocalDateTime.of(2026, 7, 1, hour, minute).atZone(zone).toInstant().toEpochMilli())

    @Test fun placeIsFetchedOncePerAreaAndForgotten() {
        var calls = 0
        PlaceStore.load(folder.root)
        PlaceStore.update(folder.root, listOf(run), PlaceClient { throw IOException("offline") }, 0)
        assertTrue(PlaceStore.places.isEmpty())
        val client = PlaceClient { calls++; """{"address":{"town":"Musterstadt"}}""" }
        repeat(2) { PlaceStore.update(folder.root, listOf(run, at(8), indoor), client, 0) }
        assertEquals(1, calls)
        PlaceStore.load(folder.root)
        assertEquals(mapOf(PlaceClient.cell(run) to "Musterstadt"), PlaceStore.places)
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
