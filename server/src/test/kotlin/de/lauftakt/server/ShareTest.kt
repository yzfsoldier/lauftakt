package de.lauftakt.server

import de.lauftakt.FitSamples
import de.lauftakt.RunSamples
import de.lauftakt.rating.Feeling
import de.lauftakt.rating.RunRating
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class ShareTest {
    @get:Rule val folder = TemporaryFolder()
    private val data by lazy { folder.root.toPath().resolve("data") }
    private val db by lazy { Database(data) }
    private val accounts by lazy { Accounts(db) }
    private val store by lazy { RunStore(db, data) }
    private var now = Instant.parse("2026-12-31T12:00:00Z")
    private val clock = object : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = this
        override fun instant() = now
    }
    private val shares by lazy { Shares(db, clock) }
    private lateinit var anna: User
    private lateinit var bert: User
    private var run = 0L

    @Before fun run() {
        anna = accounts.createUser("anna", "nur zum testen", "Europe/Berlin", Role.USER)
        bert = accounts.createUser("bert", "nur zum testen", "Europe/Berlin", Role.ADMIN)
        import(FitSamples.fit())
        run = store.list(anna.id).single().summary.startedAtMs
    }

    @After fun close() = db.close()

    private fun import(bytes: ByteArray) = store.import(anna.id, folder.newFile().toPath().also { Files.write(it, bytes) })

    private fun server(map: MapSource? = MapSource.carto("geheimer-schluessel"), sharedMapKey: String? = null, block: suspend HttpClient.() -> Unit) = testApplication {
        application { lauftakt(Config(URL, data, null, map = map, appMapKey = "geheimer-schluessel", sharedMapKey = sharedMapKey), accounts, Administration(db), Recovery(db), store, "code") }
        client.block()
    }

    private fun cookie(user: User) = "__Host-lauftakt=${accounts.startSession(user, "Test")}"
    private suspend fun HttpClient.share(user: User, body: String = "{}"): HttpResponse =
        post("/api/runs/$run/share") { header(HttpHeaders.Cookie, cookie(user)); header(HttpHeaders.Origin, URL); header(HttpHeaders.ContentType, "application/json"); setBody(body) }
    private suspend fun link(answer: HttpResponse) = Json.decodeFromString<ShareAnswer>(answer.bodyAsText()).url!!
    private suspend fun HttpClient.open(url: String) = get(url.replace("$URL/geteilt/", "/api/shared/"))

    @Test fun linkShowsTheRunWithoutPrivateParts() = server {
        store.rate(anna.id, run, RunRating(7, Feeling.GOOD, "Beine schwer").toJson())
        db.transaction { update("UPDATE runs SET report = ?, report_at = 1 WHERE id = ?", "{\"zusammenfassung\":\"Guter Bericht\"}", run) }
        val url = link(share(anna))
        val answer = open(url)
        val text = answer.bodyAsText()
        assertEquals(HttpStatusCode.OK, answer.status)
        assertEquals("noindex, nofollow", answer.headers["X-Robots-Tag"])
        for (secret in listOf("Beine", "Guter Bericht", "anna", "geheimer-schluessel", "\"effort\"")) assertFalse(secret, secret in text)
        val shared = Json.decodeFromString<SharedRunAnswer>(text)
        assertNull(shared.run.rating)
        assertEquals(run, shared.run.id)
        assertEquals(MapSource.openStreetMap(), shared.map)
        assertTrue("openstreetmap" in answer.headers["Content-Security-Policy"]!! && "cartocdn" in answer.headers["Content-Security-Policy"]!!)
        // Der Schlüssel öffnet nichts anderes.
        assertEquals(HttpStatusCode.Unauthorized, get("/api/runs/$run").status)
        assertEquals(HttpStatusCode.NotFound, open("$URL/geteilt/geraten").status)
    }

    @Test fun sharedRunsCanHaveTheirOwnMapKey() = server(sharedMapKey = "nur-teilen") {
        val answer = open(link(share(anna)))
        val text = answer.bodyAsText()
        assertEquals(MapSource.carto("nur-teilen"), Json.decodeFromString<SharedRunAnswer>(text).map)
        assertFalse("geheimer-schluessel" in text)
        assertFalse("openstreetmap" in answer.headers["Content-Security-Policy"]!!)
        fun config(vararg env: Pair<String, String>) = Config.fromEnvironment(mapOf("LAUFTAKT_URL" to URL, *env))
        assertEquals(MapSource.openStreetMap(), config("LAUFTAKT_CARTO_KEY" to "a", "LAUFTAKT_CARTO_KEY_SHARED" to " ").sharedMap)
        val both = config("LAUFTAKT_CARTO_KEY" to "a", "LAUFTAKT_CARTO_KEY_SHARED" to "b")
        assertEquals(listOf(MapSource.carto("a"), MapSource.carto("b"), "a"), listOf(both.map, both.sharedMap, both.appMapKey))
        assertNull(config("LAUFTAKT_MAP" to "off", "LAUFTAKT_CARTO_KEY_SHARED" to "b").sharedMap)
    }

    @Test fun mapCanBeOffForEveryone() = server(map = null) { assertNull(Json.decodeFromString<SharedRunAnswer>(open(link(share(anna))).bodyAsText()).map) }

    @Test fun onlyTheOwnerSharesAndEnds() = server {
        assertEquals(HttpStatusCode.NotFound, share(bert).status)
        val url = link(share(anna))
        assertEquals("bleibt gleich", url, link(share(anna, """{"hideEnds":false}""")))
        suspend fun end(user: User) = delete("/api/runs/$run/share") { header(HttpHeaders.Cookie, cookie(user)); header(HttpHeaders.Origin, URL) }.status
        end(bert)
        assertEquals(HttpStatusCode.OK, open(url).status)
        assertTrue(url in get("/api/shares") { header(HttpHeaders.Cookie, cookie(anna)) }.bodyAsText())
        assertEquals("[]", get("/api/shares") { header(HttpHeaders.Cookie, cookie(bert)) }.bodyAsText())
        assertEquals(HttpStatusCode.NoContent, end(anna))
        assertEquals(HttpStatusCode.NotFound, open(url).status)
        assertNotEquals(url, link(share(anna)))
    }

    @Test fun startAndFinishAreHiddenUnlessWanted() {
        // Rund 1,1 km nach Norden und zurück, alle 22 m ein Punkt.
        val way = (0..50).map { 51.0 + it * 0.0002 }.let { it + it.reversed() }
        val none = way.map { null }
        val course = Course(way.indices.toList(), none, none, none, none, none, way, way.map { 7.0 }, none, none, none)
        val visible = course.withoutEnds().latitude
        assertTrue(visible.filterNotNull().all { it > 51.0017 } && visible.filterNotNull().size > 70)
        assertEquals(visible.map { it == null }, course.withoutEnds().longitude.map { it == null })
        server {
            fun points(text: String) = Json.decodeFromString<SharedRunAnswer>(text).run.course.latitude.count { it != null }
            val url = link(share(anna))
            val hidden = points(open(url).bodyAsText())
            share(anna, """{"hideEnds":false}""")
            assertTrue(points(open(url).bodyAsText()) > hidden)
        }
    }

    @Test fun linkExpiresAfter48Hours() {
        val share = shares.start(anna.id, run, true)!!
        assertEquals(now.plus(Duration.ofHours(48)).toEpochMilli(), share.until)
        now += Duration.ofHours(47)
        // Die Karte zu ändern verlängert nicht.
        assertEquals(share.token to share.until, shares.start(anna.id, run, false)!!.let { it.token to it.until })
        shares.purgeOld()
        assertNotNull(shares.open(share.token))
        now += Duration.ofHours(1)
        fun rows() = db.transaction { query("SELECT 1 FROM shares") {} }.size
        assertEquals("gilt auch vor dem Aufräumen nicht mehr", 1, rows())
        assertNull(shares.open(share.token))
        assertNull(shares.find(anna.id, run))
        assertEquals(emptyList<Share>(), shares.list(anna.id))
        val fresh = shares.start(anna.id, run, true)!!
        assertNotEquals(share.token, fresh.token)
        assertEquals(now.plus(Duration.ofHours(48)).toEpochMilli(), fresh.until)
        now += Duration.ofHours(48)
        shares.purgeOld()
        assertEquals(0, rows())
    }

    @Test fun sharingEndsWithTheRunAndPausesWithTheAccount() {
        val token = shares.start(anna.id, run, true)!!.token
        assertNotNull(shares.open(token))
        Administration(db).setLocked(bert, anna.id, true)
        assertNull(shares.open(token))
        Administration(db).setLocked(bert, anna.id, false)
        assertNotNull(shares.open(token))
        store.delete(anna.id, run)
        assertNull(shares.open(token))
        assertNull(shares.start(anna.id, run, true))
        store.restore(anna.id, run)
        assertNull("nach dem Papierkorb nicht wieder offen", shares.open(token))
        val again = shares.start(anna.id, run, true)!!.token
        Administration(db).delete(bert, anna.id)
        assertNull(shares.open(again))
    }

    @Test fun linkFollowsWhenTheAppReplacesTheWatchRun() {
        val token = shares.start(anna.id, run, true)!!.token
        // Aufzeichnung der App zum selben Lauf, 3 s später begonnen.
        import((sequenceOf(RunSamples.HEADER) + RunSamples.run(1791, FitSamples.START_MS + 3000) { 3.0 }).joinToString("\n").toByteArray())
        assertEquals(FitSamples.START_MS + 3000, shares.open(token)!!.runId)
    }

    private companion object {
        const val URL = "https://lauf.example.de"
    }
}
