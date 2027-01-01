package de.lauftakt.server

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.ServerSetup
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class MailTest {
    private class TestClock(var now: Instant = Instant.parse("2026-12-31T12:00:00Z")) : Clock() {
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
    private val recovery by lazy { Recovery(db, clock) }
    private val postbox = GreenMail(ServerSetup(0, "localhost", ServerSetup.PROTOCOL_SMTP))
    private val config by lazy { MailConfig("localhost", postbox.smtp.port, Encryption.NONE, null, null, InternetAddress("lauf@example.de", "Lauftakt")) }
    private lateinit var admin: User
    private lateinit var anna: User

    @Before fun start() {
        postbox.start()
        admin = accounts.createUser("chef", PASSWORD, "UTC", Role.ADMIN)
        anna = accounts.createUser("anna", PASSWORD, "UTC", Role.USER)
    }

    @After fun close() {
        db.close()
        postbox.stop()
    }

    private fun server(mail: MailConfig? = config, registration: Boolean = false, block: suspend HttpClient.() -> Unit) = testApplication {
        application {
            lauftakt(Config(URL, data, null, mail = mail, registration = registration), accounts, administration, recovery, RunStore(db, data, clock), "code", clock)
        }
        client.block()
    }

    private suspend fun HttpClient.send(path: String, body: String, cookie: String? = null): HttpResponse = post(path) {
        contentType(ContentType.Application.Json)
        setBody(body)
        header(HttpHeaders.Origin, URL)
        cookie?.let { header(HttpHeaders.Cookie, it) }
    }

    private fun cookie(user: User) = "__Host-lauftakt=${accounts.startSession(user, "Test")}"
    private fun login(name: String, password: String) = """{"name":"$name","password":"$password"}"""

    /** Wartet, bis [count] Mails da sind, denn verschickt wird nebenbei. Liefert die neueste, bei mehreren Empfängern die an [to]. */
    private fun mail(count: Int, to: String? = null): MimeMessage {
        assertTrue("Mail $count kam nicht an", postbox.waitForIncomingEmail(5000, count))
        assertEquals(count, postbox.receivedMessages.size)
        return postbox.receivedMessages.last { to == null || it.to() == to }
    }
    private fun MimeMessage.to() = allRecipients.single().toString()
    /** Erst die reine, dann die gestaltete Fassung. */
    private fun MimeMessage.part(i: Int) = (content as MimeMultipart).getBodyPart(i).content
    private fun MimeMessage.text() = part(0).toString()
    private fun MimeMessage.html() = (part(1) as MimeMultipart).getBodyPart(0).content.toString()
    private fun MimeMessage.token(page: String) = Regex("${Regex.escape(URL)}/$page#(\\S+)").find(text())!!.groupValues[1]

    private fun setEmail(user: User, email: String) = recovery.confirmEmail(recovery.changeEmail(user, email))

    @Test fun friendRequestsArriveByMail() = server {
        suspend fun choose(user: User, follow: String) = send("/api/me/notices", """{"follow":"$follow"}""", cookie(user))
        suspend fun ask(from: User) = post("/api/people/${anna.id}/follow") { header(HttpHeaders.Origin, URL); header(HttpHeaders.Cookie, cookie(from)); header(HttpHeaders.AcceptLanguage, "de") }
        suspend fun withdraw(from: User) = delete("/api/people/${anna.id}/follow") { header(HttpHeaders.Origin, URL); header(HttpHeaders.Cookie, cookie(from)) }
        assertEquals("ohne Adresse", HttpStatusCode.UnprocessableEntity, choose(anna, "email").status)
        setEmail(anna, "anna@example.de")
        val sender = accounts.rename(accounts.createUser("bert", PASSWORD, "UTC", Role.USER), RealName("Bert <b>", "Geheim"))
        ask(sender)
        withdraw(sender)
        assertEquals("""{"follow":"email","address":"anna@example.de","blocked":null}""", choose(anna, "email").bodyAsText())
        // Die Empfängerin nutzt Lauftakt auf Englisch, die Anfrage kommt von einem deutschen Browser.
        get("/api/me") { header(HttpHeaders.Cookie, cookie(anna)); header(HttpHeaders.AcceptLanguage, "en") }
        ask(sender)
        val mail = mail(1)
        assertEquals("anna@example.de", mail.to())
        assertEquals("Bert <b> wants to follow you", mail.subject)
        assertTrue("Bert <b> (@bert)" in mail.text() && "$URL/friends" in mail.text())
        assertTrue("Bert &lt;b&gt;" in mail.html() && "<b>" !in mail.html())
        assertFalse("Geheim" in mail.text())
        // Wiederholen und neu anfragen schickt keine zweite, ein anderes Konto schon.
        ask(sender)
        withdraw(sender)
        ask(sender)
        ask(admin)
        assertTrue("chef" in mail(2).text())
        for (follow in listOf("off", "app")) {
            choose(anna, follow)
            withdraw(admin)
            clock.now = clock.now.plusSeconds(2 * 86_400)
            ask(admin)
        }
        choose(anna, "both")
        withdraw(admin)
        clock.now = clock.now.plusSeconds(2 * 86_400)
        ask(admin)
        mail(3)
        recovery.removeEmail(anna)
        assertEquals("""{"follow":"app","address":null,"blocked":"address"}""", get("/api/me/notices") { header(HttpHeaders.Cookie, cookie(anna)) }.bodyAsText())
        // Offenen Konten folgt man ohne Anfrage.
        setEmail(anna, "anna@example.de")
        choose(anna, "email")
        accounts.changePrivacy(anna, null, true)
        ask(accounts.createUser("carla", PASSWORD, "UTC", Role.USER))
        Thread.sleep(300)
        assertEquals(3, postbox.receivedMessages.size)
        assertEquals(HttpStatusCode.UnprocessableEntity, choose(anna, "sms").status)
        assertEquals(HttpStatusCode.Unauthorized, send("/api/me/notices", """{"follow":"off"}""").status)
    }

    @Test fun noticesWithoutMailServer() = server(mail = null) {
        setEmail(anna, "anna@example.de")
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/me/notices", """{"follow":"both"}""", cookie(anna)).status)
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/me/notices", """{"follow":"email"}""", cookie(anna)).status)
        assertEquals("""{"follow":"off","address":"anna@example.de","blocked":"server"}""", send("/api/me/notices", """{"follow":"off"}""", cookie(anna)).bodyAsText())
        assertEquals(HttpStatusCode.OK, post("/api/people/${anna.id}/follow") { header(HttpHeaders.Origin, URL); header(HttpHeaders.Cookie, cookie(admin)) }.status)
    }

    @Test fun forgottenPasswordIsResetByMail() = server {
        setEmail(anna, "anna@example.de")
        val old = cookie(anna)
        for (name in listOf("anna", "Anna@Example.de")) assertEquals(HttpStatusCode.NoContent, send("/api/password/forgot", """{"name":"$name"}""").status)
        postbox.waitForIncomingEmail(5000, 2)
        send("/api/password/forgot", """{"name":" ANNA "}""")
        val mail = mail(3)
        assertEquals("anna@example.de", mail.to())
        assertEquals("Lauftakt <lauf@example.de>", mail.from.single().toString())
        assertEquals("Passwort zurücksetzen", mail.subject)
        assertTrue(mail.messageID, mail.messageID.matches(Regex("<[0-9.]+@example.de>")))
        val token = mail.token("reset-password")
        assertFalse(db.transaction { query("SELECT token_hash FROM mail_tokens") { it.getString(1) } }.any { token in it })

        fun reset(token: String, password: String = "ganz neues wort") = """{"token":"$token","password":"$password"}"""
        assertEquals("nur der neueste Link gilt", HttpStatusCode.NotFound, send("/api/password/reset", reset(postbox.receivedMessages[0].token("reset-password"))).status)
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/password/reset", reset(token, "kurz")).status)
        val done = send("/api/password/reset", reset(token))
        assertEquals("""{"name":"anna","admin":false,"timezone":"UTC","firstName":"","lastName":"","picture":0,"privacy":{"runs":"me","open":false,"picture":"me","bio":"me"},"bio":""}""", done.bodyAsText())
        assertTrue(done.headers[HttpHeaders.SetCookie]!!.startsWith("__Host-lauftakt="))
        assertEquals(HttpStatusCode.Unauthorized, get("/api/me") { header(HttpHeaders.Cookie, old) }.status)
        assertEquals(HttpStatusCode.OK, send("/api/login", login("anna", "ganz neues wort")).status)
        assertEquals("gilt nur einmal", HttpStatusCode.NotFound, send("/api/password/reset", reset(token)).status)
    }

    @Test fun mailsFollowTheLanguageOfTheRequest() = server {
        setEmail(anna, "anna@example.de")
        post("/api/password/forgot") {
            header("Origin", URL)
            header("Accept-Language", "en-GB")
            contentType(ContentType.Application.Json)
            setBody("""{"name":"anna"}""")
        }
        val mail = mail(1)
        assertEquals("Reset your password", mail.subject)
        assertTrue("Hello anna," in mail.text())
        assertTrue("Your username is anna." in mail.text())
        mail.token("reset-password")
    }

    @Test fun mailsAreDesignedAndSafe() {
        val letters = Letters(Mailer(config, URL), URL)
        val user = accounts.rename(anna, RealName("<b>Ann\"a & Co</b>"))
        // Alle Fassungen auch als Datei, um sie im Browser anzusehen.
        val files = java.nio.file.Files.createDirectories(java.nio.file.Path.of("build/mails"))
        val all = listOf<() -> Unit>(
            { letters.reset("a@example.de", user, "abc") }, { letters.invite("a@example.de", "Alex", "abc") }, { letters.register("a@example.de", "abc") },
            { letters.alreadyRegistered("a@example.de") }, { letters.confirm("a@example.de", "Anna", "abc") }, { letters.changed("a@example.de", "Anna") },
        )
        all.forEachIndexed { i, send ->
            send()
            val mail = mail(i + 1)
            assertTrue(mail.contentType.startsWith("multipart/alternative"))
            val html = mail.html()
            java.nio.file.Files.writeString(files.resolve("$i.html"), html.replace("cid:logo@lauftakt", "../../src/main/resources/mail/logo.png"))
            // Nichts darf beim Öffnen aus dem Netz geladen werden.
            assertEquals(listOf("cid:logo@lauftakt"), Regex("(?:src=\"|url\\()([^\")]*)").findAll(html).map { it.groupValues[1] }.toList())
            assertEquals("<logo@lauftakt>", ((mail.part(1) as MimeMultipart).getBodyPart(1) as jakarta.mail.internet.MimeBodyPart).contentID)
            for (link in Regex("$URL/\\S+").findAll(mail.text())) assertTrue("href=\"${link.value}\"" in html)
        }
        val reset = postbox.receivedMessages[0]
        assertTrue("Hallo <b>Ann\"a & Co</b>," in reset.text())
        assertTrue("Hallo &lt;b&gt;Ann&quot;a &amp; Co&lt;/b&gt;," in reset.html())
        assertFalse("<b>" in reset.html())
    }

    @Test fun unknownNamesLookTheSameAndGetNoMail() = server {
        // Ohne Adresse, unbekannt, gesperrt, nur über den Anbieter
        val carla = accounts.createUser("carla", PASSWORD, "UTC", Role.USER).also { setEmail(it, "carla@example.de") }
        val dora = accounts.createUser("dora", PASSWORD, "UTC", Role.USER).also { setEmail(it, "dora@example.de") }
        administration.setLocked(admin, carla.id, true)
        db.transaction { update("UPDATE users SET password_hash = NULL WHERE id = ?", dora.id) }
        for (name in listOf("anna", "berta", "carla", "dora")) {
            assertNull(name, recovery.forgot(name))
            val answer = send("/api/password/forgot", """{"name":"$name"}""")
            assertEquals(name, HttpStatusCode.NoContent to "", answer.status to answer.bodyAsText())
        }
        repeat(2) { send("/api/password/forgot", """{"name":"berta"}""") }
        assertEquals(HttpStatusCode.TooManyRequests, send("/api/password/forgot", """{"name":"berta"}""").status)
        assertFalse(postbox.waitForIncomingEmail(300, 1))
    }

    @Test fun linksExpireAndEndWithThePassword() {
        setEmail(anna, "anna@example.de")
        fun token() = recovery.forgot("anna")!!.third
        val late = token()
        clock.now += Duration.ofMinutes(61)
        assertNull(recovery.reset(late, PASSWORD))
        val changed = token()
        val session = accounts.session(accounts.startSession(anna, "Test"))!!
        assertTrue(accounts.changePassword(session, PASSWORD, "ganz neues wort"))
        assertNull(recovery.reset(changed, PASSWORD))
        val byAdmin = token()
        administration.resetPassword(admin, anna.id)
        assertNull(recovery.reset(byAdmin, PASSWORD))
        val locked = token()
        administration.setLocked(admin, anna.id, true)
        administration.setLocked(admin, anna.id, false)
        assertNull(recovery.reset(locked, PASSWORD))
        assertNull("Links haben genau einen Zweck", recovery.reset(recovery.changeEmail(anna, "neu@example.de"), PASSWORD))
    }

    @Test fun emailNeedsPasswordAndConfirmation() = server {
        val cookie = cookie(anna)
        fun change(email: String, password: String = PASSWORD) = """{"email":"$email","password":"$password"}"""
        assertEquals(HttpStatusCode.Unauthorized, send("/api/me/email", change("a@example.de")).status)
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/me/email", change("a@example.de", "falschfalsch"), cookie).status)
        for (bad in listOf("anna", "a@b", "a@example.de\\r\\nBcc: x@example.de", "a@example.de,b@example.de", "A <a@example.de>")) {
            assertEquals(bad, HttpStatusCode.UnprocessableEntity, send("/api/me/email", change(bad), cookie).status)
        }
        assertEquals(HttpStatusCode.NoContent, send("/api/me/email", change("Anna@example.de"), cookie).status)
        val token = mail(1).token("confirm-email")
        assertNull("gilt erst nach der Bestätigung", accounts.email(anna))
        assertEquals(HttpStatusCode.NoContent, send("/api/email/confirm", """{"token":"$token"}""").status)
        assertEquals("anna@example.de", accounts.email(anna))
        assertEquals(HttpStatusCode.NotFound, send("/api/email/confirm", """{"token":"$token"}""").status)

        send("/api/me/email", change("neu@example.de"), cookie)
        send("/api/email/confirm", """{"token":"${mail(2, "neu@example.de").token("confirm-email")}"}""")
        assertEquals("die alte Adresse erfährt davon", "Deine E-Mail-Adresse wurde geändert", mail(3, "anna@example.de").subject)
        assertEquals("schon vergeben", HttpStatusCode.UnprocessableEntity, send("/api/me/email", change("neu@example.de"), cookie(admin)).status)
        assertEquals(HttpStatusCode.NoContent, send("/api/me/email", change(""), cookie).status)
        assertNull(accounts.email(anna))
    }

    @Test fun invitesGoOutByMail() = server {
        val chef = cookie(admin)
        val answer = send("/api/admin/invites", """{"email":"Carla@example.de"}""", chef)
        assertNull("der Link steht nur in der Mail", Json.decodeFromString<NewInviteAnswer>(answer.bodyAsText()).url)
        assertEquals("carla@example.de", administration.invites().single().email)
        val token = mail(1).token("invite")
        val done = send("/api/invite/accept", """{"token":"$token","name":"carla","password":"$PASSWORD","timezone":"UTC"}""")
        assertEquals(HttpStatusCode.OK, done.status)
        assertEquals("damit bestätigt", "carla@example.de", administration.users().single { it.user.name == "carla" }.email)
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/admin/invites", """{"email":"carla@example.de"}""", chef).status)
        postbox.stop()
        assertEquals(HttpStatusCode.BadGateway, send("/api/admin/invites", """{"email":"dora@example.de"}""", chef).status)
        assertEquals(emptyList<Invite>(), administration.invites())
    }

    @Test fun registrationIsOffByDefault() {
        val body = """{"name":"neu","password":"$PASSWORD","timezone":"UTC","email":"neu@example.de"}"""
        for (mail in listOf(null, config)) server(mail) {
            assertTrue(get("/api/status").bodyAsText().contains("\"registration\":false"))
            for (path in listOf("/api/register", "/api/register/mail")) assertEquals(HttpStatusCode.NotFound, send(path, body).status)
        }
        server(null) {
            for (path in listOf("/api/password/forgot", "/api/password/reset", "/api/email/confirm")) assertEquals(HttpStatusCode.NotFound, send(path, body).status)
            assertEquals(HttpStatusCode.Conflict, send("/api/admin/invites", """{"email":"neu@example.de"}""", cookie(admin)).status)
        }
        assertEquals(2, administration.users().size)
    }

    @Test fun registrationConfirmsTheAddressFirst() = server(registration = true) {
        assertEquals("ohne Bestätigung geht es nicht", HttpStatusCode.NotFound, send("/api/register", """{"name":"neu","password":"$PASSWORD","timezone":"UTC"}""").status)
        assertEquals(HttpStatusCode.NoContent, send("/api/register/mail", """{"email":"Neu@example.de"}""").status)
        val token = mail(1).token("invite")
        assertEquals("keine Einladung eines Admins", emptyList<Invite>(), administration.invites())
        assertEquals(HttpStatusCode.OK, send("/api/invite/accept", """{"token":"$token","name":"neu","password":"$PASSWORD","timezone":"UTC"}""").status)
        val user = administration.users().single { it.user.name == "neu" }
        assertEquals("neu@example.de" to Role.USER, user.email to user.user.role)
        // Wer es mit einer bekannten Adresse versucht, sieht keinen Unterschied; der Besitzer bekommt einen Hinweis.
        assertEquals(HttpStatusCode.NoContent, send("/api/register/mail", """{"email":"neu@example.de"}""").status)
        assertFalse("invite#" in mail(2).text())
    }

    @Test fun registrationWithoutMailIsLimited() = server(null, registration = true) {
        fun body(name: String) = """{"name":"$name","password":"$PASSWORD","timezone":"UTC"}"""
        assertEquals(HttpStatusCode.UnprocessableEntity, send("/api/register", body("anna")).status)
        repeat(4) { assertEquals(HttpStatusCode.OK, send("/api/register", body("neu$it")).status) }
        assertEquals(HttpStatusCode.TooManyRequests, send("/api/register", body("neu9")).status)
        assertTrue(administration.users().filter { it.user.name.startsWith("neu") }.all { it.user.role == Role.USER })
    }

    @Test fun mailsNeedEncryptionUnlessTurnedOff() {
        val mailer = Mailer(config.copy(encryption = Encryption.STARTTLS), URL)
        assertThrows(MailException::class.java) { mailer.send("a@example.de", Letter("x", "y", "")) }
        assertEquals(0, postbox.receivedMessages.size)
    }

    @Test fun certificateMustBeTrusted() {
        val secure = GreenMail(ServerSetup(0, "localhost", ServerSetup.PROTOCOL_SMTPS)).apply { start() }
        try {
            val mailer = Mailer(config.copy(port = secure.smtps.port, encryption = Encryption.TLS), URL)
            assertThrows(MailException::class.java) { mailer.send("a@example.de", Letter("x", "y", "")) }
            assertEquals(0, secure.receivedMessages.size)
        } finally {
            secure.stop()
        }
    }

    @Test fun settingsAreChecked() {
        fun mail(vararg env: Pair<String, String>) = MailConfig.fromEnvironment(mapOf(*env))
        val host = "SMTP_HOST" to "smtp.example.de"
        assertNull(mail())
        val full = mail(host, "SMTP_USER" to "lauf@example.de", "SMTP_PASSWORD" to "geheim")!!
        assertEquals(listOf(587, Encryption.STARTTLS, "lauf@example.de", "Lauftakt"), listOf(full.port, full.encryption, full.from.address, full.from.personal))
        assertFalse("geheim" in full.toString())
        assertEquals(465, mail(host, "SMTP_ENCRYPTION" to "tls", "SMTP_FROM" to "Lauf <lauf@example.de>")!!.port)
        for (bad in listOf(
            arrayOf(host), arrayOf(host, "SMTP_FROM" to "lauf"), arrayOf(host, "SMTP_FROM" to "a@example.de", "SMTP_USER" to "a"),
            arrayOf(host, "SMTP_FROM" to "a@example.de", "SMTP_PORT" to "0"), arrayOf(host, "SMTP_FROM" to "a@example.de", "SMTP_ENCRYPTION" to "ja"),
            arrayOf(host, "SMTP_FROM" to "a@example.de", "SMTP_USER" to "a", "SMTP_PASSWORD" to "b", "SMTP_ENCRYPTION" to "off"),
        )) assertThrows(bad.joinToString(), ConfigException::class.java) { mail(*bad) }
        fun registration(value: String?) = Config.fromEnvironment(listOfNotNull("LAUFTAKT_URL" to URL, value?.let { "LAUFTAKT_REGISTRATION" to it }).toMap()).registration
        assertEquals(listOf(false, false, true), listOf(registration(null), registration("aus"), registration("an")))
    }

    private companion object {
        const val URL = "https://lauf.example.de"
        const val PASSWORD = "nur zum testen"
    }
}
