package de.lauftakt.test

import de.lauftakt.test.history.RunParser
import de.lauftakt.test.report.ReportRequest
import de.lauftakt.test.ui.Sky
import de.lauftakt.test.weather.Daylight
import de.lauftakt.test.weather.Headwind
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
    private val weather = Weather(9.6, 6.0, 72, 0.4, 61, 16.5, 36.4, 230)
    private val hour = run.startedAtMs / 1000 / 3600 * 3600

    private fun answer() = """{"hourly":{"time":[${hour - 3600},$hour,${hour + 3600}],
        "temperature_2m":[1,9.6,2],"apparent_temperature":[1,6.0,2],"relative_humidity_2m":[1,72,2],
        "precipitation":[1,0.4,2],"weather_code":[1,61,2],"wind_speed_10m":[1,16.5,2],"wind_gusts_10m":[1,36.4,2],"wind_direction_10m":[1,230,2]}}"""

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

    /** 600 m nach Norden, dann 600 m zurück nach Süden. */
    private val outAndBack = RunParser.parse((listOf(RunParserTest.HEADER) + (0..400).map { s ->
        val north = (if (s <= 200) s else 400 - s) * 3 / 111_320.0
        val extras = String.format(java.util.Locale.ROOT, "%d,,,,%.6f,13.4,4,,,", s * 1000, 52.5 + north)
        RunParserTest.row(s, 3.0, s * 3, extras = extras)
    }).asSequence())!!

    @Test fun headwindFollowsRoute() {
        val north = Headwind.of(outAndBack, weather.copy(wind = 20.0, windDirection = 0))!!
        assertEquals(12, north.alongKmh.size)
        assertEquals(listOf(20, 20), north.alongKmh.slice(1..2))
        assertEquals(listOf(-20, -20), north.alongKmh.slice(8..9))
        assertEquals(0.5f, north.against, 0.01f)
        assertEquals(0.5f, north.behind, 0.01f)
        val west = Headwind.of(outAndBack, weather.copy(wind = 20.0, windDirection = 270))!!
        assertTrue(west.alongKmh.all { it == 0 })
        assertEquals(0f, west.against + west.behind, 0f)
        assertNull(Headwind.of(outAndBack, weather.copy(wind = 5.0, windDirection = 0)))
        assertNull(Headwind.of(outAndBack, weather.copy(windDirection = null)))
        val course = JSONObject(ReportRequest.data(outAndBack, null, "", mapOf(outAndBack.id to weather.copy(wind = 20.0, windDirection = 0))))
            .getJSONArray("verlauf")
        assertTrue(course.getString(0).endsWith(";gegenwind_kmh;ansage"))
        assertTrue(course.getString(3).endsWith(";20;"))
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

    /** Auf- und Untergang in Berlin: 21.6. 4:43 und 21:33, 21.12. 8:15 und 15:54 Ortszeit. */
    @Test fun daylightFollowsSeason() {
        fun day(time: String) = Daylight.elevation(52.52, 13.40, Instant.parse(time).toEpochMilli()) > -0.83
        assertEquals(listOf(false, true), listOf("2026-06-21T02:33:00Z", "2026-06-21T02:53:00Z").map(::day))
        assertEquals(listOf(true, false), listOf("2026-06-21T19:23:00Z", "2026-06-21T19:43:00Z").map(::day))
        assertEquals(listOf(false, true), listOf("2026-12-21T07:05:00Z", "2026-12-21T07:25:00Z").map(::day))
        assertEquals(listOf(true, false), listOf("2026-12-21T14:44:00Z", "2026-12-21T15:04:00Z").map(::day))
    }

    @Test fun everyDescribedCodeHasAnIcon() {
        val known = (0..99).filter { weather.copy(code = it).description != "Unbekannt" }
        assertEquals(28, known.size)
        assertEquals(emptyList<Int>(), known.filter { Sky.of(it) == null })
        assertNull(Sky.of(10))
    }

    @Test fun reportReceivesWeather() {
        val o = JSONObject(ReportRequest.data(run, null, "", mapOf(run.id to weather))).getJSONObject("aktueller_lauf")
        assertTrue(
            o.getString("wetter"),
            o.getString("wetter").startsWith(
                "Leichter Regen, 10 °C, gefühlt 6 °C, 0,4 mm Niederschlag pro Stunde, " +
                    "Wind 17 km/h aus Südwest, Böen 36 km/h, Luftfeuchtigkeit 72 %, Gegenwind auf etwa ",
            ),
        )
        assertFalse(JSONObject(ReportRequest.data(run, null, "")).getJSONObject("aktueller_lauf").has("wetter"))
    }
}
