package de.lauftakt.server

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import de.lauftakt.RunSamples
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date

class AdminTest {
    private class TestClock(var now: Instant = Instant.now()) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = this
        override fun instant() = now
    }

    @get:Rule val folder = TemporaryFolder()
    private val clock = TestClock()
    private val data by lazy { folder.root.toPath().resolve("data") }
    private val db by lazy { Database(data) }
    private val accounts by lazy { Accounts(db, clock) }
    private val administration by lazy { Administration(db, clock) }
    private val store by lazy { RunStore(db, data, clock) }
    private val provider by lazy { FakeProvider() }
    private val admin by lazy { accounts.createUser("chef", PASSWORD, "Europe/Berlin", Role.ADMIN) }

    @After fun close() {
        db.close()
        provider.close()
    }

    private fun server(oidc: OidcConfig? = null, block: suspend HttpClient.() -> Unit) = testApplication {
        application { lauftakt(Config(URL, data, null, oidc = oidc), accounts, administration, Recovery(db, clock), store, "code", clock) }
        createClient { followRedirects = false }.block()
    }

    private fun cookie(user: User, oidc: Boolean = false) = "__Host-lauftakt=${accounts.startSession(user, "Test", oidc)}"

    private suspend fun HttpClient.send(path: String, body: String? = "{}", cookie: String? = null, method: HttpMethod = HttpMethod.Post): HttpResponse = request(path) {
        this.method = method
        contentType(ContentType.Application.Json)
        body?.let { setBody(it) }
        header(HttpHeaders.Origin, URL)
        cookie?.let { header(HttpHeaders.Cookie, it) }
    }

    private suspend fun HttpClient.read(path: String, cookie: String? = null) = get(path) { cookie?.let { header(HttpHeaders.Cookie, it) } }
    private suspend fun HttpClient.overview(cookie: String) = Json.decodeFromString<AdminAnswer>(read("/api/admin", cookie).bodyAsText())
    private fun cookies(answer: HttpResponse) = answer.headers.getAll(HttpHeaders.SetCookie).orEmpty().map { it.substringBefore(';') }.filterNot { it.endsWith("=") }
    private fun login(name: String, password: String) = """{"name":"$name","password":"$password"}"""

    /** Alles, was ein Browser tut; liefert Zieladresse und Sitzung. */
    private suspend fun HttpClient.enter(start: HttpResponse? = null, session: String? = null): Pair<String, String?> {
        val begun = start ?: send("/api/oidc/login", """{"timezone":"Europe/Berlin"}""")
        assertEquals(HttpStatusCode.OK, begun.status)
        val request = FakeProvider.parameters(Json.decodeFromString<RedirectAnswer>(begun.bodyAsText()).url.substringAfter('?'))
        assertEquals("$URL/api/oidc/callback", request["redirect_uri"])
        val back = read("/api/oidc/callback?code=${provider.authorize(request)}&state=${request["state"]}", (cookies(begun) + listOfNotNull(session)).joinToString("; "))
        assertEquals(HttpStatusCode.Found, back.status)
        return back.headers[HttpHeaders.Location]!! to cookies(back).singleOrNull { it.startsWith("__Host-lauftakt=") }
    }

    @Test fun everyAdminAddressIsClosedToOthers() = server {
        val anna = cookie(accounts.createUser("anna", PASSWORD, "UTC", Role.USER))
        val id = admin.id
        val calls = listOf(
            HttpMethod.Get to "", HttpMethod.Post to "/users", HttpMethod.Post to "/users/$id/lock", HttpMethod.Post to "/users/$id/admin",
            HttpMethod.Post to "/users/$id/logout", HttpMethod.Post to "/users/$id/password", HttpMethod.Delete to "/users/$id",
            HttpMethod.Post to "/invites", HttpMethod.Delete to "/invites/1", HttpMethod.Post to "/password-login",
        )
        for ((method, path) in calls) {
            val body = if (method == HttpMethod.Get) null else """{"on":true,"name":"neu"}"""
            assertEquals("$method $path", HttpStatusCode.Unauthorized, send("/api/admin$path", body, null, method).status)
            assertEquals("$method $path", HttpStatusCode.Forbidden, send("/api/admin$path", body, anna, method).status)
        }
        assertEquals(2, administration.users().size)
        assertEquals(emptyList<LogEntry>(), administration.log())
        assertEquals(HttpStatusCode.OK, read("/api/admin", cookie(admin)).status)
    }

    @Test fun adminManagesAccounts() = server {
        val chef = cookie(admin)
        val password = Json.decodeFromString<NewPasswordAnswer>(send("/api/admin/users", """{"name":"Bert"}""", chef).bodyAsText()).password
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/admin/users", """{"name":"bert"}""", chef).status)
        val answer = send("/api/login", login("bert", password))
        assertEquals("""{"name":"bert","admin":false,"timezone":"Europe/Berlin","firstName":"","lastName":"","picture":0,"privacy":{"runs":"me","open":false,"picture":"me","bio":"me"},"bio":""}""", answer.bodyAsText())
        val bert = cookies(answer).single()
        val id = overview(chef).users.single { it.name == "bert" }.also { assertEquals(1, it.devices); assertNotNull(it.lastSeen); assertFalse(it.self) }.id

        assertEquals(HttpStatusCode.NoContent, send("/api/admin/users/$id/admin", """{"on":true}""", chef).status)
        assertEquals("gilt sofort", HttpStatusCode.OK, read("/api/admin", bert).status)
        administration.invite(accounts.session(bert.substringAfter('='))!!.user)
        assertEquals(HttpStatusCode.NoContent, send("/api/admin/users/$id/admin", """{"on":false}""", chef).status)
        assertEquals(HttpStatusCode.Forbidden, read("/api/admin", bert).status)
        assertEquals("seine Einladungen enden mit", emptyList<Invite>(), administration.invites())

        assertEquals(HttpStatusCode.NoContent, send("/api/admin/users/$id/lock", """{"on":true}""", chef).status)
        assertEquals(HttpStatusCode.Unauthorized, read("/api/me", bert).status)
        assertEquals(HttpStatusCode.Unauthorized, send("/api/login", login("bert", password)).status)
        send("/api/admin/users/$id/lock", """{"on":false}""", chef)
        assertEquals("alte Sitzungen bleiben beendet", HttpStatusCode.Unauthorized, read("/api/me", bert).status)

        val new = Json.decodeFromString<NewPasswordAnswer>(send("/api/admin/users/$id/password", null, chef).bodyAsText()).password
        assertEquals(HttpStatusCode.Unauthorized, send("/api/login", login("bert", password)).status)
        val again = cookies(send("/api/login", login("bert", new))).single()
        assertEquals(HttpStatusCode.NoContent, send("/api/admin/users/$id/logout", null, chef).status)
        assertEquals(HttpStatusCode.Unauthorized, read("/api/me", again).status)
        assertEquals("„bert“ ist jetzt Admin", overview(chef).log.single { "ist jetzt Admin" in it.action }.action)
        assertTrue(overview(chef).log.none { password in it.action || new in it.action })
    }

    @Test fun ownAccountIsSafeSoAnAdminRemains() = server {
        val chef = cookie(admin)
        for ((path, body) in listOf("lock" to """{"on":true}""", "admin" to """{"on":false}""", "password" to null, "logout" to null)) {
            assertEquals(path, HttpStatusCode.UnprocessableEntity, send("/api/admin/users/${admin.id}/$path", body, chef).status)
        }
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/admin/users/${admin.id}", null, chef, HttpMethod.Delete).status)
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/admin/users/99", null, chef, HttpMethod.Delete).status)
        // Zwei Admins entfernen sich gleichzeitig: Der zweite hat die Rolle beim Ausführen schon verloren.
        val other = accounts.createUser("zweite", PASSWORD, "UTC", Role.ADMIN)
        administration.setRole(admin, other.id, Role.USER)
        assertThrows(InvalidInput::class.java) { administration.setRole(other, admin.id, Role.USER) }
    }

    @Test fun deletedAccountsLeaveNothingBehind() = server {
        val chef = cookie(admin)
        val bert = accounts.createUser("bert", PASSWORD, "UTC", Role.USER)
        fun import(user: User) = store.import(user.id, folder.newFile().toPath().also { Files.writeString(it, RunSamples.file(900, 1_000_000)) })
        import(bert)
        assertTrue(overview(chef).users.single { it.name == "bert" }.bytes > 0)
        assertEquals(HttpStatusCode.NoContent, send("/api/admin/users/${bert.id}", null, chef, HttpMethod.Delete).status)
        assertFalse(Files.exists(data.resolve("runs/${bert.id}")))
        assertThrows(InvalidInput::class.java) { import(bert) }
        assertFalse(Files.exists(data.resolve("runs/${bert.id}")))
        val next = accounts.createUser("bert", PASSWORD, "UTC", Role.USER)
        assertTrue("Nummern kommen nie wieder vor", next.id > bert.id)
        assertEquals(emptyList<StoredRun>(), store.list(next.id))
    }

    @Test fun inviteWorksOnceAndExpires() = server {
        val chef = cookie(admin)
        suspend fun invite() = Json.decodeFromString<NewInviteAnswer>(send("/api/admin/invites", "{}", chef).bodyAsText()).url!!.also { assertTrue(it.startsWith("$URL/invite#")) }.substringAfter('#')
        fun accept(token: String, name: String = "carla") = """{"token":"$token","name":"$name","password":"$PASSWORD","timezone":"UTC"}"""
        val token = invite()
        assertEquals(HttpStatusCode.NoContent, send("/api/invite", """{"token":"$token"}""").status)
        assertEquals(HttpStatusCode.NotFound, send("/api/invite", """{"token":"erfunden"}""").status)
        assertEquals("vergebener Name verbraucht sie nicht", HttpStatusCode.UnprocessableEntity, send("/api/invite/accept", accept(token, "chef")).status)
        val done = send("/api/invite/accept", accept(token))
        assertEquals("""{"name":"carla","admin":false,"timezone":"UTC","firstName":"","lastName":"","picture":0,"privacy":{"runs":"me","open":false,"picture":"me","bio":"me"},"bio":""}""", done.bodyAsText())
        assertEquals(HttpStatusCode.OK, read("/api/me", cookies(done).single()).status)
        assertEquals(HttpStatusCode.NotFound, send("/api/invite/accept", accept(token, "dora")).status)

        val old = invite()
        clock.now += Duration.ofDays(8)
        assertEquals(HttpStatusCode.NotFound, send("/api/invite/accept", accept(old, "dora")).status)
        val later = cookie(admin)
        val revoked = Json.decodeFromString<NewInviteAnswer>(send("/api/admin/invites", "{}", later).bodyAsText()).url!!.substringAfter('#')
        send("/api/admin/invites/${overview(later).invites.single().id}", null, later, HttpMethod.Delete)
        assertEquals(HttpStatusCode.NotFound, send("/api/invite", """{"token":"$revoked"}""").status)
    }

    @Test fun firstLoginCreatesAccountAndLaterOnesFindIt() = server(provider.config) {
        admin
        assertTrue(read("/api/status").bodyAsText().contains("\"oidc\":\"Single Sign-on\""))
        val (page, session) = enter()
        assertEquals("/", page)
        assertEquals("""{"name":"alex","admin":false,"timezone":"Europe/Berlin","firstName":"","lastName":"","picture":0,"privacy":{"runs":"me","open":false,"picture":"me","bio":"me"},"bio":""}""", read("/api/me", session).bodyAsText())
        assertEquals(OwnLoginAnswer(hasPassword = false, linked = true), Json.decodeFromString<OwnLoginAnswer>(read("/api/me/login", session).bodyAsText()))
        provider.name = "umbenannt"
        assertEquals(read("/api/me", session).bodyAsText(), read("/api/me", enter().second).bodyAsText())
        assertEquals("ohne Passwort keine Anmeldung damit", HttpStatusCode.Unauthorized, send("/api/login", login("alex", "")).status)

        // Ein anderer mit demselben Namen bekommt ein eigenes Konto, nicht das vorhandene.
        provider.subject = "2"
        provider.name = "Chef"
        assertTrue(read("/api/me", enter().second).bodyAsText().contains("\"name\":\"chef-2\""))
        provider.subject = "3"
        provider.name = "a b/c@example.de"
        assertTrue(read("/api/me", enter().second).bodyAsText().contains("\"name\":\"a-b-c\""))
        provider.subject = "4"
        provider.name = null
        assertTrue(read("/api/me", enter().second).bodyAsText().contains("\"name\":\"nutzer\""))
    }

    @Test fun nameOfTheProviderIsShown() = server(provider.config.copy(label = "Keycloak")) {
        admin
        assertTrue("\"oidc\":\"Keycloak\"" in read("/api/status").bodyAsText())
    }

    @Test fun otherProvidersWorkToo() {
        // Secret nur im Inhalt der Anfrage, Gruppen nur auf Nachfrage und einzeln, kein Benutzername.
        provider.extra = ""","token_endpoint_auth_methods_supported":["client_secret_post"],"scopes_supported":["openid","profile","groups"]"""
        provider.secretInBody = true
        provider.nameClaim = "name"
        provider.name = "Alex Muster"
        provider.groups = "chefs"
        server(provider.config.copy(adminGroup = "chefs")) {
            admin
            assertEquals("/", enter().first)
            assertEquals("openid profile groups", provider.scope)
            assertEquals(Role.ADMIN, administration.users().single { it.user.name == "alex-muster" }.user.role)
        }
        // Der Benutzername geht vor, auch wenn er nur in den Nutzerdaten steht.
        provider.subject = "2"
        provider.nameClaim = "preferred_username"
        provider.name = "alex"
        provider.claimsInToken = false
        provider.tamper = { it.claim("name", "Alex Muster") }
        server(provider.config) {
            admin
            assertTrue("\"name\":\"alex\"" in read("/api/me", enter().second).bodyAsText())
        }
        provider.claimsInToken = true
        provider.tamper = {}
        // Ohne Gruppe für Admins fragt der Server auch nicht danach.
        server(provider.config) {
            assertEquals("/", enter().first)
            assertEquals("openid profile", provider.scope)
        }
        // Nennt der Anbieter beide Wege, gilt der im Kopf der Anfrage.
        provider.extra = ""","token_endpoint_auth_methods_supported":["client_secret_post","client_secret_basic"]"""
        provider.secretInBody = false
        server(provider.config.copy(adminGroup = "chefs")) {
            assertEquals("/", enter().first)
            assertEquals("openid profile", provider.scope)
        }
    }

    @Test fun lockedAndUnknownPeopleStayOut() {
        server(provider.config) {
            assertEquals("das erste Konto braucht den Einrichtungscode", "/?error=no-account" to null, enter())
            admin
            enter()
            administration.setLocked(admin, administration.users().single { it.user.name == "alex" }.user.id, true)
            assertEquals("/?error=locked" to null, enter())
        }
        server(provider.config.copy(createUsers = false)) {
            provider.subject = "neu"
            assertEquals("/?error=no-account" to null, enter())
        }
        server {
            assertEquals(HttpStatusCode.NotFound, send("/api/oidc/login", """{"timezone":"UTC"}""").status)
        }
    }

    @Test fun groupDecidesWhoIsAdmin() = server(provider.config.copy(adminGroup = "lauf-admins")) {
        admin
        fun role() = administration.users().single { it.user.name == "alex" }.user.role
        provider.groups = listOf("andere", "lauf-admins")
        enter()
        assertEquals(Role.ADMIN, role())
        provider.groups = null
        enter()
        assertEquals("ohne Angabe bleibt die Rolle", Role.ADMIN, role())
        provider.groups = emptyList<String>()
        enter()
        assertEquals(Role.USER, role())
        provider.claimsInToken = false
        provider.groups = listOf("lauf-admins")
        enter()
        assertEquals("Gruppen stehen nur in den Nutzerdaten", Role.ADMIN, role())
        administration.setRole(administration.users().single { it.user.name == "alex" }.user, admin.id, Role.USER)
        provider.groups = emptyList<String>()
        enter()
        assertEquals("der letzte Admin bleibt", Role.ADMIN, role())
    }

    @Test fun forgedAnswersAreRejected() = server(provider.config) {
        admin
        val failed = "/?error=failed" to null
        val good = provider.signingKey
        for ((name, tamper) in mapOf<String, (com.nimbusds.jwt.JWTClaimsSet.Builder) -> Unit>(
            "Nonce" to { it.claim("nonce", "andere") }, "Empfänger" to { it.audience("andere-app") }, "Anbieter" to { it.issuer("https://boese.example/") },
            "abgelaufen" to { it.expirationTime(Date(System.currentTimeMillis() - 3_600_000)) },
        )) {
            provider.tamper = tamper
            assertEquals(name, failed, enter())
        }
        provider.tamper = {}
        provider.signingKey = RSAKeyGenerator(2048).keyID("1").generate()
        assertEquals("fremder Schlüssel", failed, enter())
        provider.signingKey = good
        provider.algorithm = JWSAlgorithm.HS256
        assertEquals("mit dem Client Secret unterschrieben", "/", enter().first)
        assertEquals(2, administration.users().size)
    }

    @Test fun answerFitsOnlyTheBrowserThatAsked() = server(provider.config) {
        admin
        val begun = send("/api/oidc/login", """{"timezone":"UTC"}""")
        val request = FakeProvider.parameters(Json.decodeFromString<RedirectAnswer>(begun.bodyAsText()).url.substringAfter('?'))
        val own = cookies(begun).single()
        assertTrue(begun.headers[HttpHeaders.SetCookie]!!.contains("HttpOnly"))
        val code = provider.authorize(request)
        suspend fun back(state: String?, cookie: String?) = read("/api/oidc/callback?code=$code&state=$state", cookie).headers[HttpHeaders.Location]
        assertEquals("/?error=expired", back(request["state"], null))
        assertEquals("/?error=expired", back("falsch", own))
        assertEquals("nach einem Fehlversuch verbraucht", "/?error=expired", back(request["state"], own))

        val slow = send("/api/oidc/login", """{"timezone":"UTC"}""")
        clock.now += Duration.ofMinutes(11)
        assertEquals("/?error=expired" to null, enter(slow))
        val declined = send("/api/oidc/login", """{"timezone":"UTC"}""")
        val state = FakeProvider.parameters(Json.decodeFromString<RedirectAnswer>(declined.bodyAsText()).url.substringAfter('?'))["state"]
        assertEquals("/?error=denied", read("/api/oidc/callback?error=access_denied&state=$state", cookies(declined).single()).headers[HttpHeaders.Location])
        assertEquals(1, administration.users().size)
    }

    @Test fun existingAccountIsLinkedOnlyWithPassword() = server(provider.config) {
        val chef = cookie(admin)
        fun password(text: String) = """{"password":"$text"}"""
        assertEquals(HttpStatusCode.Unauthorized, send("/api/me/oidc", password(PASSWORD)).status)
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/me/oidc", password("falschfalsch"), chef).status)
        // Der Rückweg gilt nur in derselben Sitzung.
        assertEquals("/account?error=expired", enter(send("/api/me/oidc", password(PASSWORD), chef)).first)
        assertFalse(administration.isLinked(admin))
        assertEquals("/account", enter(send("/api/me/oidc", password(PASSWORD), chef), chef).first)
        assertTrue(administration.isLinked(admin))
        assertTrue(read("/api/me", enter().second).bodyAsText().contains("\"name\":\"chef\""))

        val anna = cookie(accounts.createUser("anna", PASSWORD, "UTC", Role.USER))
        assertEquals("schon mit einem anderen Konto verknüpft", "/account?error=taken", enter(send("/api/me/oidc", password(PASSWORD), anna), anna).first)
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/me/oidc/remove", password("falschfalsch"), chef).status)
        assertEquals(HttpStatusCode.NoContent, send("/api/me/oidc/remove", password(PASSWORD), chef).status)
        assertFalse(administration.isLinked(admin))
    }

    @Test fun passwordsCanBeTurnedOffWithoutLockingOut() {
        val withPassword = cookie(admin)
        server(provider.config) {
            assertEquals(HttpStatusCode.Conflict, send("/api/admin/password-login", """{"on":false}""", withPassword).status)
            administration.link(admin, Person(provider.issuer, "1", null, null))
            val chef = enter().second!!
            val token = administration.invite(admin)
            assertEquals(HttpStatusCode.NoContent, send("/api/admin/password-login", """{"on":false}""", chef).status)
            assertTrue(read("/api/status").bodyAsText().contains("\"passwordLogin\":false"))
            assertEquals(HttpStatusCode.Forbidden, send("/api/login", login("chef", PASSWORD)).status)
            assertEquals(HttpStatusCode.Forbidden, send("/api/admin/users", """{"name":"neu"}""", chef).status)
            assertEquals(HttpStatusCode.Forbidden, send("/api/invite/accept", """{"token":"$token","name":"neu","password":"$PASSWORD","timezone":"UTC"}""").status)
            assertEquals("sonst käme man nie wieder hinein", HttpStatusCode.Forbidden, send("/api/me/oidc/remove", """{"password":"$PASSWORD"}""", chef).status)
            assertEquals(HttpStatusCode.OK, read("/api/me", enter().second).status)
        }
        server { assertEquals("ohne Anbieter gilt das Passwort", HttpStatusCode.OK, send("/api/login", login("chef", PASSWORD)).status) }
        administration.setPasswordLogin("Befehl im Container", true)
        server(provider.config) { assertEquals(HttpStatusCode.OK, send("/api/login", login("chef", PASSWORD)).status) }
    }

    @Test fun wrongProviderIsReported() {
        admin
        provider.announced = "https://auth.example.de/application/o/andere/"
        server(provider.config) { assertEquals(HttpStatusCode.BadGateway, send("/api/oidc/login", """{"timezone":"UTC"}""").status) }
        server(OidcConfig("http://localhost:1/x", "a", "b")) { assertEquals(HttpStatusCode.BadGateway, send("/api/oidc/login", """{"timezone":"UTC"}""").status) }
    }

    @Test fun settingsAreChecked() {
        fun oidc(vararg env: Pair<String, String>) = OidcConfig.fromEnvironment(mapOf(*env))
        val issuer = "OIDC_ISSUER" to "https://auth.example.de/application/o/lauftakt/"
        assertNull(oidc())
        assertNull(oidc("OIDC_ISSUER" to " "))
        val secret = folder.newFile().apply { writeText("geheim\n") }
        val found = oidc(issuer, "OIDC_CLIENT_ID" to "id", "OIDC_CLIENT_SECRET_FILE" to secret.path, "OIDC_NEW_ACCOUNTS" to "off", "OIDC_ADMIN_GROUP" to "chefs")
        assertEquals(OidcConfig("https://auth.example.de/application/o/lauftakt", "id", "geheim", "Single Sign-on", "chefs", false), found)
        assertEquals("Keycloak", oidc(issuer, "OIDC_CLIENT_ID" to "id", "OIDC_CLIENT_SECRET" to "x", "OIDC_NAME" to " Keycloak ")!!.label)
        assertFalse("geheim" in found.toString())
        for (bad in listOf(
            arrayOf(issuer), arrayOf(issuer, "OIDC_CLIENT_ID" to "id"), arrayOf("OIDC_ISSUER" to "http://auth.example.de/"),
            arrayOf(issuer, "OIDC_CLIENT_ID" to "id", "OIDC_CLIENT_SECRET_FILE" to "/gibt/es/nicht"),
        )) assertThrows(ConfigException::class.java) { oidc(*bad) }
    }

    private companion object {
        const val URL = "https://lauf.example.de"
        const val PASSWORD = "nur zum testen"
    }
}
