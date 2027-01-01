package de.lauftakt.server

import de.lauftakt.FitSamples
import de.lauftakt.RunSamples
import de.lauftakt.shoes.Shoe
import de.lauftakt.shoes.ShoeBox
import de.lauftakt.sync.SharedSetting
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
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
import org.junit.Assert.assertNull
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

class ShoeTest {
    @get:Rule val folder = TemporaryFolder()
    private val data by lazy { folder.root.toPath().resolve("daten") }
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
    private suspend fun HttpClient.shoes(user: User) = Json.decodeFromString<List<ShoeRow>>(read(user, "/shoes"))

    @Test fun kilometersFollowTheRuns() = server {
        import(anna, RunSamples.file(900, NOW - 5_000_000).toByteArray())
        assertEquals(HttpStatusCode.NoContent, send(anna, "/shoes", """{"model":" Pegasus 41 ","size":"43","startM":412500,"active":true}"""))
        val shoe = shoes(anna).single()
        assertEquals(ShoeRow(shoe.id, "Pegasus 41", "43", 412_500, 412_500, 0, true), shoe)
        import(anna, RunSamples.file(900, NOW + 1000).toByteArray())
        val run = store.list(anna.id).first().summary
        assertEquals(412_500 + run.distanceM to 1, shoes(anna).single().let { it.distanceM to it.runs })
        assertTrue("Pegasus 41, Größe 43" in read(anna, "/runs/${run.startedAtMs}"))
        // Ein früherer Lauf lässt sich zuordnen, ein Lauf auch ausnehmen.
        assertEquals(HttpStatusCode.NoContent, send(anna, "/runs/${NOW - 5_000_000}/shoe", """{"shoe":"${shoe.id}"}"""))
        assertEquals(2, shoes(anna).single().runs)
        send(anna, "/runs/${run.startedAtMs}/shoe", """{"shoe":null}""")
        store.delete(anna.id, NOW - 5_000_000)
        assertEquals(412_500, shoes(anna).single().distanceM)
    }

    @Test fun everyoneHasTheirOwnShoes() = server {
        import(bert, RunSamples.file(900, NOW).toByteArray())
        send(anna, "/shoes", """{"model":"Pegasus"}""")
        val id = shoes(anna).single().id
        assertEquals(emptyList<ShoeRow>(), shoes(bert))
        assertEquals(HttpStatusCode.NotFound, send(bert, "/shoes", """{"id":"$id","model":"x"}"""))
        assertEquals(HttpStatusCode.NotFound, send(bert, "/runs/$NOW/shoe", """{"shoe":"$id"}"""))
        assertEquals(HttpStatusCode.NotFound, send(anna, "/runs/$NOW/shoe", """{"shoe":"$id"}"""))
        for (bad in listOf("""{"model":" "}""", """{"model":"x","startM":-1}""", """{"model":"${"x".repeat(61)}"}""")) assertEquals(bad, HttpStatusCode.UnprocessableEntity, send(anna, "/shoes", bad))
        suspend fun remove(user: User) = delete("/api/shoes/$id") { header(HttpHeaders.Cookie, cookie(user)); header(HttpHeaders.Origin, URL) }.status
        assertEquals(HttpStatusCode.NotFound, remove(bert))
        assertEquals(HttpStatusCode.NoContent, remove(anna))
        assertEquals(emptyList<ShoeRow>(), shoes(anna))
    }

    @Test fun sharedRunsDoNotNameTheShoe() = server {
        import(anna, RunSamples.file(900, NOW + 1000).toByteArray())
        store.shoes.change(anna.id) { box, now -> box.save(Shoe("s", "Geheimschuh"), true, now) }
        val token = Shares(db).start(anna.id, store.list(anna.id).single().summary.startedAtMs, true)!!.token
        assertFalse("Geheimschuh" in get("/api/shared/$token").bodyAsText())
    }

    @Test fun exportCarriesTheShoes() {
        store.shoes.change(anna.id) { box, now -> box.save(Shoe("s", "Pegasus", "43", 5000), true, now) }
        val zip = ByteArrayOutputStream().also { store.export(anna.id, ZoneId.of("Europe/Berlin"), it) }.toByteArray()
        assertEquals(0, import(bert, zip).unreadable)
        assertEquals(store.shoes.box(anna.id).entries, store.shoes.box(bert.id).entries)
    }

    @Test fun clocksAheadDoNotWinForever() {
        store.shoes.merge(anna.id, mapOf("schuh/s" to SharedSetting("""{"modell":"Handy"}""", NOW * 2), "unsinn" to SharedSetting("x", 1)))
        assertEquals(mapOf("schuh/s" to NOW), store.shoes.box(anna.id).entries.mapValues { it.value.at })
        store.shoes.change(anna.id) { box, now -> box.save(Shoe("s", "Web"), false, now) }
        assertEquals("Web", store.shoes.box(anna.id)["s"]!!.model)
    }

    @Test fun choiceFollowsWhenTheAppReplacesTheWatchRun() {
        import(anna, FitSamples.fit())
        val old = store.list(anna.id).single().summary.startedAtMs
        store.shoes.change(anna.id) { box, now -> box.save(Shoe("s", "Pegasus"), false, now).assign(old, "s", now) }
        import(anna, (sequenceOf(RunSamples.HEADER) + RunSamples.run(1791, FitSamples.START_MS + 3000) { 3.0 }).joinToString("\n").toByteArray())
        assertEquals("s", store.shoes.box(anna.id).of(FitSamples.START_MS + 3000)?.id)
        Administration(db).delete(accounts.createUser("chef", "nur zum testen", "Europe/Berlin", Role.ADMIN), anna.id)
        assertEquals(ShoeBox().entries, store.shoes.box(anna.id).entries)
    }

    private companion object {
        const val URL = "https://lauf.example.de"
        const val NOW = 1_798_800_000_000
    }
}
