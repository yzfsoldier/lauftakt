package de.lauftakt.test

import de.lauftakt.test.history.RunParser
import de.lauftakt.test.report.ReportRequest
import de.lauftakt.test.weather.Weather
import de.lauftakt.test.weather.WeatherClient
import de.lauftakt.test.weather.WeatherStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Duration
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WeatherTest {
    @get:Rule val folder = TemporaryFolder()
    private val run = RunParser.parse(RunParserTest.sensorRun().lineSequence())!!
    private val weather = Weather(9.6, 6.0, 72, 0.4, 61, 16.5, 36.4)
    private val hour = run.startedAtMs / 1000 / 3600 * 3600

    private fun answer() = """{"hourly":{"time":[${hour - 3600},$hour,${hour + 3600}],
        "temperature_2m":[1,9.6,2],"apparent_temperature":[1,6.0,2],"relative_humidity_2m":[1,72,2],
        "precipitation":[1,0.4,2],"weather_code":[1,61,2],"wind_speed_10m":[1,16.5,2],"wind_gusts_10m":[1,36.4,2]}}"""

    @Test fun requestHoldsOnlyRoundedPosition() {
        val url = WeatherClient.url(run, Instant.ofEpochMilli(run.startedAtMs))!!
        assertTrue(url, url.startsWith("https://api.open-meteo.com/v1/forecast?latitude=52.5&longitude=13.4&elevation=50&"))
        assertTrue(url.contains("start_date=2026-12-30&end_date=2026-12-30"))
        val later = Instant.ofEpochMilli(run.startedAtMs).plus(Duration.ofDays(100))
        assertTrue(WeatherClient.url(run, later)!!.startsWith("https://archive-api.open-meteo.com/v1/archive?"))
        assertNull(WeatherClient.url(RunParser.parse(RunParserTest.file(500, RunParserTest.START).lineSequence())!!, later))
    }

    @Test fun nearestHourIsUsed() {
        assertEquals(weather, WeatherClient.parse(answer(), hour + 1500))
        assertEquals(2.0, WeatherClient.parse(answer(), hour + 2000)!!.temperature, 0.0)
        assertNull(WeatherClient.parse(answer().replace("9.6", "null"), hour))
        assertNull(WeatherClient.parse("kein JSON", hour))
    }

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

    @Test fun reportReceivesWeather() {
        val o = JSONObject(ReportRequest.data(run, null, "", mapOf(run.id to weather))).getJSONObject("aktueller_lauf")
        assertEquals(
            "Leichter Regen, 10 °C, gefühlt 6 °C, 0,4 mm Niederschlag pro Stunde, Wind 17 km/h, Böen 36 km/h, Luftfeuchtigkeit 72 %",
            o.getString("wetter"),
        )
        assertFalse(JSONObject(ReportRequest.data(run, null, "")).getJSONObject("aktueller_lauf").has("wetter"))
    }
}
