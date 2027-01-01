package de.lauftakt.server

import de.lauftakt.history.RunParser
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.ContentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.sql.DriverManager
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class ServerTest {
    private class TestClock(var now: Instant = Instant.parse("2026-12-31T12:00:00Z")) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = this
        override fun instant() = now
    }

    @get:Rule val folder = TemporaryFolder()
    private val clock = TestClock()
    private val db by lazy { Database(folder.root.toPath().resolve("data")) }
    private val accounts by lazy { Accounts(db, clock) }

    @After fun close() = db.close()

    private fun server(url: String = URL, block: suspend HttpClient.() -> Unit) = testApplication {
        val web = folder.root.toPath().resolve("web")
        Files.createDirectories(web.resolve("assets"))
        Files.writeString(web.resolve("index.html"), "<p>Startseite</p>")
        Files.writeString(web.resolve("assets/app-1.js"), "1")
        application { lauftakt(Config(url, folder.root.toPath(), web), accounts, Administration(db, clock), Recovery(db, clock), RunStore(db, folder.root.toPath().resolve("data"), clock), CODE, clock) }
        client.block()
    }

    private suspend fun HttpClient.send(path: String, body: String = "{}", cookie: String? = null, origin: String? = URL, address: String = "1.2.3.4"): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json)
            setBody(body)
            origin?.let { header(HttpHeaders.Origin, it) }
            cookie?.let { header(HttpHeaders.Cookie, it) }
            header(HttpHeaders.XForwardedFor, "9.9.9.9, $address")
        }

    private suspend fun HttpClient.read(path: String, cookie: String?): HttpResponse = get(path) { cookie?.let { header(HttpHeaders.Cookie, it) } }

    private fun login(name: String, password: String = PASSWORD) = """{"name":"$name","password":"$password"}"""
    private fun setup(code: String = CODE, name: String = "Jörg") = """{"code":"$code","name":"$name","password":"$PASSWORD","timezone":"Europe/Berlin"}"""
    private fun cookie(answer: HttpResponse) = answer.headers[HttpHeaders.SetCookie]!!.substringBefore(';')
    private suspend fun devices(client: HttpClient, cookie: String) = Json.decodeFromString<List<DeviceAnswer>>(client.read("/api/me/devices", cookie).bodyAsText())

    @Test fun firstAdminNeedsTheCodeAndIsUnique() = server {
        assertTrue(get("/api/status").bodyAsText().contains("\"setupNeeded\":true"))
        assertEquals(HttpStatusCode.Forbidden, send("/api/setup", setup("falsch")).status)
        assertFalse(accounts.hasUsers())
        val done = send("/api/setup", setup())
        assertEquals("""{"name":"jörg","admin":true,"timezone":"Europe/Berlin","firstName":"","lastName":"","picture":0,"privacy":{"runs":"me","open":false,"picture":"me","bio":"me"},"bio":""}""", done.bodyAsText())
        assertEquals(HttpStatusCode.OK, read("/api/me", cookie(done)).status)
        assertEquals(HttpStatusCode.Conflict, send("/api/setup", setup(name = "zweiter")).status)
        assertNull(accounts.createFirstAdmin("zweiter", PASSWORD, "UTC"))
        assertTrue(get("/api/status").bodyAsText().contains("\"setupNeeded\":false"))
    }

    @Test fun badInputIsExplained() = server {
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/setup", setup().replace(PASSWORD, "kurz")).status)
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/setup", setup(name = "a b")).status)
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/setup", setup().replace("Europe/Berlin", "Mond")).status)
        for (bad in listOf("", "{", "[]", """{"name":1}""")) assertEquals(bad, HttpStatusCode.BadRequest, send("/api/login", bad).status)
        assertEquals(HttpStatusCode.PayloadTooLarge, send("/api/login", login("a".repeat(100_000))).status)
        assertFalse(accounts.hasUsers())
    }

    @Test fun loginSetsSafeCookieAndRevealsNothing() = server {
        accounts.createUser("anna", PASSWORD, "UTC", Role.USER)
        val good = send("/api/login", login(" Anna "))
        assertEquals(HttpStatusCode.OK, good.status)
        val cookie = good.headers[HttpHeaders.SetCookie]!!
        for (part in listOf("__Host-lauftakt=", "Secure", "HttpOnly", "SameSite=Lax", "Path=/")) assertTrue(cookie, part in cookie)
        val wrong = send("/api/login", login("anna", "falschfalsch"))
        val unknown = send("/api/login", login("berta"))
        assertEquals(HttpStatusCode.Unauthorized, wrong.status)
        assertEquals(wrong.status to wrong.bodyAsText(), unknown.status to unknown.bodyAsText())
        val stored = db.transaction { query("SELECT token_hash || password_hash FROM sessions JOIN users ON users.id = user_id") { it.getString(1) } }.single()
        assertFalse(cookie(good).substringAfter('=') in stored || PASSWORD in stored)
    }

    @Test fun everythingElseNeedsLoginAndOwnOrigin() = server {
        val token = accounts.startSession(accounts.createUser("anna", PASSWORD, "UTC", Role.USER), "Test")
        val cookie = "__Host-lauftakt=$token"
        for (path in listOf("/api/me", "/api/me/devices")) {
            assertEquals(path, HttpStatusCode.Unauthorized, read(path, null).status)
            assertEquals(path, HttpStatusCode.Unauthorized, read(path, "__Host-lauftakt=erfunden").status)
            assertEquals(path, HttpStatusCode.OK, read(path, cookie).status)
        }
        assertEquals(HttpStatusCode.Unauthorized, send("/api/logout").status)
        assertEquals(HttpStatusCode.Unauthorized, send("/api/me/password", """{"current":"a","new":"b"}""").status)
        for (origin in listOf(null, "https://boese.example", "null")) {
            assertEquals(HttpStatusCode.Forbidden, send("/api/logout", cookie = cookie, origin = origin).status)
            assertEquals(HttpStatusCode.Forbidden, send("/api/login", login("anna"), origin = origin).status)
        }
        assertEquals(HttpStatusCode.NoContent, send("/api/logout", cookie = cookie).status)
        assertEquals(HttpStatusCode.Unauthorized, read("/api/me", cookie).status)
    }

    @Test fun usersCannotTouchForeignDevices() = server {
        accounts.createUser("anna", PASSWORD, "UTC", Role.USER)
        accounts.createUser("bert", PASSWORD, "UTC", Role.ADMIN)
        val anna = cookie(send("/api/login", login("anna")))
        val bert = cookie(send("/api/login", login("bert")))
        val device = devices(this, anna).single()
        assertTrue(device.current)
        suspend fun end(cookie: String) = delete("/api/me/devices/${device.id}") { header(HttpHeaders.Cookie, cookie); header(HttpHeaders.Origin, URL) }.status
        assertEquals(HttpStatusCode.NotFound, end(bert))
        assertEquals(HttpStatusCode.OK, read("/api/me", anna).status)
        assertEquals(HttpStatusCode.NoContent, end(anna))
        assertEquals(HttpStatusCode.Unauthorized, read("/api/me", anna).status)
    }

    @Test fun newPasswordEndsOtherSessions() = server {
        accounts.createUser("anna", PASSWORD, "UTC", Role.USER)
        val here = cookie(send("/api/login", login("anna")))
        val other = cookie(send("/api/login", login("anna")))
        fun change(current: String, new: String) = """{"current":"$current","new":"$new"}"""
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/me/password", change("falsch", "ganz neues wort"), here).status)
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/me/password", change(PASSWORD, "kurz"), here).status)
        assertEquals(HttpStatusCode.OK, read("/api/me", other).status)
        assertEquals(HttpStatusCode.NoContent, send("/api/me/password", change(PASSWORD, "ganz neues wort"), here).status)
        assertEquals(HttpStatusCode.OK, read("/api/me", here).status)
        assertEquals(HttpStatusCode.Unauthorized, read("/api/me", other).status)
        assertEquals(HttpStatusCode.Unauthorized, send("/api/login", login("anna")).status)
        assertEquals(HttpStatusCode.OK, send("/api/login", login("anna", "ganz neues wort")).status)
    }

    @Test fun guessingIsLimitedPerAddress() = server {
        accounts.createUser("anna", PASSWORD, "UTC", Role.USER)
        repeat(10) { assertEquals(HttpStatusCode.Unauthorized, send("/api/login", login("anna", "falschfalsch")).status) }
        assertEquals(HttpStatusCode.TooManyRequests, send("/api/login", login("anna")).status)
        assertEquals("andere Adressen bleiben frei", HttpStatusCode.OK, send("/api/login", login("anna"), address = "5.6.7.8").status)
        clock.now += Duration.ofMinutes(16)
        assertEquals(HttpStatusCode.OK, send("/api/login", login("anna")).status)
    }

    @Test fun sessionsExpireUnlessUsedAndLockedUsersAreOut() {
        val anna = accounts.createUser("anna", PASSWORD, "UTC", Role.USER)
        val used = accounts.startSession(anna, "a")
        val unused = accounts.startSession(anna, "b")
        clock.now += Duration.ofDays(20)
        assertTrue(accounts.session(used)!!.renewed)
        assertFalse(accounts.session(used)!!.renewed)
        clock.now += Duration.ofDays(20)
        assertNull(accounts.session(unused))
        assertEquals("anna", accounts.session(used)!!.user.name)
        db.transaction { update("UPDATE users SET locked = 1") }
        assertNull(accounts.session(used))
        assertNull(accounts.login("anna", PASSWORD))
    }

    @Test fun realNameIsOptionalAndOnlyForDisplay() = server {
        val cookie = cookie(send("/api/setup", setup().dropLast(1) + ""","firstName":" Jörg ","lastName":"von  Berg"}"""))
        assertTrue(""""name":"jörg",""" in read("/api/me", cookie).bodyAsText())
        assertTrue(""""firstName":"Jörg","lastName":"von Berg"""" in read("/api/me", cookie).bodyAsText())
        fun name(first: String, last: String = "") = """{"firstName":"$first","lastName":"$last"}"""
        assertEquals(HttpStatusCode.Unauthorized, send("/api/me/name", name("X")).status)
        for (bad in listOf("x".repeat(61), "a\\u0000b")) assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/me/name", name(bad), cookie).status)
        assertTrue(""""firstName":"Jo"""" in send("/api/me/name", name("Jo"), cookie).bodyAsText())
        assertEquals("anmelden geht nur mit dem Benutzernamen", HttpStatusCode.Unauthorized, send("/api/login", login("Jo")).status)
        assertTrue(""""firstName":"Jo","lastName":""""" in send("/api/login", login("jörg")).bodyAsText())
        send("/api/admin/invites", "{}", cookie)
        assertTrue(""""createdBy":"Jo"""" in read("/api/admin", cookie).bodyAsText())
        assertTrue(""""firstName":""""" in send("/api/me/name", name(" "), cookie).bodyAsText())
        assertTrue(""""createdBy":"jörg"""" in read("/api/admin", cookie).bodyAsText())
    }

    @Test fun timezoneCanBeChanged() = server {
        val cookie = cookie(send("/api/setup", setup()))
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/me/timezone", """{"timezone":"Mond/Krater"}""", cookie).status)
        assertTrue("Asia/Tokyo" in send("/api/me/timezone", """{"timezone":"Asia/Tokyo"}""", cookie).bodyAsText())
        assertTrue("Asia/Tokyo" in read("/api/me", cookie).bodyAsText())
    }

    @Test fun bioIsCleanedAndLimited() = server {
        accounts.createUser("anna", "nur zum testen", "UTC", Role.USER)
        val anna = cookie(send("/api/login", login("anna")))
        suspend fun save(bio: String) = send("/api/me/bio", Json.encodeToString(mapOf("bio" to bio)), anna)
        suspend fun bio() = Json.decodeFromString<UserAnswer>(read("/api/me", anna).bodyAsText()).bio
        assertEquals(HttpStatusCode.OK, save("  Läuft\r\ngern  \n\n\n\nim\tWald\u0000\u202e 🏃‍♀️<b> ").status)
        assertEquals("Läuft\ngern\n\nim Wald 🏃‍♀️<b>", bio())
        assertEquals(HttpStatusCode.UnprocessableEntity, save("x".repeat(151)).status)
        assertEquals("Läuft\ngern\n\nim Wald 🏃‍♀️<b>", bio())
        assertEquals(HttpStatusCode.OK, save("x".repeat(150) + "  ").status)
        assertEquals(150, bio().length)
        save("")
        assertEquals("", bio())
        assertEquals(HttpStatusCode.Unauthorized, send("/api/me/bio", """{"bio":"x"}""").status)
    }

    @Test fun privacyStartsStrictAndChangesOnlyWhatIsSent() = server {
        val admin = cookie(send("/api/setup", setup()))
        accounts.createUser("anna", PASSWORD, "Europe/Berlin", Role.USER)
        val anna = cookie(send("/api/login", login("anna")))
        fun privacy(runs: String, open: Boolean, picture: String = "me") = """"privacy":{"runs":"$runs","open":$open,"picture":"$picture","bio":"me"}"""
        assertTrue(privacy("me", false) in read("/api/me", anna).bodyAsText())
        assertEquals(HttpStatusCode.Unauthorized, send("/api/me/privacy", """{"open":true}""").status)
        assertTrue(privacy("followers", false) in send("/api/me/privacy", """{"runs":"followers"}""", anna).bodyAsText())
        assertTrue(privacy("followers", true) in send("/api/me/privacy", """{"open":true}""", anna).bodyAsText())
        assertTrue(privacy("followers", true) in send("/api/me/privacy", "{}", anna).bodyAsText())
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/me/privacy", """{"runs":"world","open":false}""", anna).status)
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/me/privacy", """{"runs":"me","picture":"world"}""", anna).status)
        assertTrue("nichts davon übernommen", privacy("followers", true) in read("/api/me", anna).bodyAsText())
        assertTrue(privacy("followers", true, "everyone") in send("/api/me/privacy", """{"picture":"everyone"}""", anna).bodyAsText())
        assertTrue("auch nach erneutem Anmelden", privacy("followers", true, "everyone") in send("/api/login", login("anna")).bodyAsText())
        assertTrue("andere Konten bleiben, wie sie sind", privacy("me", false) in read("/api/me", admin).bodyAsText())
    }

    @Test fun ownAccountCanBeDeletedButNotTheLastAdmin() = server {
        val admin = cookie(send("/api/setup", setup()))
        fun confirm(text: String) = """{"confirmation":"$text"}"""
        assertTrue("einzige Admin" in send("/api/me/delete", confirm(PASSWORD), admin).bodyAsText())
        val anna = accounts.createUser("anna", PASSWORD, "Europe/Berlin", Role.USER)
        val files = java.nio.file.Files.createDirectories(folder.root.toPath().resolve("data/runs/${anna.id}"))
        val cookie = cookie(send("/api/login", login("anna")))
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/me/delete", confirm("anna"), cookie).status)
        assertEquals(HttpStatusCode.NoContent, send("/api/me/delete", confirm(PASSWORD), cookie).status)
        assertEquals(HttpStatusCode.Unauthorized, read("/api/me", cookie).status)
        assertEquals(HttpStatusCode.Unauthorized, send("/api/login", login("anna")).status)
        assertFalse(java.nio.file.Files.exists(files))
        assertEquals(HttpStatusCode.OK, read("/api/me", admin).status)
        // Ohne Passwort, etwa nur über Authentik angemeldet: der eigene Name bestätigt.
        val bert = accounts.createUser("bert", PASSWORD, "Europe/Berlin", Role.USER)
        db.transaction { update("UPDATE users SET password_hash = NULL WHERE id = ?", bert.id) }
        val session = "lauftakt=${accounts.startSession(bert, "Test")}".let { if (admin.startsWith("__Host-")) "__Host-$it" else it }
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/me/delete", confirm("anna"), session).status)
        assertEquals(HttpStatusCode.NoContent, send("/api/me/delete", confirm(" Bert "), session).status)
    }

    @Test fun forgottenPasswordCanBeReset() {
        val anna = accounts.createUser("anna", PASSWORD, "UTC", Role.USER)
        val token = accounts.startSession(anna, "a")
        assertNull(accounts.resetPassword("berta"))
        val new = accounts.resetPassword("Anna")!!
        assertNull(accounts.session(token))
        assertNull(accounts.login("anna", PASSWORD))
        assertEquals(anna, accounts.login("anna", new))
    }

    @Test fun webAppAnswersUnknownPagesButNotUnknownApi() = server {
        for (path in listOf("/", "/runs/5")) assertEquals("<p>Startseite</p>", get(path).bodyAsText())
        val page = get("/")
        assertTrue(page.headers["Content-Security-Policy"]!!.contains("default-src 'self'"))
        assertEquals("no-cache", page.headers[HttpHeaders.CacheControl])
        assertTrue(get("/assets/app-1.js").headers[HttpHeaders.CacheControl]!!.contains("max-age=31536000"))
        assertEquals(HttpStatusCode.NotFound, get("/api/unbekannt").status)
        assertEquals(HttpStatusCode.NotFound, get("/assets/weg.js").status)
        assertEquals("no-store", get("/api/status").headers[HttpHeaders.CacheControl])
        assertEquals("""{"status":"ok"}""", get("/health").bodyAsText())
        assertEquals(HttpStatusCode.OK, head("/").status)
        assertFalse(get("/../data/lauftakt.db").bodyAsText().contains("SQLite"))
    }

    @Test fun plainHttpWorksOnlyLocally() {
        assertEquals("https://lauf.example.de", Config.parseOrigin(" https://Lauf.example.de/ "))
        assertEquals("https://lauf.example.de", Config.parseOrigin("https://lauf.example.de:443"))
        assertEquals("http://localhost:8080", Config.parseOrigin("http://localhost:8080"))
        for (bad in listOf("", "lauf.example.de", "http://lauf.example.de", "https://a.de/pfad", "https://a:b@a.de", "ftp://a.de")) {
            assertThrows(bad, ConfigException::class.java) { Config.parseOrigin(bad) }
        }
        server("http://localhost:8080") {
            accounts.createUser("anna", PASSWORD, "UTC", Role.USER)
            val cookie = send("/api/login", login("anna"), origin = "http://localhost:8080").headers[HttpHeaders.SetCookie]!!
            assertTrue(cookie, cookie.startsWith("lauftakt=") && "Secure" !in cookie)
        }
    }

    @Test fun databaseSurvivesRestartAndRefusesNewerVersions() {
        val directory = folder.newFolder("alt").toPath()
        Database(directory).use {
            Accounts(it).createUser("anna", PASSWORD, "UTC", Role.USER)
            val files = directory.toFile().listFiles()!!.map { file -> file.toPath() }
            assertTrue("$files", files.size > 1 && files.all { file -> PosixFilePermissions.toString(Files.getPosixFilePermissions(file)) == "rw-------" })
        }
        Database(directory).use { assertEquals("anna", Accounts(it).login("anna", PASSWORD)!!.name) }
        DriverManager.getConnection("jdbc:sqlite:${directory.resolve("lauftakt.db")}").use { it.update("PRAGMA user_version = 99") }
        assertThrows(ConfigException::class.java) { Database(directory) }
    }

    @Test fun failedTransactionChangesNothing() {
        assertThrows(IllegalStateException::class.java) {
            db.transaction {
                update("INSERT INTO users (name, role, timezone, created_at) VALUES ('x', 'user', 'UTC', 1)")
                error("Abbruch")
            }
        }
        assertFalse(accounts.hasUsers())
    }

    @Test fun devicesAreRecognizable() {
        assertEquals("Firefox auf Linux", deviceName("Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0"))
        assertEquals("Chrome auf Android", deviceName("Mozilla/5.0 (Linux; Android 16; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"))
        assertEquals("Safari auf iPhone", deviceName("Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"))
        assertEquals("Unbekannter Browser", deviceName(""))
    }

    /** Der gemeinsame Code samt org.json steht auf dem Server zur Verfügung. */
    @Test fun sharedCodeIsAvailable() {
        assertNull(RunParser.parse(emptySequence()))
        assertEquals("""{"b":1,"a":2}""", org.json.JSONObject().put("b", 1).put("a", 2).toString())
    }

    private companion object {
        const val URL = "https://lauf.example.de"
        const val CODE = "abcd-efgh-jkmn-pqrs"
        const val PASSWORD = "nur zum testen"
    }
}
