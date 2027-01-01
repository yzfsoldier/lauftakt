package de.lauftakt.server

import de.lauftakt.FitSamples
import de.lauftakt.RunSamples
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class NameTest {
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
    private suspend fun HttpClient.send(user: User, path: String, body: String) =
        post("/api$path") { header(HttpHeaders.Cookie, cookie(user)); header(HttpHeaders.Origin, URL); header(HttpHeaders.ContentType, "application/json"); setBody(body) }.status
    private suspend fun HttpClient.read(user: User, path: String) = get("/api$path") { header(HttpHeaders.Cookie, cookie(user)) }.bodyAsText()

    private suspend fun HttpClient.name(user: User, id: Long) = Json { ignoreUnknownKeys = true }.decodeFromString<List<RunRow>>(read(user, "/runs")).single { it.id == id }.name
    private suspend fun HttpClient.rename(user: User, id: Long, name: String) = send(user, "/runs/$id/name", """{"name":"$name"}""")

    @Test fun runsCanBeRenamed() = server {
        import(anna, RunSamples.file(900, NOW).toByteArray())
        import(anna, RunSamples.file(900, NOW - 5_000_000).toByteArray())
        val automatic = name(anna, NOW)
        val other = name(anna, NOW - 5_000_000)
        assertEquals(HttpStatusCode.NoContent, rename(anna, NOW, "  Mein  <b>Halber</b> "))
        assertEquals("Mein <b>Halber</b>", name(anna, NOW))
        assertEquals("die anderen bleiben", other, name(anna, NOW - 5_000_000))
        val page = read(anna, "/runs/$NOW")
        assertTrue(page, "\"automatic\":\"$automatic\"" in page && "Mein <b>Halber</b>" in page)
        assertEquals(HttpStatusCode.UnprocessableEntity, rename(anna, NOW, "x".repeat(81)))
        assertEquals(HttpStatusCode.NotFound, rename(bert, NOW, "Fremd"))
        // Ein geteilter Lauf zeigt den eigenen Namen, aber nicht, wie er sonst hieße.
        val shared = get("/api/shared/${Shares(db).start(anna.id, NOW, true)!!.token}").bodyAsText()
        assertTrue("Mein <b>Halber</b>" in shared)
        assertFalse(automatic in shared)
        rename(anna, NOW, " ")
        assertEquals(automatic, name(anna, NOW))
    }

    @Test fun exportCarriesTheNames() {
        for (user in listOf(anna, bert)) import(user, RunSamples.file(900, NOW).toByteArray())
        store.rename(anna.id, NOW, "Annas Lauf")
        val zip = ByteArrayOutputStream().also { store.export(anna.id, ZoneId.of("Europe/Berlin"), it) }.toByteArray()
        assertEquals(0, import(bert, zip).unreadable)
        assertEquals("Annas Lauf", store.find(bert.id, NOW)!!.title.value)
        store.rename(bert.id, NOW, "Berts Lauf")
        import(bert, zip)
        assertEquals("die spätere Änderung bleibt", "Berts Lauf", store.find(bert.id, NOW)!!.title.value)
    }

    @Test fun nameFollowsWhenTheAppReplacesTheWatchRun() {
        import(anna, FitSamples.fit())
        store.rename(anna.id, store.list(anna.id).single().summary.startedAtMs, "Volkslauf")
        import(anna, (sequenceOf(RunSamples.HEADER) + RunSamples.run(1791, FitSamples.START_MS + 3000) { 3.0 }).joinToString("\n").toByteArray())
        assertEquals("Volkslauf", store.list(anna.id).single().title.value)
    }

    private companion object {
        const val URL = "https://lauf.example.de"
        const val NOW = 1_798_800_000_000
    }
}
