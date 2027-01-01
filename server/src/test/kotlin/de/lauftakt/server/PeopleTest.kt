package de.lauftakt.server

import de.lauftakt.FitSamples
import de.lauftakt.RunSamples
import de.lauftakt.history.RouteLine
import de.lauftakt.history.RunParser
import de.lauftakt.social.Audience
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO

class PeopleTest {
    @get:Rule val folder = TemporaryFolder()
    private val data by lazy { folder.root.toPath().resolve("data") }
    private val db by lazy { Database(data) }
    private val accounts by lazy { Accounts(db) }
    private val administration by lazy { Administration(db) }
    private val store by lazy { RunStore(db, data) }
    private val people by lazy { People(db) }
    private lateinit var anna: User
    private lateinit var bert: User
    private lateinit var carla: User
    private var run = 0L
    private var photo = ""

    /** Anna hat einen Lauf mit allem, was niemand sonst sehen darf. */
    @Before fun setUp() {
        anna = accounts.rename(accounts.createUser("anna", PASSWORD, "Europe/Berlin", Role.USER), RealName("Änne", "Geheim"))
        bert = accounts.createUser("bert", PASSWORD, "America/New_York", Role.USER)
        carla = accounts.createUser("carla", PASSWORD, "Europe/Berlin", Role.ADMIN)
        store.import(anna.id, folder.newFile().toPath().also { Files.write(it, FitSamples.fit()) })
        run = store.list(anna.id).single().summary.startedAtMs
        assertTrue(store.rate(anna.id, run, """{"anstrengung":7,"gefuehl":5,"notiz":"Knie tut weh"}""", 1))
        photo = store.addPhoto(anna.id, run, ByteArrayOutputStream().also { ImageIO.write(BufferedImage(40, 40, BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray())!!.single()
    }

    @After fun close() = db.close()

    private fun server(block: suspend HttpClient.() -> Unit) = testApplication {
        application { lauftakt(Config(URL, data, null), accounts, administration, Recovery(db), store, "code") }
        client.block()
    }

    private suspend fun HttpClient.ask(user: User?, path: String, method: HttpMethod = HttpMethod.Get, app: Boolean = false): HttpResponse = request("/api${if (app) "/sync" else ""}$path") {
        this.method = method
        header(HttpHeaders.Origin, URL)
        if (user != null) accounts.startSession(user, "Test").let { browser ->
            if (app) header(HttpHeaders.Authorization, "Bearer ${accounts.startAppSession(accounts.session(browser)!!.id, "App")!!.first}") else header(HttpHeaders.Cookie, "__Host-lauftakt=$browser")
        }
    }

    private suspend fun HttpClient.sees(user: User): Boolean {
        val answers = listOf(false, true).flatMap { app -> listOf("", "/photos/$photo").map { ask(user, "/people/${anna.id}/runs/$run$it", app = app).status } }
        val listed = Json.decodeFromString<PersonRunsAnswer>(ask(user, "/people/${anna.id}").bodyAsText())
        assertEquals("überall gleich", 1, answers.distinct().size)
        assertEquals(answers.first() == HttpStatusCode.OK, listed.runs != null)
        assertEquals(listed.runs != null, listed.person.visible)
        assertTrue(answers.first() == HttpStatusCode.OK || answers.first() == HttpStatusCode.NotFound)
        return listed.runs != null
    }

    @Test fun onlyAllowedPeopleSeeRuns() = server {
        for (open in listOf(false, true)) {
            accounts.changePrivacy(anna, Audience.ME, open)
            people.unfollow(bert.id, anna.id)
            people.follow(bert.id, anna.id)
            people.accept(anna.id, bert.id)
            assertFalse("nur ich: auch Follower nicht", sees(bert))
            assertFalse("auch Admins nicht", sees(carla))
            accounts.changePrivacy(anna, Audience.FOLLOWERS, null)
            assertTrue(sees(bert))
            assertFalse(sees(carla))
            accounts.changePrivacy(anna, Audience.EVERYONE, null)
            assertTrue(sees(bert) && sees(carla))
        }
        for (app in listOf(false, true)) for (path in listOf("", "/search?text=anna", "/${anna.id}", "/${anna.id}/runs/$run", "/${anna.id}/runs/$run/photos/$photo")) {
            assertEquals("ohne Anmeldung", HttpStatusCode.Unauthorized, ask(null, "/people$path", app = app).status)
        }
        store.delete(anna.id, run)
        assertEquals("im Papierkorb", HttpStatusCode.NotFound, ask(bert, "/people/${anna.id}/runs/$run").status)
        assertEquals(emptyList<RunRow>(), Json.decodeFromString<PersonRunsAnswer>(ask(bert, "/people/${anna.id}").bodyAsText()).runs)
    }

    @Test fun pictureHasItsOwnAudience() = server {
        suspend fun sees(user: User): Boolean {
            val answers = listOf(false, true).map { ask(user, "/people/${anna.id}/picture", app = it).status }
            assertEquals(1, answers.distinct().size)
            val seen = answers.first() == HttpStatusCode.OK
            for (found in listOf(people.find(user.id, anna.id)!!, people.search(user.id, "anna").single())) assertEquals(seen, found.picture != 0L)
            return seen
        }
        accounts.changePrivacy(anna, Audience.EVERYONE, true, Audience.EVERYONE)
        assertFalse("ohne Bild", sees(bert))
        val pictures = Pictures(db)
        anna = pictures.save(anna, ByteArrayOutputStream().also { ImageIO.write(BufferedImage(600, 400, BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray())
        assertTrue(sees(bert) && sees(carla))
        people.follow(bert.id, anna.id)
        accounts.changePrivacy(anna, null, null, Audience.FOLLOWERS)
        assertTrue(sees(bert))
        assertFalse("auch Admins nicht", sees(carla))
        accounts.changePrivacy(anna, Audience.ME, null)
        assertTrue("unabhängig von den Läufen", sees(bert))
        accounts.changePrivacy(anna, Audience.EVERYONE, null, Audience.ME)
        assertFalse(sees(bert))
        assertTrue(people.find(bert.id, anna.id)!!.visible)
        assertEquals(HttpStatusCode.OK, ask(anna, "/me/picture").status)
        assertEquals(HttpStatusCode.Unauthorized, ask(null, "/people/${anna.id}/picture").status)
        accounts.changePrivacy(anna, null, false, Audience.FOLLOWERS)
        people.unfollow(bert.id, anna.id)
        people.follow(bert.id, anna.id)
        assertFalse("eine Anfrage reicht nicht", sees(bert))
        administration.setLocked(carla, anna.id, true)
        assertEquals(HttpStatusCode.NotFound, ask(bert, "/people/${anna.id}/picture").status)
    }

    @Test fun bioHasItsOwnAudience() = server {
        suspend fun reads(user: User): Boolean {
            val texts = listOf(false, true).flatMap { app -> listOf("", "/search?text=anna", "/${anna.id}", "/${anna.id}/runs/$run").map { ask(user, "/people$it", app = app).bodyAsText() } }
            val found = people.find(user.id, anna.id)!!.bio.isNotEmpty()
            assertEquals(found, texts.any { "Waldläuferin" in it })
            return found
        }
        accounts.changeBio(anna, "Waldläuferin")
        accounts.changePrivacy(anna, Audience.EVERYONE, true, Audience.EVERYONE)
        people.follow(bert.id, anna.id)
        assertFalse("Vorgabe", reads(bert))
        accounts.changePrivacy(anna, null, null, bio = Audience.FOLLOWERS)
        assertTrue(reads(bert))
        assertFalse("auch Admins nicht", reads(carla))
        accounts.changePrivacy(anna, Audience.ME, null, Audience.ME, Audience.EVERYONE)
        assertTrue(reads(bert) && reads(carla))
        assertEquals("nicht zu suchen", 0, people.search(bert.id, "waldl").size)
        accounts.changePrivacy(anna, null, null, bio = Audience.ME)
        assertFalse(reads(bert))
    }

    @Test fun privatePartsStayPrivate() = server {
        accounts.changePrivacy(anna, Audience.EVERYONE, true)
        val texts = listOf("/people", "/people/search?text=än", "/people/${anna.id}", "/people/${anna.id}/runs/$run").flatMap { path -> listOf(ask(bert, path), ask(bert, path, app = true)).map { it.bodyAsText() } }
        for (text in texts) for (secret in listOf("Knie", "Geheim", "😄", "anstrengung")) assertFalse("$secret in ${text.take(200)}", secret in text)
        val seen = Json.decodeFromString<SeenRunAnswer>(ask(bert, "/people/${anna.id}/runs/$run").bodyAsText())
        assertNull(seen.run.rating)
        assertNull(seen.run.shoe)
        assertEquals("Uhrzeit dort, wo gelaufen wurde", "Europe/Berlin", seen.timezone)
        assertNotNull("Start und Ziel sind dabei", seen.run.course.latitude.first { it != null })
        assertEquals(listOf(photo), seen.run.photos.map { it.id })
        assertEquals("eigene Läufe unverändert", 7, Json.decodeFromString<RunAnswer>(ask(anna, "/runs/$run").bodyAsText()).rating!!.effort)
        for (path in listOf("rating", "report", "name", "share")) assertEquals(HttpStatusCode.NotFound, ask(bert, "/people/${anna.id}/runs/$run/$path").status)
    }

    @Test fun whoSeesARunMayLikeIt() = server {
        val likes = LikeStore(db)
        val path = "/people/${anna.id}/runs/$run"
        suspend fun like(user: User?, on: Boolean = true, app: Boolean = false, at: String = path) = ask(user, "$at/like", if (on) HttpMethod.Post else HttpMethod.Delete, app)
        suspend fun own() = Json.decodeFromString<RunAnswer>(ask(anna, "/runs/$run").bodyAsText()).likedBy
        fun answer(text: String) = Json.decodeFromString<LikesAnswer>(text)
        for (app in listOf(false, true)) {
            assertEquals(HttpStatusCode.NotFound, like(bert, app = app).status)
            assertEquals(HttpStatusCode.Unauthorized, like(null, app = app).status)
        }
        assertEquals("", own())
        accounts.changePrivacy(anna, Audience.FOLLOWERS, true)
        people.follow(bert.id, anna.id)
        assertEquals("auch Admins nicht", HttpStatusCode.NotFound, like(carla).status)
        assertEquals(LikesAnswer(1, true), answer(like(bert).bodyAsText()))
        assertEquals("zweimal zählt einmal", LikesAnswer(1, true), answer(like(bert, app = true).bodyAsText()))
        accounts.changePrivacy(anna, Audience.EVERYONE, null)
        assertEquals(LikesAnswer(1, false), Json.decodeFromString<SeenRunAnswer>(ask(carla, path).bodyAsText()).likes)
        like(carla)
        assertEquals(setOf("bert", "carla"), likes.names(anna.id).getValue(run).toSet())
        assertTrue(own().startsWith("Gefällt ") && " und " in own())
        assertEquals(2, Json.decodeFromString<List<RunRow>>(ask(anna, "/runs").bodyAsText()).single().likes)
        assertEquals(2, Json.decodeFromString<PersonRunsAnswer>(ask(bert, "/people/${anna.id}").bodyAsText()).runs!!.single().likes)
        for (app in listOf(false, true)) for (at in listOf("/people/${anna.id}", path)) assertFalse("andere Namen bleiben privat", "carla" in ask(bert, at, app = app).bodyAsText())
        assertEquals("sich selbst nicht", HttpStatusCode.NotFound, like(anna).status)
        assertEquals(HttpStatusCode.NotFound, like(bert, at = "/people/${anna.id}/runs/5").status)
        assertEquals(LikesAnswer(1, false), answer(like(bert, on = false).bodyAsText()))
        assertEquals("Gefällt carla", own())
        store.delete(anna.id, run)
        assertEquals("im Papierkorb", HttpStatusCode.NotFound, like(bert).status)
        store.restore(anna.id, run)
        assertEquals("übersteht den Papierkorb", "Gefällt carla", own())
        db.transaction { update("UPDATE users SET locked = 1 WHERE id = ?", carla.id) }
        assertEquals("gesperrte zählen nicht", "", own())
        db.transaction { update("DELETE FROM users WHERE id = ?", carla.id) }
        assertEquals(0, db.transaction { query("SELECT COUNT(*) FROM likes") { it.getInt(1) } }.single())
    }

    @Test fun listsCarryTheRouteOnlyForThoseWhoMaySeeIt() = server {
        val csv = RunSamples.sensorRun()
        store.import(anna.id, folder.newFile().toPath().also { Files.write(it, csv.toByteArray()) })
        val record = RunParser.parse(csv.lineSequence())!!
        suspend fun own() = Json.decodeFromString<List<RunRow>>(ask(anna, "/runs").bodyAsText()).single { it.id == record.id }
        suspend fun seen(app: Boolean) = Json.decodeFromString<PersonRunsAnswer>(ask(bert, "/people/${anna.id}", app = app).bodyAsText()).runs
        val route = RouteLine.encode(RouteLine.of(record))
        assertEquals(route, own().route)
        assertTrue(route.length in 10..1000)
        for (app in listOf(false, true)) assertNull(seen(app))
        accounts.changePrivacy(anna, Audience.EVERYONE, true)
        for (app in listOf(false, true)) assertEquals(route, seen(app)!!.single { it.id == record.id }.route)
    }

    @Test fun feedMixesOwnRunsWithThoseOfFriends() = server {
        fun import(user: User, startMs: Long, seconds: Int = 900) = store.import(user.id, folder.newFile().toPath().also { Files.write(it, RunSamples.file(seconds, startMs).toByteArray()) })
        suspend fun page(user: User, app: Boolean = false, before: Long? = null) =
            Json.decodeFromString<FeedAnswer>(ask(user, "/feed" + if (before != null) "?before=$before" else "", app = app).also { assertEquals(HttpStatusCode.OK, it.status) }.bodyAsText())
        suspend fun names(user: User) = page(user).entries.map { it.person?.username to it.run.id }
        val day = 86_400_000L
        import(bert, day)
        import(anna, 2 * day)
        import(bert, 3 * day)
        import(bert, 4 * day, seconds = 30)
        import(carla, 5 * day)
        assertEquals("nur eigene, ohne kurze", listOf(null to 3 * day, null to day), names(bert))
        accounts.changePrivacy(anna, Audience.EVERYONE, true)
        accounts.changePrivacy(carla, Audience.EVERYONE, true)
        assertEquals("nur wem man folgt", 2, page(bert).entries.size)
        people.follow(bert.id, anna.id)
        assertEquals(listOf("anna" to run, null to 3 * day, "anna" to 2 * day, null to day).sortedByDescending { it.second }, names(bert))
        LikeStore(db).change(bert.id, anna.id, 2 * day, true)
        LikeStore(db).change(carla.id, bert.id, day, true)
        for (app in listOf(false, true)) {
            val rows = page(bert, app).entries.associateBy { it.run.id }
            assertEquals(1 to true, rows.getValue(2 * day).run.let { it.likes to it.liked })
            assertEquals(1 to false, rows.getValue(day).run.let { it.likes to it.liked })
            assertEquals("Europe/Berlin", rows.getValue(2 * day).timezone)
            assertEquals("America/New_York", rows.getValue(day).timezone)
            assertNull(rows.getValue(run).run.note)
            assertNull(rows.getValue(run).run.symbol)
            assertEquals(HttpStatusCode.Unauthorized, ask(null, "/feed", app = app).status)
        }
        assertTrue(Json.decodeFromString<PersonRunsAnswer>(ask(bert, "/people/${anna.id}").bodyAsText()).runs!!.single { it.id == 2 * day }.liked)
        accounts.changePrivacy(anna, Audience.ME, null)
        assertEquals("nicht mehr freigegeben", 2, page(bert).entries.size)
        accounts.changePrivacy(anna, Audience.FOLLOWERS, null)
        store.delete(anna.id, 2 * day)
        assertEquals("Papierkorb", 3, page(bert).entries.size)
        people.remove(anna.id, bert.id)
        assertEquals("kein Follower mehr", 2, page(bert).entries.size)
        assertEquals(HttpStatusCode.BadRequest, ask(bert, "/feed?before=x").status)
    }

    @Test fun feedPagesMissNothing() = server {
        accounts.changePrivacy(anna, Audience.EVERYONE, true)
        people.follow(bert.id, anna.id)
        // Jeder dritte Lauf beginnt bei beiden zur selben Zeit, auch genau an der Grenze einer Seite.
        val sample = store.list(anna.id).first().summary
        fun fill(user: User, times: List<Long>) = db.transaction {
            for (at in times) {
                val summary = Json.encodeToString(RunSummary.serializer(), sample.copy(startedAtMs = at))
                update("INSERT INTO runs (user_id, id, summary, summary_version, from_garmin, imported_at, csv_hash) VALUES (?, ?, ?, ?, 0, 0, '')", user.id, at, summary, RunSummary.VERSION)
            }
        }
        val theirs = (1L..40).map { it * 1_000_000 }
        val own = (1L..40).map { if (it % 3 == 0L || it == 31L) it * 1_000_000 else it * 1_000_000 + 500_000 }
        fill(anna, theirs)
        fill(bert, own)
        val seen = mutableListOf<Pair<Long?, Long>>()
        var before: Long? = null
        var pages = 0
        do {
            val answer = Json.decodeFromString<FeedAnswer>(ask(bert, "/feed" + if (before != null) "?before=$before" else "").bodyAsText())
            assertTrue(answer.entries.size in 1..21)
            seen += answer.entries.map { it.person?.id to it.run.id }
            before = answer.next
        } while (before != null && ++pages < 10)
        assertEquals(81, seen.size)
        assertEquals(seen.distinct(), seen)
        assertEquals(seen.map { it.second }.sortedDescending(), seen.map { it.second })
    }

    @Test fun likesFollowWhenTheAppReplacesTheWatchRun() {
        val likes = LikeStore(db)
        likes.change(bert.id, anna.id, run, true)
        // Aufzeichnung der App zum selben Lauf, 3 s später begonnen.
        val csv = (sequenceOf(RunSamples.HEADER) + RunSamples.run(1791, FitSamples.START_MS + 3000) { 3.0 }).joinToString("\n")
        store.import(anna.id, folder.newFile().toPath().also { Files.write(it, csv.toByteArray()) })
        assertEquals(mapOf(FitSamples.START_MS + 3000 to listOf("bert")), likes.names(anna.id))
    }

    @Test fun privateAccountsDecideWhoFollows() {
        fun seenBy(me: User, other: User) = people.find(me.id, other.id)!!
        assertTrue(people.follow(bert.id, anna.id)!!.let { it.requested && !it.following })
        assertTrue("noch einmal fragen nimmt nicht an", people.follow(bert.id, anna.id)!!.requested)
        assertEquals(listOf("bert"), people.all(anna.id).requests.map { it.name })
        assertEquals(emptyList<PersonAnswer>(), people.all(anna.id).followers)
        assertFalse("selbst annehmen geht nicht", people.accept(bert.id, anna.id)!!.following)
        assertTrue(people.accept(anna.id, bert.id)!!.followsMe)
        assertTrue(seenBy(bert, anna).following)
        assertFalse("gilt nur in eine Richtung", seenBy(anna, bert).following)
        people.remove(anna.id, bert.id)
        assertFalse(seenBy(bert, anna).following)
        people.accept(anna.id, bert.id)
        assertFalse("ohne Anfrage kein Follower", seenBy(anna, bert).followsMe)
        people.follow(bert.id, anna.id)
        people.unfollow(bert.id, anna.id)
        assertEquals("zurückgezogen", PeopleAnswer(emptyList(), emptyList(), emptyList()), people.all(anna.id))

        people.follow(bert.id, anna.id)
        accounts.changePrivacy(anna, null, true)
        assertTrue("offen nimmt offene Anfragen an", seenBy(bert, anna).following)
        assertTrue(people.follow(carla.id, anna.id)!!.following)
        accounts.changePrivacy(anna, null, false)
        assertTrue("wer folgt, bleibt", seenBy(carla, anna).following)
        assertNull(people.follow(anna.id, anna.id))
        assertNull(people.follow(anna.id, 99))
    }

    @Test fun lockedAndDeletedAccountsDisappear() = server {
        accounts.changePrivacy(anna, Audience.EVERYONE, true)
        people.follow(bert.id, anna.id)
        administration.setLocked(carla, anna.id, true)
        assertEquals(HttpStatusCode.NotFound, ask(bert, "/people/${anna.id}").status)
        assertEquals(HttpStatusCode.NotFound, ask(bert, "/people/${anna.id}/runs/$run").status)
        assertTrue(people.all(bert.id).following.isEmpty() && people.search(bert.id, "anna").isEmpty())
        administration.setLocked(carla, anna.id, false)
        assertEquals(1, people.all(bert.id).following.size)
        administration.delete(carla, anna.id)
        assertEquals(0, db.transaction { query("SELECT COUNT(*) FROM follows") { it.getInt(1) } }.single())
    }

    @Test fun searchFindsNameAndUsernameOnly() {
        fun search(text: String) = people.search(bert.id, text).map { it.username }
        assertEquals(listOf("anna"), search("ANN"))
        assertEquals(listOf("anna"), search("@anna"))
        assertEquals(listOf("anna"), search("änn"))
        assertEquals("Nachname", emptyList<String>(), search("geheim"))
        assertEquals("zu kurz", emptyList<String>(), search("a"))
        assertEquals("nicht man selbst", emptyList<String>(), search("bert"))
        assertEquals("kein Muster", emptyList<String>(), search("%%"))
    }

    @Test fun followingWorksOverHttp() = server {
        for (app in listOf(false, true)) {
            assertEquals(HttpStatusCode.NotFound, ask(bert, "/people/99/follow", HttpMethod.Post, app).status)
            assertTrue("\"requested\":true" in ask(bert, "/people/${anna.id}/follow", HttpMethod.Post, app).bodyAsText())
            if (app) assertTrue("\"requests\":1" in ask(anna, "", app = true).bodyAsText())
            assertTrue("\"followsMe\":true" in ask(anna, "/people/${bert.id}/follower", HttpMethod.Post, app).bodyAsText())
            assertTrue("\"followsMe\":false" in ask(anna, "/people/${bert.id}/follower", HttpMethod.Delete, app).bodyAsText())
            assertTrue("\"requested\":false" in ask(bert, "/people/${anna.id}/follow", HttpMethod.Delete, app).bodyAsText())
        }
    }

    private companion object {
        const val URL = "https://lauf.example.de"
        const val PASSWORD = "nur zum testen"
    }
}
