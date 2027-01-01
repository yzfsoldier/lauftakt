package de.lauftakt.server

import de.lauftakt.FitSamples
import de.lauftakt.RunSamples
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PhotoTest {
    @get:Rule val folder = TemporaryFolder()
    private val data by lazy { folder.root.toPath().resolve("data") }
    private val clock = Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC)
    private val db by lazy { Database(data) }
    private val accounts by lazy { Accounts(db) }
    private val store by lazy { RunStore(db, data, clock) }
    private lateinit var anna: User
    private lateinit var bert: User

    @Before fun users() {
        anna = accounts.createUser("anna", "nur zum testen", "Europe/Berlin", Role.USER)
        bert = accounts.createUser("bert", "nur zum testen", "Europe/Berlin", Role.USER)
    }

    @After fun close() = db.close()

    private fun import(user: User, bytes: ByteArray) = store.import(user.id, folder.newFile().toPath().also { Files.write(it, bytes) })

    private fun server(block: suspend HttpClient.() -> Unit) = testApplication {
        application { lauftakt(Config(URL, data, null), accounts, Administration(db), Recovery(db), store, "code") }
        client.block()
    }

    private fun cookie(user: User) = "__Host-lauftakt=${accounts.startSession(user, "Test")}"
    private suspend fun HttpClient.read(user: User, path: String) = get("/api$path") { header(HttpHeaders.Cookie, cookie(user)) }.bodyAsText()

    private fun jpeg(color: Int, side: Int = 40) = ByteArrayOutputStream().also { out ->
        val image = java.awt.image.BufferedImage(side, 30, java.awt.image.BufferedImage.TYPE_INT_RGB)
        for (x in 0 until side) for (y in 0 until 30) image.setRGB(x, y, color)
        javax.imageio.ImageIO.write(image, "jpeg", out)
    }.toByteArray()

    private suspend fun HttpClient.upload(user: User, run: Long, image: ByteArray) =
        post("/api/runs/$run/photos") { header(HttpHeaders.Cookie, cookie(user)); header(HttpHeaders.Origin, URL); setBody(image) }
    private suspend fun HttpClient.load(user: User, path: String) = get("/api$path") { header(HttpHeaders.Cookie, cookie(user)) }
    private suspend fun HttpClient.remove(user: User, run: Long, photo: String) =
        delete("/api/runs/$run/photos/$photo") { header(HttpHeaders.Cookie, cookie(user)); header(HttpHeaders.Origin, URL) }.status
    private fun files() = data.resolve("runs/${anna.id}/photos").toFile().list().orEmpty().toList()

    @Test fun runsHavePictures() = server {
        for (user in listOf(anna, bert)) import(user, RunSamples.file(900, NOW).toByteArray())
        val red = jpeg(0xff0000)
        assertEquals(1, Json.decodeFromString<List<PhotoAnswer>>(upload(anna, NOW, red).bodyAsText()).size)
        val (first, second) = Json.decodeFromString<List<PhotoAnswer>>(upload(anna, NOW, jpeg(0x00ff00)).bodyAsText()).map { it.id }
        assertTrue("\"photos\":[{\"id\":\"$first\",\"caption\":\"\"},{\"id\":\"$second\"" in read(anna, "/runs/$NOW"))
        val answer = load(anna, "/runs/$NOW/photos/$first")
        assertEquals("image/jpeg", answer.headers[HttpHeaders.ContentType])
        assertArrayEquals(red, answer.readRawBytes())
        // Andere Konten sehen und löschen sie nicht, auch wenn sie denselben Lauf haben.
        assertEquals(HttpStatusCode.NotFound, load(bert, "/runs/$NOW/photos/$first").status)
        assertEquals(HttpStatusCode.NotFound, remove(bert, NOW, first))
        assertEquals(HttpStatusCode.NotFound, upload(anna, NOW + 1, red).status)
        assertEquals(HttpStatusCode.Unauthorized, get("/api/runs/$NOW/photos/$first").status)
        for (bad in listOf("<svg/>".toByteArray(), red.copyOf(red.size - 9), jpeg(1, 2049))) assertEquals(HttpStatusCode.UnprocessableEntity, upload(anna, NOW, bad).status)
        assertEquals(HttpStatusCode.PayloadTooLarge, upload(anna, NOW, ByteArray(de.lauftakt.photo.Photo.MAX_BYTES + 1)).status)
        assertEquals(HttpStatusCode.OK, remove(anna, NOW, first))
        assertEquals(HttpStatusCode.NotFound, load(anna, "/runs/$NOW/photos/$first").status)
        assertEquals(listOf(second), store.photos(anna.id, NOW))
    }

    private suspend fun HttpClient.describe(user: User, photo: String, text: String) =
        post("/api/runs/$NOW/photos/$photo/caption") { header(HttpHeaders.Cookie, cookie(user)); header(HttpHeaders.Origin, URL); header(HttpHeaders.ContentType, "application/json"); setBody("""{"caption":"$text"}""") }

    @Test fun picturesHaveDescriptions() = server {
        for (user in listOf(anna, bert)) import(user, RunSamples.file(900, NOW).toByteArray())
        val photo = store.addPhoto(anna.id, NOW, jpeg(1))!!.single()
        assertEquals("""[{"id":"$photo","caption":"Urkunde <b>Platz 3</b>"}]""", describe(anna, photo, " Urkunde  <b>Platz 3</b>").bodyAsText())
        assertEquals(HttpStatusCode.NotFound, describe(bert, photo, "fremd").status)
        assertEquals(HttpStatusCode.UnprocessableEntity, describe(anna, photo, "x".repeat(201)).status)
        val token = Shares(db).start(anna.id, NOW, true)!!.token
        assertTrue("Urkunde <b>Platz 3</b>" in get("/api/shared/$token").bodyAsText())
        // Auch im Export, auf der anderen Seite gilt die spätere.
        val zip = ByteArrayOutputStream().also { store.export(anna.id, ZoneId.of("Europe/Berlin"), it) }.toByteArray()
        assertEquals(0, import(bert, zip).unreadable)
        assertEquals("Urkunde <b>Platz 3</b>", store.photoAnswers(bert.id, NOW).single().caption)
        describe(bert, photo, "Berts")
        import(bert, zip)
        assertEquals("Berts", store.photoAnswers(bert.id, NOW).single().caption)
        describe(anna, photo, "")
        assertEquals("", store.photoAnswers(anna.id, NOW).single().caption)
    }

    @Test fun sharedRunsShowTheirPictures() = server {
        import(anna, RunSamples.file(900, NOW).toByteArray())
        import(anna, RunSamples.file(900, NOW - 5_000_000).toByteArray())
        val photo = store.addPhoto(anna.id, NOW, jpeg(1))!!.single()
        val other = store.addPhoto(anna.id, NOW - 5_000_000, jpeg(2))!!.single()
        val shares = Shares(db)
        val token = shares.start(anna.id, NOW, true)!!.token
        assertTrue(photo in get("/api/shared/$token").bodyAsText())
        assertEquals(HttpStatusCode.OK, get("/api/shared/$token/photos/$photo").status)
        assertEquals("nur Bilder dieses Laufs", HttpStatusCode.NotFound, get("/api/shared/$token/photos/$other").status)
        assertEquals(HttpStatusCode.NotFound, get("/api/shared/falsch/photos/$photo").status)
        shares.end(anna.id, NOW)
        assertEquals(HttpStatusCode.NotFound, get("/api/shared/$token/photos/$photo").status)
    }

    @Test fun picturesFollowTheirRun() {
        import(anna, RunSamples.file(900, NOW).toByteArray())
        val photo = store.addPhoto(anna.id, NOW, jpeg(1))!!.single()
        store.deletePhoto(anna.id, de.lauftakt.photo.Photo(NOW, store.addPhoto(anna.id, NOW, jpeg(2))!!.last()))
        store.delete(anna.id, NOW)
        assertNull(store.addPhoto(anna.id, NOW, jpeg(3)))
        store.restore(anna.id, NOW)
        assertEquals(listOf(photo), store.photos(anna.id, NOW))
        store.delete(anna.id, NOW)
        store.purge(anna.id, NOW)
        assertEquals(emptyList<String>(), files())
    }

    @Test fun exportCarriesThePictures() {
        import(anna, RunSamples.file(900, NOW).toByteArray())
        val photos = store.addPhoto(anna.id, NOW, jpeg(1))!!
        val zip = ByteArrayOutputStream().also { store.export(anna.id, ZoneId.of("Europe/Berlin"), it) }.toByteArray()
        val result = import(bert, zip)
        assertEquals(1 to 0, result.added to result.unreadable)
        assertEquals(photos, store.photos(bert.id, NOW))
        store.deletePhoto(bert.id, de.lauftakt.photo.Photo(NOW, photos.single()))
        import(bert, zip)
        assertEquals("gelöscht bleibt gelöscht", emptyList<String>(), store.photos(bert.id, NOW))
    }

    @Test fun picturesFollowWhenTheAppReplacesTheWatchRun() {
        import(anna, FitSamples.fit())
        val photos = store.addPhoto(anna.id, store.list(anna.id).single().summary.startedAtMs, jpeg(1))
        import(anna, (sequenceOf(RunSamples.HEADER) + RunSamples.run(1791, FitSamples.START_MS + 3000) { 3.0 }).joinToString("\n").toByteArray())
        assertEquals(photos, store.photos(anna.id, FitSamples.START_MS + 3000))
    }

    private companion object {
        const val URL = "https://lauf.example.de"
        const val NOW = 1_798_800_000_000
    }
}
