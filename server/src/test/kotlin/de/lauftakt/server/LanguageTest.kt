package de.lauftakt.server

import de.lauftakt.Lang
import de.lauftakt.Language
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Clock

class LanguageTest {
    @get:Rule val folder = TemporaryFolder()

    @After fun reset() { Lang.default = Language.GERMAN }

    @Test fun languageFollowsTheBrowser() {
        assertEquals(Language.GERMAN, language("de-AT,de;q=0.9,en;q=0.8"))
        assertEquals(Language.ENGLISH, language("en-US,en;q=0.9,de;q=0.8"))
        assertEquals(Language.GERMAN, language("fr,de;q=0.5"))
        assertEquals("weder noch", Language.ENGLISH, language("fr-FR"))
        for (none in listOf(null, "", "*")) assertEquals(Language.GERMAN, language(none))
        Lang.default = Language.ENGLISH
        assertEquals(Language.ENGLISH, language(null))
    }

    @Test fun settingIsChecked() {
        assertEquals(Language.GERMAN, Config.language(emptyMap()))
        assertEquals(Language.ENGLISH, Config.language(mapOf("LAUFTAKT_LANGUAGE" to "en")))
        assertTrue(runCatching { Config.language(mapOf("LAUFTAKT_LANGUAGE" to "fr")) }.exceptionOrNull() is ConfigException)
    }

    @Test fun everyRequestGetsItsOwnLanguage() = testApplication {
        val db = Database(folder.root.toPath())
        val config = Config(URL, folder.root.toPath(), null)
        application { lauftakt(config, Accounts(db), Administration(db), Recovery(db), RunStore(db, folder.root.toPath()), "code", Clock.systemUTC()) }
        suspend fun error(accept: String?, cookie: String? = null, path: String = "/api/nichts") = client.get(path) {
            if (accept != null) header("Accept-Language", accept)
            if (cookie != null) header("Cookie", "sprache=$cookie")
        }.bodyAsText()
        repeat(3) {
            assertTrue("Das gibt es hier nicht." in error("de"))
            assertTrue("There is nothing here." in error("en"))
            assertTrue("alte Apps nennen keine Sprache", "Das gibt es hier nicht." in error(null))
            assertTrue("die Wahl geht vor", "There is nothing here." in error("de", "en"))
            assertTrue("Unsinn im Cookie", "Das gibt es hier nicht." in error("de", "xx"))
            assertTrue("Please sign in." in error("en", path = "/api/me"))
        }
        // Dieser Fehler entsteht in einem anderen Thread.
        val answer = client.post("/api/setup") {
            header("Origin", URL); header("Accept-Language", "en"); contentType(ContentType.Application.Json)
            setBody("""{"code":"falsch","name":"anna","password":"langes passwort","timezone":"UTC"}""")
        }.bodyAsText()
        assertTrue(answer, "The setup code is wrong." in answer)
        db.close()
    }

    @Test fun laterWorkKeepsTheLanguage() {
        Lang.thread.set(Language.ENGLISH)
        val later = inThisLanguage { Lang.current }
        Lang.thread.remove()
        assertEquals(Language.ENGLISH, later())
        assertEquals(Language.GERMAN, Lang.current)
    }

    @Test fun everyLogEntryIsTranslated() {
        val db = Database(folder.root.toPath())
        val administration = Administration(db)
        val admin = Accounts(db).createFirstAdmin("anna", "langes passwort", "UTC")!!
        administration.createUser(admin, "berta")
        val berta = administration.users().single { it.user.name == "berta" }.user
        administration.setLocked(admin, berta.id, true)
        administration.setLocked(admin, berta.id, false)
        administration.setRole(admin, berta.id, Role.ADMIN)
        administration.setRole(admin, berta.id, Role.USER)
        administration.resetPassword(admin, berta.id)
        administration.setPasswordLogin("Befehl im Container", true)
        administration.delete(admin, berta.id)
        val rare = listOf(
            "Alle Geräte von „berta“ abgemeldet", "Eigenes Konto gelöscht", "Einladung erstellt", "Einladung an b@example.de", "Einladung zurückgezogen",
            "Konto selbst angelegt", "Konto über eine Einladung angelegt", "Konto „berta“ bei der ersten Anmeldung angelegt",
            "Anmeldung mit Passwort ausgeschaltet", "Datenbank aus lauftakt-2026.db wiederhergestellt", "Anbieter",
        )
        val german = rare + administration.log().flatMap { listOf(it.actor, it.action) }.filter { it != "anna" }
        assertEquals(german, german.map(LogText::show))
        Lang.default = Language.ENGLISH
        for (text in german) assertFalse(text, LogText.show(text) == text)
        assertEquals("Account “berta” deleted", LogText.show("Konto „berta“ gelöscht"))
        db.close()
    }

    private companion object { const val URL = "https://lauf.example.de" }
}
