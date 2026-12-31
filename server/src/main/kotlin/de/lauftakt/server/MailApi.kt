package de.lauftakt.server

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.application
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.time.Clock

@Serializable data class ForgotRequest(val name: String)
@Serializable data class ResetRequest(val token: String, val password: String)
@Serializable data class EmailRequest(val email: String)
@Serializable data class ChangeEmailRequest(val email: String, val password: String)
@Serializable data class TokenRequest(val token: String)
@Serializable data class RegisterRequest(val name: String, val password: String, val timezone: String)

private val log = LoggerFactory.getLogger("de.lauftakt.server.MailApi")

/** Schlüssel stehen in Links immer hinter #, damit sie in keinem Log landen. */
internal class Letters(private val mailer: Mailer, private val origin: String) {
    fun invite(to: String, from: String, token: String) = mailer.send(
        to, "Einladung zu Lauftakt",
        "Hallo,\n\n$from lädt dich zu Lauftakt ein. Über diesen Link legst du dein Konto an:\n\n$origin/einladung#$token\n\nEr gilt einmal und 7 Tage lang.",
    )

    fun register(to: String, token: String) = mailer.send(
        to, "Dein Konto bei Lauftakt",
        "Hallo,\n\nüber diesen Link legst du dein Konto an:\n\n$origin/einladung#$token\n\nEr gilt einmal und 24 Stunden lang. " +
            "Wenn du kein Konto anlegen wolltest, kannst du diese Mail ignorieren.",
    )

    fun alreadyRegistered(to: String) = mailer.send(
        to, "Dein Konto bei Lauftakt",
        "Hallo,\n\nmit dieser Adresse sollte ein Konto angelegt werden, es gibt aber schon eines. Anmelden kannst du dich hier:\n\n$origin\n\n" +
            "Falls du das Passwort vergessen hast, setze es dort zurück.",
    )

    fun reset(to: String, name: String, token: String) = mailer.send(
        to, "Passwort zurücksetzen",
        "Hallo $name,\n\nüber diesen Link vergibst du ein neues Passwort:\n\n$origin/passwort#$token\n\nEr gilt einmal und eine Stunde lang. " +
            "Wenn du das nicht angefordert hast, kannst du diese Mail ignorieren. Dein Passwort bleibt dann, wie es ist.",
    )

    fun confirm(to: String, name: String, token: String) = mailer.send(
        to, "E-Mail-Adresse bestätigen",
        "Hallo $name,\n\nbestätige mit diesem Link, dass die Adresse zu deinem Konto gehören soll:\n\n$origin/bestaetigen#$token\n\n" +
            "Er gilt 24 Stunden lang. Wenn du das nicht warst, kannst du diese Mail ignorieren.",
    )

    fun changed(to: String, name: String) = mailer.send(
        to, "Deine E-Mail-Adresse wurde geändert",
        "Hallo $name,\n\nzu deinem Konto gehört jetzt eine andere E-Mail-Adresse. Wenn du das nicht warst, wende dich bitte gleich an den Admin.",
    )
}

