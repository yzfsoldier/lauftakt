package de.lauftakt.test

import de.lauftakt.test.history.RunParser
import de.lauftakt.test.ui.Sky
import de.lauftakt.test.weather.Weather
import de.lauftakt.test.weather.WeatherClient
import de.lauftakt.test.weather.WeatherStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WeatherStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
    private val weather = Weather(9.6, 6.0, 72, 0.4, 61, 16.5, 36.4, 230)
    private val hour = run.startedAtMs / 1000 / 3600 * 3600

    private fun answer() = """{"hourly":{"time":[${hour - 3600},$hour,${hour + 3600}],
        "temperature_2m":[1,9.6,2],"apparent_temperature":[1,6.0,2],"relative_humidity_2m":[1,72,2],
        "precipitation":[1,0.4,2],"weather_code":[1,61,2],"wind_speed_10m":[1,16.5,2],"wind_gusts_10m":[1,36.4,2],"wind_direction_10m":[1,230,2]}}"""

    @Test fun weatherIsFetchedOnceStoredAndDeleted() {
        var calls = 0
        WeatherStore.load(folder.root)
        WeatherStore.update(folder.root, listOf(run), WeatherClient { throw IOException("offline") })
        assertTrue(WeatherStore.weather.isEmpty())
        val client = WeatherClient { calls++; answer() }
        repeat(2) { WeatherStore.update(folder.root, listOf(run), client) }
        assertEquals(1, calls)
        val stored = WeatherStore.weather.getValue(run.id)
        WeatherStore.load(folder.root)
        assertEquals(stored, WeatherStore.weather[run.id])
        WeatherStore.delete(folder.root, run.id)
        assertEquals(0, folder.root.list()!!.size)
    }

    @Test fun olderWeatherIsRenewedForDirection() {
        folder.newFile("wetter_${run.id}.json").writeText(weather.copy(windDirection = null).toJson())
        WeatherStore.load(folder.root)
        assertNull(WeatherStore.weather.getValue(run.id).windOrigin)
        WeatherStore.update(folder.root, listOf(run), WeatherClient { answer() })
        assertEquals("Südwest", WeatherStore.weather.getValue(run.id).windOrigin)
        WeatherStore.delete(folder.root, run.id)
        assertEquals(listOf("Nord", "Nord", "Ost"), listOf(350, 10, 90).map { weather.copy(windDirection = it).windOrigin })
    }

    @Test fun everyDescribedCodeHasAnIcon() {
        val known = (0..99).filter { weather.copy(code = it).description != "Unbekannt" }
        assertEquals(28, known.size)
        assertEquals(emptyList<Int>(), known.filter { Sky.of(it) == null })
        assertNull(Sky.of(10))
    }
}
