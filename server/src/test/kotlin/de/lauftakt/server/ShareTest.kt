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
import io.ktor.client.statement.readRawBytes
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
    private val web by lazy { folder.newFolder("web").toPath().also { Files.writeString(it.resolve("index.html"), "<html><head>\n<title>Lauftakt</title>\n  </head><body></body></html>") } }

    @Before fun run() {
        anna = accounts.createUser("anna", "nur zum testen", "Europe/Berlin", Role.USER)
        bert = accounts.createUser("bert", "nur zum testen", "Europe/Berlin", Role.ADMIN)
        import(FitSamples.fit())
        run = store.list(anna.id).single().summary.startedAtMs
    }

    @After fun close() = db.close()

    private fun import(bytes: ByteArray) = store.import(anna.id, folder.newFile().toPath().also { Files.write(it, bytes) })

    private fun server(map: MapSource? = MapSource.carto("geheimer-schluessel"), sharedMapKey: String? = null, block: suspend HttpClient.() -> Unit) = testApplication {
        application { lauftakt(Config(URL, data, web, map = map, appMapKey = "geheimer-schluessel", sharedMapKey = sharedMapKey), accounts, Administration(db), Recovery(db), store, "code") }
        client.block()
    }

    private fun cookie(user: User) = "__Host-lauftakt=${accounts.startSession(user, "Test")}"
    private suspend fun HttpClient.share(user: User, body: String = "{}"): HttpResponse =
        post("/api/runs/$run/share") { header(HttpHeaders.Cookie, cookie(user)); header(HttpHeaders.Origin, URL); header(HttpHeaders.ContentType, "application/json"); setBody(body) }
    private suspend fun link(answer: HttpResponse) = Json.decodeFromString<ShareAnswer>(answer.bodyAsText()).url!!
    private suspend fun HttpClient.open(url: String) = get(url.replace("$URL/shared/", "/api/shared/"))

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
        assertEquals(HttpStatusCode.NotFound, open("$URL/shared/geraten").status)
    }

    @Test fun messengersShowAPreview() = server(map = null) {
        store.rate(anna.id, run, RunRating(7, Feeling.GOOD, "Beine schwer").toJson())
        val url = link(share(anna))
        suspend fun page(language: String = "de") = get(url.removePrefix(URL)) { header(HttpHeaders.AcceptLanguage, language) }
        val text = page().bodyAsText()
        val picture = "$URL/api/shared/${url.substringAfterLast('/')}/preview.jpg"
        for (part in listOf("<title>", " km\" />", " min/km · Puls ", "property=\"og:title\"", "property=\"og:image\" content=\"$picture\"", "property=\"og:url\" content=\"$url\"")) assertTrue(part, part in text)
        assertFalse("<title>Lauftakt</title>" in text)
        for (secret in listOf("Beine", "anna")) assertFalse(secret, secret in text)
        assertTrue("heart rate" in page("en").bodyAsText())
        assertEquals("noindex, nofollow", page().headers["X-Robots-Tag"])
        assertEquals("no-cache", page().headers[HttpHeaders.CacheControl])

        suspend fun image() = get(picture.removePrefix(URL)).also { assertEquals("image/jpeg", it.headers[HttpHeaders.ContentType]) }.readRawBytes()
        val hidden = image()
        val drawn = javax.imageio.ImageIO.read(hidden.inputStream())
        assertEquals(1200 to 630, drawn.width to drawn.height)
        assertTrue("klein genug für WhatsApp: ${hidden.size}", hidden.size < 300_000)
        share(anna, """{"hideEnds":false}""")
        assertFalse("mit Start und Ziel sieht es anders aus", hidden.contentEquals(image()))

        // Ein ungültiger Link verrät nichts und zeigt die normale Seite.
        shares.end(anna.id, run)
        assertTrue("<title>Lauftakt</title>" in page().bodyAsText() && "og:" !in page().bodyAsText())
        assertEquals(HttpStatusCode.NotFound, get(picture.removePrefix(URL)).status)
    }

    @Test fun previewShowsTheMapWhenItLoads() {
        val asked = java.util.concurrent.ConcurrentLinkedQueue<String>()
        var status = 200
        val blue = java.io.ByteArrayOutputStream().also { out ->
            val tile = java.awt.image.BufferedImage(512, 512, java.awt.image.BufferedImage.TYPE_INT_RGB)
            for (x in 0 until 512) for (y in 0 until 512) tile.setRGB(x, y, 0x0000ff)
            javax.imageio.ImageIO.write(tile, "png", out)
        }.toByteArray()
        val tiles = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("localhost", 0), 0)
        tiles.createContext("/") { it.use { asked += "${it.requestURI} ${it.requestHeaders.getFirst("User-Agent")}"; it.sendResponseHeaders(status, blue.size.toLong()); it.responseBody.write(blue) } }
        tiles.start()
        try {
            val source = MapSource("http://localhost:${tiles.address.port}/{z}/{x}/{y}.png?key=geheim", "", "")
            suspend fun HttpClient.corner(): Int {
                val bytes = get("/api/shared/${link(share(anna)).substringAfterLast('/')}/preview.jpg").readRawBytes()
                assertTrue("${bytes.size}", bytes.size < 300_000)
                return javax.imageio.ImageIO.read(bytes.inputStream()).getRGB(5, 600) and 0xff
            }
            status = 403
            server(source) { assertTrue("ohne Karte hell", corner() in 230..250) }
            status = 200
            asked.clear()
            server(source) {
                assertTrue("Karte bis in die Ecke", corner() > 250)
                val first = asked.size
                assertTrue("$asked", first in 2..24 && asked.all { Regex("/\\d+/\\d+/\\d+\\.png\\?key=geheim PrivateRunTracker/.*").matches(it) })
                corner()
                assertEquals("beim zweiten Mal aus dem Speicher", first, asked.size)
            }
        } finally {
            tiles.stop(0)
        }
    }

    /** Die Kacheln tragen einen schwarzen Fleck genau dort, wo die Strecke endet; gerechnet wie im OpenStreetMap-Wiki. */
    @Test fun mapAndRouteLieOnTopOfEachOther() {
        val tiles = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("localhost", 0), 0)
        val (lat, lon) = 51.5 to 7.02
        tiles.createContext("/") {
            it.use {
                val (z, x, y) = it.requestURI.path.removeSuffix(".png").split('/').drop(1).map(String::toInt)
                val px = ((lon + 180) / 360 * (1 shl z) - x) * 512
                val py = ((1 - kotlin.math.asinh(kotlin.math.tan(Math.toRadians(lat))) / Math.PI) / 2 * (1 shl z) - y) * 512
                val tile = java.awt.image.BufferedImage(512, 512, java.awt.image.BufferedImage.TYPE_INT_RGB)
                for (i in 0 until 512) for (j in 0 until 512) tile.setRGB(i, j, if (kotlin.math.hypot(i + 0.5 - px, j + 0.5 - py) < 50) 0 else 0xffffff)
                val png = java.io.ByteArrayOutputStream().also { out -> javax.imageio.ImageIO.write(tile, "png", out) }.toByteArray()
                it.sendResponseHeaders(200, png.size.toLong())
                it.responseBody.write(png)
            }
        }
        tiles.start()
        try {
            val none = listOf<Float?>(null, null)
            for (west in listOf(7.0, 7.007, 6.9)) {
                val course = Course(listOf(0, 20), none, none, none, none, none, listOf(lat, lat), listOf(west, lon), none, none, none)
                val image = javax.imageio.ImageIO.read(PreviewPicture.draw(course, true, PreviewMap(MapSource("http://localhost:${tiles.address.port}/{z}/{x}/{y}.png", "", ""))).inputStream())
                val black = (0 until 1200).flatMap { x -> (0 until 550).map { y -> x to y } }.filter { (x, y) -> java.awt.Color(image.getRGB(x, y)).let { c -> c.red + c.green + c.blue < 60 } }
                // Die Strecke füllt 840 von 1200 Pixeln, ihr Ende liegt also bei 1020. Links und rechts davon reicht der Fleck gleich weit.
                assertEquals("$west", 1020.0, (black.minOf { it.first } + black.maxOf { it.first } + 1) / 2.0, 2.0)
                assertEquals("$west", 315.0, (black.minOf { it.second } + black.maxOf { it.second } + 1) / 2.0, 2.0)
            }
        } finally {
            tiles.stop(0)
        }
    }

    @Test fun previewWorksWithoutARoute() {
        val none = listOf<Double?>(null, null)
        val course = Course(listOf(0, 20), listOf(null, null), listOf(null, null), listOf(null, null), listOf(null, null), listOf(null, null), none, none, listOf(null, null), listOf(null, null), listOf(null, null))
        for (it in listOf(course, course.copy(latitude = listOf(51.0, 51.0), longitude = listOf(7.0, 7.0)), course.copy(distanceM = emptyList(), latitude = emptyList(), longitude = emptyList()))) {
            assertNotNull(javax.imageio.ImageIO.read(PreviewPicture.draw(it, true).inputStream()))
        }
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