/** Ohne Anmeldung erreichbar. Die Antworten verraten nicht, ob es ein Konto gibt. */
internal fun Route.recovery(config: Config, accounts: Accounts, administration: Administration, recovery: Recovery, letters: Letters?, cookies: SafeCookie, clock: Clock) {
    val byAddress = Throttle(20, clock)
    val byTarget = Throttle(3, clock)
    val registrations = Throttle(5, clock)

    /** Verschickt nebenbei: Sonst ließe sich an der Dauer der Antwort ablesen, ob eine Mail hinausging. */
    fun RoutingContext.later(send: () -> Unit) = call.application.launch(Dispatchers.IO) {
        try { send() } catch (e: MailException) { /* steht schon im Log */ } catch (e: Exception) { log.error("Mail nicht verschickt", e) }
    }
    fun gone(): Nothing = throw ApiError(HttpStatusCode.NotFound, "Dieser Link gilt nicht mehr. Bitte fordere einen neuen an.")

    if (letters != null) {
        post("/password/forgot") {
            val name = Accounts.normalize(call.receive<ForgotRequest>().name).take(254)
            if (!byAddress.allow(call.address()) || !byTarget.allow("passwort $name")) tooMany()
            withContext(Dispatchers.IO) { administration.requirePasswords(config) }
            later { recovery.forgot(name)?.let { (user, email, token) -> letters.reset(email, user.name, token) } }
            call.respond(HttpStatusCode.NoContent)
        }
        post("/password/reset") {
            val request = call.receive<ResetRequest>()
            if (!byAddress.allow(call.address())) tooMany()
            withContext(Dispatchers.IO) {
                administration.requirePasswords(config)
                val user = recovery.reset(request.token, request.password) ?: gone()
                cookies.set(call, accounts.startSession(user, call.device()))
                call.respond(user.answer())
            }
        }
        post("/email/confirm") {
            val request = call.receive<TokenRequest>()
            if (!byAddress.allow(call.address())) tooMany()
            val (user, old) = withContext(Dispatchers.IO) { recovery.confirmEmail(request.token) } ?: gone()
            if (old != null) later { letters.changed(old, user.name) }
            call.respond(HttpStatusCode.NoContent)
        }
    }
    if (config.registration) {
        suspend fun check() = withContext(Dispatchers.IO) {
            administration.requirePasswords(config)
            if (!accounts.hasUsers()) throw ApiError(HttpStatusCode.Conflict, "Der Server ist noch nicht eingerichtet.")
        }
        if (letters != null) {
            // Erst die Adresse bestätigen, dann Name und Passwort wählen. So entstehen keine Konten mit fremden Adressen.
            post("/register/mail") {
                val email = Mailer.address(call.receive<EmailRequest>().email)
                if (!byAddress.allow(call.address()) || !byTarget.allow("konto $email")) tooMany()
                check()
                later { administration.register(email)?.let { letters.register(email, it) } ?: letters.alreadyRegistered(email) }
                call.respond(HttpStatusCode.NoContent)
            }
        } else {
            post("/register") {
                val request = call.receive<RegisterRequest>()
                Accounts.checkNew(request.name, request.password, request.timezone)
                if (!registrations.allow(call.address())) tooMany()
                check()
                withContext(Dispatchers.IO) {
                    val user = administration.register(request.name, request.password, request.timezone)
                    cookies.set(call, accounts.startSession(user, call.device()))
                    call.respond(user.answer())
                }
            }
        }
    }
}

/** Eigene Adresse ändern. Verlangt das Passwort, denn über die Adresse lässt es sich zurücksetzen. */
internal fun Route.ownEmail(accounts: Accounts, recovery: Recovery, letters: Letters, clock: Clock) {
    val attempts = Throttle(10, clock)
    post("/me/email") {
        val request = call.receive<ChangeEmailRequest>()
        val user = call.session.user
        val email = if (request.email.isBlank()) null else Mailer.address(request.email)
        // Zählt auch Erfolge: Jeder verschickt eine Mail an eine frei gewählte Adresse.
        if (!attempts.allow("${user.id}")) tooMany()
        withContext(Dispatchers.IO) {
            if (!accounts.knowsPassword(user, request.password)) throw ApiError(HttpStatusCode.UnprocessableEntity, "Das Passwort stimmt nicht.")
            if (email == null) recovery.removeEmail(user) else mailing { letters.confirm(email, user.name, recovery.changeEmail(user, email)) }
        }
        call.respond(HttpStatusCode.NoContent)
    }
}

internal fun <T> mailing(send: () -> T): T = try { send() } catch (e: MailException) {
    throw ApiError(HttpStatusCode.BadGateway, "Die Mail ließ sich nicht verschicken. Den Grund findet der Admin im Log des Servers.")
}
