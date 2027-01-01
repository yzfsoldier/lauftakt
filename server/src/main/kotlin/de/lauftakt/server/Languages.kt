package de.lauftakt.server

import de.lauftakt.Lang
import de.lauftakt.Language
import io.ktor.http.HttpHeaders
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.request.header
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext

/** Setzt die Weboberfläche, sobald jemand dort eine Sprache wählt; siehe web/src/lang.ts. */
internal const val LANGUAGE_COOKIE = "sprache"

/** Sprache der Anfrage: erst die gewählte, dann die des Browsers oder der App. Ohne Angabe gilt LAUFTAKT_LANGUAGE. */
internal fun ApplicationCall.language(): Language = Language.of(request.cookies[LANGUAGE_COOKIE]) ?: language(request.header(HttpHeaders.AcceptLanguage))

/** Die Reihenfolge genügt, Browser senden die liebste Sprache zuerst. Wer weder Deutsch noch Englisch nennt, bekommt Englisch. */
internal fun language(accept: String?): Language {
    val wanted = accept.orEmpty().split(',').map { it.substringBefore(';').trim() }.filter { it.isNotEmpty() && it != "*" }
    return if (wanted.isEmpty()) Lang.default else wanted.firstNotNullOfOrNull(Language::of) ?: Language.ENGLISH
}

/** Muss vor allen anderen Erweiterungen stehen, damit auch deren Fehlermeldungen passen. */
internal fun Application.languages() = intercept(ApplicationCallPipeline.Setup) {
    withContext(Lang.thread.asContextElement(call.language())) { proceed() }
}

/** Führt [action] später in der Sprache aus, die jetzt gilt. */
internal fun <T> inThisLanguage(action: () -> T): () -> T = inLanguage(Lang.current, action)

internal fun <T> inLanguage(language: Language, action: () -> T): () -> T {
    return {
        val before = Lang.thread.get()
        Lang.thread.set(language)
        try { action() } finally { if (before == null) Lang.thread.remove() else Lang.thread.set(before) }
    }
}

internal fun MapSource.translated() = copy(attribution = attribution.replace("OpenStreetMap-Mitwirkende", de.lauftakt.tr("OpenStreetMap-Mitwirkende", "OpenStreetMap contributors")))

/** Das Protokoll steht deutsch in der Datenbank und wird erst beim Anzeigen übersetzt, so gilt das auch für alte Einträge. */
internal object LogText {
    private const val ROLE = "(Admin|normaler Nutzer)"
    private val ENGLISH: List<Pair<Regex, (List<String>) -> String>> = listOf(
        Regex("Konto „(.*)“ angelegt") to { "Account “${it[1]}” created" },
        Regex("Konto „(.*)“ gesperrt") to { "Account “${it[1]}” locked" },
        Regex("Konto „(.*)“ entsperrt") to { "Account “${it[1]}” unlocked" },
        Regex("„(.*)“ ist jetzt $ROLE") to { "“${it[1]}” is now ${if (it[2] == "Admin") "an admin" else "a regular user"}" },
        Regex("Alle Geräte von „(.*)“ abgemeldet") to { "All devices of “${it[1]}” signed out" },
        Regex("Passwort von „(.*)“ zurückgesetzt") to { "Password of “${it[1]}” reset" },
        Regex("Konto „(.*)“ gelöscht") to { "Account “${it[1]}” deleted" },
        Regex("Eigenes Konto gelöscht") to { "Deleted their own account" },
        Regex("Einladung erstellt") to { "Invitation created" },
        Regex("Einladung an (.*)") to { "Invitation to ${it[1]}" },
        Regex("Einladung zurückgezogen") to { "Invitation withdrawn" },
        Regex("Konto selbst angelegt") to { "Created their own account" },
        Regex("Konto über eine Einladung angelegt") to { "Created an account through an invitation" },
        Regex("Konto „(.*)“ bei der ersten Anmeldung angelegt") to { "Account “${it[1]}” created at the first sign-in" },
        Regex("Anmeldung mit Passwort eingeschaltet") to { "Sign-in with password switched on" },
        Regex("Anmeldung mit Passwort ausgeschaltet") to { "Sign-in with password switched off" },
        Regex("Datenbank aus (.*) wiederhergestellt") to { "Database restored from ${it[1]}" },
        Regex("Befehl im Container") to { "Command in the container" },
        Regex("Anbieter") to { "Provider" },
    )

    /** Unbekanntes bleibt, wie es ist. */
    fun show(text: String): String =
        if (Lang.current == Language.GERMAN) text else ENGLISH.firstNotNullOfOrNull { (pattern, english) -> pattern.matchEntire(text)?.let { english(it.groupValues) } } ?: text
}
