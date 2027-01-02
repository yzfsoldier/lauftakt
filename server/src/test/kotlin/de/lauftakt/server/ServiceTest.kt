package de.lauftakt.server

import de.lauftakt.RunSamples
import de.lauftakt.history.RunParser
import de.lauftakt.place.PlaceClient
import de.lauftakt.rating.Feeling
import de.lauftakt.rating.RunRating
import de.lauftakt.report.ReportException
import de.lauftakt.report.RunReport
import de.lauftakt.sync.ServerClient
import de.lauftakt.sync.ServerException
import de.lauftakt.sync.SharedSetting
import de.lauftakt.weather.WeatherClient
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Wetter, Orte, Berichte und Trainingseinstellungen, über Browser und App. */
class ServiceTest {
    @get:Rule val folder = TemporaryFolder()
    private var now = Instant.parse("2026-12-31T12:00:00Z")
    private val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId) = this
        override fun instant() = now
    }
    private val data by lazy { folder.root.toPath().resolve("data") }
    private val db by lazy { Database(data) }
    private val accounts by lazy { Accounts(db, clock) }
    private val store by lazy { RunStore(db, data, clock) }
    private val port = ServerSocket(0).use { it.localPort }
    private val url = "http://localhost:$port"
    private lateinit var anna: User
    private lateinit var bert: User

    private val csv = RunSamples.sensorRun()
    private val run = RunParser.parse(csv.lineSequence())!!
    private val hour = run.startedAtMs / 1000 / 3600 * 3600
    private val weatherCalls = mutableListOf<String>()
    private val placeCalls = mutableListOf<String>()
    private var offline = false
    private var weatherAnswer = """{"hourly":{"time":[$hour],"temperature_2m":[9.6],"apparent_temperature":[6.0],"relative_humidity_2m":[72],
        "precipitation":[0.4],"weather_code":[61],"wind_speed_10m":[16.5],"wind_gusts_10m":[36.4],"wind_direction_10m":[230]}}"""
    private val surroundings by lazy {
        Surroundings(
            store, WeatherClient { weatherCalls += it; if (offline) throw IOException("offline"); weatherAnswer },
            PlaceClient { placeCalls += it; if (offline) throw IOException("offline"); """{"address":{"town":"Musterstadt"}}""" }, clock, pauseMs = 0,
        )
    }

    private val asked = mutableListOf<String>()
    private var answer: () -> RunReport = { report("Ruhiger Lauf") }
    private val reports by lazy { Reports(store, surroundings) { asked += it; answer() } }
    private val server by lazy {
        embeddedServer(Netty, port = port, host = "localhost") {
            lauftakt(Config(url, data, null, map = MapSource.openStreetMap()), accounts, Administration(db, clock), Recovery(db, clock), store, "code", clock, surroundings, reports)
        }
    }

    private fun report(summary: String) = RunReport(summary, listOf(RunReport.Point("Puls", "Er **blieb** gleich.")), emptyList(), "test", emptyList())

    @Before fun start() {
        anna = accounts.createUser("anna", "nur zum testen", "Europe/Berlin", Role.USER)
        bert = accounts.createUser("bert", "nur zum testen", "Europe/Berlin", Role.ADMIN)
        server.start()
    }

    @After fun stop() {
        server.stop(0, 0)
        db.close()
    }

    private fun app(user: User = anna): ServerClient {
        val (token, _) = accounts.startAppSession(accounts.session(accounts.startSession(user, "Firefox"))!!.id, "App")!!
        return ServerClient(url, token)
    }

    private val web = HttpClient.newHttpClient()
    private fun browser(user: User?, path: String, body: String? = null): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI(url + path)).header("Content-Type", "application/json").header("Origin", url)
        user?.let { request.header("Cookie", "lauftakt=${accounts.startSession(it, "Firefox")}") }
        if (body != null) request.POST(HttpRequest.BodyPublishers.ofString(body))
        return web.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun state(user: User = anna) = Json.decodeFromString<ReportState>(browser(user, "/api/runs/${run.id}/report").body())
    private fun finished(): ReportState {
        repeat(500) { state().let { if (!it.working) return it }; Thread.sleep(10) }
        throw AssertionError("Bericht wird nicht fertig")
    }
    private fun problem(action: () -> Unit) = assertThrows(ServerException::class.java) { action() }.problem

    @Test fun weatherAndPlaceAreFetchedOnce() {
        store.upload(anna.id, csv.byteInputStream())
        store.upload(bert.id, csv.byteInputStream())
        store.upload(anna.id, RunSamples.file(900, 1_000_000).byteInputStream())
        offline = true
        surroundings.update()
        assertNull(store.find(anna.id, run.id)!!.weather)
        offline = false
        weatherCalls.clear(); placeCalls.clear()
        repeat(2) { surroundings.update() }
        assertEquals("je Lauf eine, ohne GPS keine", 2, weatherCalls.size)
        assertEquals("für beide Nutzer zusammen", 1, placeCalls.size)
        val row = Json.decodeFromString<List<RunRow>>(browser(anna, "/api/runs").body()).first()
        assertEquals("Nachmittagslauf in Musterstadt", row.name)
        assertEquals(WeatherBadge(9.6, "Leichter Regen", "rain", true), row.weather)
        val answer = Json.decodeFromString<RunAnswer>(browser(anna, "/api/runs/${run.id}").body())
        assertEquals("Südwest", answer.weather!!.windOrigin)
        assertEquals(row.name, answer.name)
        val state = app().state()
        assertEquals(mapOf(PlaceClient.cell(run) to "Musterstadt"), state.places)
        assertEquals(store.find(anna.id, run.id)!!.weather!!.toJson(), state.runs.getValue(run.id).weather)
    }

    @Test fun unknownWeatherIsNotAskedForAllTheTime() {
        store.upload(anna.id, csv.byteInputStream())
        weatherAnswer = "{}"
        repeat(3) { surroundings.update() }
        assertEquals(1, weatherCalls.size)
        now += Duration.ofHours(13)
        surroundings.update()
        assertEquals(2, weatherCalls.size)
    }

    @Test fun forgottenPlacesAndOldSummaries() {
        store.upload(anna.id, csv.byteInputStream())
        db.transaction { update("UPDATE runs SET summary = json_remove(summary, '$.cell', '$.day'), summary_version = 2") }
        assertNull(store.list(anna.id).single().summary.cell)
        store.refresh()
        assertEquals(PlaceClient.cell(run), store.list(anna.id).single().summary.cell)
        surroundings.update()
        store.purgeOld()
        assertEquals(1, store.places(anna.id).size)
        store.delete(anna.id, run.id)
        store.purge(anna.id, run.id)
        store.purgeOld()
        assertEquals(0, db.transaction { query("SELECT count(*) FROM places") { it.getInt(1) } }.single())
    }

    @Test fun reportIsCreatedInTheBackground() {
        store.upload(anna.id, RunSamples.file(1500, 1_000_000).byteInputStream())
        store.upload(anna.id, csv.byteInputStream())
        store.rate(anna.id, run.id, RunRating(7, note = "windig").toJson())
        store.saveTraining(anna.id, mapOf("goal" to SharedSetting("5 km in 25 Minuten", 5)))
        assertEquals(ReportState(true, null, false, null), state())
        val wait = CountDownLatch(1)
        answer = { wait.await(10, TimeUnit.SECONDS); report("Fertig") }
        repeat(2) { assertEquals(204, browser(anna, "/api/runs/${run.id}/report", "{}").statusCode()) }
        assertTrue(state().working)
        assertEquals("je Nutzer nur einer", 409, browser(anna, "/api/runs/1000000/report", "{}").statusCode())
        wait.countDown()
        assertEquals("Fertig", finished().report!!.summary)
        for (part in listOf("5 km in 25 Minuten", "windig", "Leichter Regen", "1,50 km")) assertTrue(part, part in asked.single())
        assertFalse("keine Position", "${run.points.first { it.latitude != null }.latitude}".take(6) in asked.single())

        answer = { throw ReportException("Das Modell schläft.") }
        browser(anna, "/api/runs/${run.id}/report", "{}")
        assertEquals("Das Modell schläft.", finished().error)
        assertEquals("der alte bleibt", "Fertig", state().report!!.summary)
        answer = { report("Neu") }
        browser(anna, "/api/runs/${run.id}/report", "{}")
        assertEquals("Neu" to null, finished().let { it.report!!.summary to it.error })
    }

    @Test fun newerReportWins() {
        val client = app()
        client.upload(csv.toByteArray())
        client.sendReport(run.id, report("Vom Handy").toJson(), 5_000)
        assertEquals(5_000, client.state().runs.getValue(run.id).reportAt)
        client.sendReport(run.id, report("Älter").toJson(), 4_000)
        assertEquals("Vom Handy", state().report!!.summary)
        // Die Uhr des Handys geht vor, ein danach hier erstellter Bericht zählt trotzdem als neuer.
        val ahead = clock.millis() + 3_600_000
        client.sendReport(run.id, report("Aus der Zukunft").toJson(), ahead)
        client.startReport(run.id)
        finished()
        val made = client.report(run.id)
        assertEquals("Ruhiger Lauf", RunReport.fromJson(made.report!!)!!.summary)
        assertTrue(made.at > ahead && !made.working && made.error == null)
        assertEquals(ServerException.Problem.REJECTED, problem { client.sendReport(run.id, "Unsinn", 9_000) })
        assertEquals(ServerException.Problem.REJECTED, problem { client.sendReport(run.id, report("x").toJson(), 0) })
        client.delete(run.id)
        store.restore(anna.id, run.id)
        assertNotNull("übersteht den Papierkorb", client.report(run.id).report)
    }

    @Test fun ratingInTheBrowser() {
        store.upload(anna.id, csv.byteInputStream())
        fun rate(body: String, user: User? = anna) = browser(user, "/api/runs/${run.id}/rating", body).statusCode()
        assertEquals(204, rate("""{"effort":7,"feeling":4,"note":" Beine schwer "}"""))
        assertEquals(RunRating(7, Feeling.GOOD, "Beine schwer"), store.load(anna.id, run.id)!!.second)
        assertEquals("die App erfährt den Zeitpunkt", clock.millis(), app().state().runs.getValue(run.id).ratingAt)
        for (bad in listOf("""{"effort":11}""", """{"effort":0}""", """{"feeling":6}""", """{"note":"${"x".repeat(1001)}"}""")) assertEquals(bad.take(20), 422, rate(bad))
        assertEquals(204, rate("{}"))
        assertNull(store.load(anna.id, run.id)!!.second)
    }

    @Test fun laterSettingWins() {
        val client = app()
        assertEquals(emptyMap<String, SharedSetting>(), client.state().settings)
        client.sendSettings(mapOf("pace" to SharedSetting("330", 5_000), "goal" to SharedSetting("Durchhalten", 5_000)))
        assertEquals(TrainingValues("Durchhalten", 330, null, true), Json.decodeFromString<TrainingValues>(browser(anna, "/api/me/training").body()))
        assertEquals(204, browser(anna, "/api/me/training", """{"goal":"Durchhalten","pace":340,"cadence":170}""").statusCode())
        val settings = client.state().settings!!
        assertEquals("unverändert", SharedSetting("Durchhalten", 5_000), settings["goal"])
        assertEquals(SharedSetting("340", clock.millis()), settings["pace"])
        client.sendSettings(mapOf("pace" to SharedSetting("300", 6_000)))
        assertEquals("340", client.state().settings!!["pace"]!!.value)
        for (bad in listOf("pace" to "100", "pace" to "x", "goal" to "x".repeat(301), "lautstaerke" to "5")) {
            assertEquals("$bad", ServerException.Problem.REJECTED, problem { client.sendSettings(mapOf(bad.first to SharedSetting(bad.second, 1))) })
        }
        assertEquals(422, browser(anna, "/api/me/training", """{"pace":100}""").statusCode())
        assertEquals(emptyMap<String, SharedSetting>(), app(bert).state().settings)
    }

    @Test fun darkMapIsSharedWithTheApp() {
        fun source(user: User = anna) = Json.decodeFromString<MapAnswer>(browser(user, "/api/map").body()).source!!
        val client = app()
        assertTrue(client.state().darkMap)
        assertEquals(listOf(false, false), source().let { listOf(it.dark, it.invert) })
        assertEquals(204, browser(anna, "/api/me/map", """{"dark":true}""").statusCode())
        assertEquals(MapSource.openStreetMap().darkened(), source())
        assertEquals(SharedSetting("on", clock.millis()), client.state().settings!!["darkMap"])
        assertFalse("nur für dieses Konto", source(bert).dark)
        client.sendSettings(mapOf("darkMap" to SharedSetting("off", clock.millis())))
        assertFalse(source().dark)
        assertEquals(ServerException.Problem.REJECTED, problem { client.sendSettings(mapOf("darkMap" to SharedSetting("1", 1))) })
        assertEquals(401, browser(null, "/api/me/map", """{"dark":true}""").statusCode())
        val carto = MapSource.carto("a b").darkened()
        assertEquals(listOf("https://basemaps.cartocdn.com/dark_all/{z}/{x}/{y}@2x.png?key=a+b", true, false), listOf(carto.url, carto.dark, carto.invert))
    }

    @Test fun othersHaveNoAccess() {
        store.upload(anna.id, csv.byteInputStream())
        store.putReport(anna.id, run.id, report("Privat").toJson(), 5_000)
        val path = "/api/runs/${run.id}"
        assertEquals(404, browser(bert, "$path/report").statusCode())
        assertEquals(404, browser(bert, "$path/report", "{}").statusCode())
        assertEquals(404, browser(bert, "$path/rating", """{"effort":1}""").statusCode())
        for ((where, body) in listOf("$path/report" to null, "$path/report" to "{}", "$path/rating" to "{}", "/api/me/training" to null, "/api/me/training" to "{}")) {
            assertEquals(where, 401, browser(null, where, body).statusCode())
        }
        val other = app(bert)
        assertEquals(ServerException.Problem.REJECTED, problem { other.report(run.id) })
        assertEquals(ServerException.Problem.REJECTED, problem { other.startReport(run.id) })
        assertEquals(ServerException.Problem.REJECTED, problem { other.sendReport(run.id, report("Fremd").toJson(), 9_000) })
        assertEquals("Privat", state().report!!.summary)
        assertTrue(asked.isEmpty())
    }

    @Test fun configuration() {
        fun config(vararg env: Pair<String, String>) = Config.fromEnvironment(mapOf("LAUFTAKT_URL" to "https://lauf.example.de", *env))
        assertTrue(config().weather && config().places)
        assertNull(config().ai)
        assertNull(config("LAUFTAKT_UPDATE_KEY" to " ").updateKey)
        assertEquals("g", config("LAUFTAKT_UPDATE_KEY" to "g").updateKey)
        assertNull(app().state().updateKey)
        assertFalse(config("LAUFTAKT_WEATHER" to "off").weather || config("LAUFTAKT_PLACES" to "off").places)
        assertEquals("http://ki:8000/v1", config("LAUFTAKT_AI_URL" to "http://ki:8000/").ai!!.url)
        assertEquals("https://ki.example.de/api/v1", config("LAUFTAKT_AI_URL" to "https://ki.example.de/api/v1/", "LAUFTAKT_AI_KEY" to "k").ai!!.also { assertEquals("k", it.key) }.url)
        config("LAUFTAKT_AI_URL" to "https://ki.example.de/v1").ai!!.let { assertNull(it.model); assertFalse(it.session || it.zeroRetention) }
        config("LAUFTAKT_AI_URL" to "https://api.commandcode.ai/provider/v1", "LAUFTAKT_AI_MODEL" to "deepseek/deepseek-v4.1-flash", "LAUFTAKT_AI_SESSION" to "on", "LAUFTAKT_AI_ZDR" to "on").ai!!.let {
            assertEquals("https://api.commandcode.ai/provider/v1", it.url); assertEquals("deepseek/deepseek-v4.1-flash", it.model); assertTrue(it.session && it.zeroRetention)
        }
        assertThrows(ConfigException::class.java) { config("LAUFTAKT_AI_URL" to "https://ki.example.de/v1", "LAUFTAKT_AI_SESSION" to "vielleicht") }
        for (bad in listOf("ki.example.de", "ftp://ki", "https://a:b@ki/v1")) assertThrows(bad, ConfigException::class.java) { config("LAUFTAKT_AI_URL" to bad) }
    }
}
