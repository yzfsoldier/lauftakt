package de.lauftakt.server

import de.lauftakt.tr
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
@Serializable data class RegisterRequest(val name: String, val password: String, val timezone: String, val firstName: String = "", val lastName: String = "")

private val log = LoggerFactory.getLogger("de.lauftakt.server.MailApi")

/** Schlüssel stehen in Links immer hinter #, damit sie in keinem Log landen. */
internal class Letters(private val mailer: Mailer, private val origin: String) {
    private val hello get() = tr("Hallo,", "Hello,")
    private fun hello(name: String) = tr("Hallo $name,", "Hello $name,")

    fun invite(to: String, from: String, token: String) = mailer.send(to, Letter(
        tr("Einladung zu Lauftakt", "Invitation to Lauftakt"), hello,
        tr("$from lädt dich zu Lauftakt ein. Über diesen Link legst du dein Konto an:", "$from invites you to Lauftakt. Use this link to create your account:"),
        tr("Konto anlegen", "Create account") to "$origin/invite#$token",
        listOf(tr("Der Link gilt einmal und 7 Tage lang.", "The link works once and for 7 days.")),
    ))

    fun register(to: String, token: String) = mailer.send(to, Letter(
        tr("Dein Konto bei Lauftakt", "Your Lauftakt account"), hello,
        tr("über diesen Link legst du dein Konto an:", "use this link to create your account:"),
        tr("Konto anlegen", "Create account") to "$origin/invite#$token",
        listOf(
            tr("Der Link gilt einmal und 24 Stunden lang.", "The link works once and for 24 hours."),
            tr("Wenn du kein Konto anlegen wolltest, kannst du diese Mail ignorieren.", "If you did not want to create an account, you can ignore this email."),
        ),
    ))

    fun alreadyRegistered(to: String) = mailer.send(to, Letter(
        tr("Dein Konto bei Lauftakt", "Your Lauftakt account"), hello,
        tr("mit dieser Adresse sollte ein Konto angelegt werden, es gibt aber schon eines. Anmelden kannst du dich hier:", "someone tried to create an account with this address, but there already is one. You can sign in here:"),
        tr("Anmelden", "Sign in") to origin,
        listOf(tr("Falls du das Passwort vergessen hast, setze es dort zurück.", "If you have forgotten your password, you can reset it there.")),
    ))

    fun reset(to: String, user: User, token: String) = mailer.send(to, Letter(
        tr("Passwort zurücksetzen", "Reset your password"), hello(user.shown),
        tr("über diesen Link vergibst du ein neues Passwort:", "use this link to choose a new password:"),
        tr("Neues Passwort vergeben", "Choose a new password") to "$origin/reset-password#$token",
        listOf(
            tr("Der Link gilt einmal und eine Stunde lang. Dein Benutzername ist ${user.name}.", "The link works once and for one hour. Your username is ${user.name}."),
            tr("Wenn du das nicht angefordert hast, kannst du diese Mail ignorieren. Dein Passwort bleibt dann, wie es ist.", "If you did not ask for this, you can ignore this email. Your password then stays as it is."),
        ),
    ))

    fun confirm(to: String, name: String, token: String) = mailer.send(to, Letter(
        tr("E-Mail-Adresse bestätigen", "Confirm your email address"), hello(name),
        tr("bestätige mit diesem Link, dass die Adresse zu deinem Konto gehören soll:", "use this link to confirm that this address should belong to your account:"),
        tr("Adresse bestätigen", "Confirm address") to "$origin/confirm-email#$token",
        listOf(tr("Der Link gilt 24 Stunden lang. Wenn du das nicht warst, kannst du diese Mail ignorieren.", "The link works for 24 hours. If this was not you, you can ignore this email.")),
    ))

    fun followRequest(to: String, user: User, from: User) = mailer.send(to, Letter(
        tr("${from.shown} möchte dir folgen", "${from.shown} wants to follow you"), hello(user.shown),
        tr("${from.shown} (@${from.name}) hat dir bei Lauftakt eine Freundschaftsanfrage geschickt. Annehmen oder ablehnen kannst du sie hier:", "${from.shown} (@${from.name}) has sent you a friend request on Lauftakt. You can accept or decline it here:"),
        tr("Anfrage ansehen", "View request") to "$origin/friends",
        listOf(tr("Diese Mails stellst du im Profil unter „Benachrichtigungen“ ab.", "You can turn off these emails in your profile under “Notifications”.")),
    ))

    fun changed(to: String, name: String) = mailer.send(to, Letter(
        tr("Deine E-Mail-Adresse wurde geändert", "Your email address has been changed"), hello(name),
        tr("zu deinem Konto gehört jetzt eine andere E-Mail-Adresse. Wenn du das nicht warst, wende dich bitte gleich an den Admin.", "your account now has a different email address. If this was not you, please contact the admin right away."),
    ))
}

/** Ohne Anmeldung erreichbar. Die Antworten verraten nicht, ob es ein Konto gibt. */
internal fun Route.recovery(config: Config, accounts: Accounts, administration: Administration, recovery: Recovery, letters: Letters?, cookies: SafeCookie, clock: Clock) {
    val byAddress = Throttle(20, clock)
    val byTarget = Throttle(3, clock)
    val registrations = Throttle(5, clock)

    /** Verschickt nebenbei: Sonst ließe sich an der Dauer der Antwort ablesen, ob eine Mail hinausging. */
    fun RoutingContext.later(send: () -> Unit) = inThisLanguage(send).let { action -> call.application.launch(Dispatchers.IO) {
        try { action() } catch (e: MailException) { /* steht schon im Log */ } catch (e: Exception) { log.error("Mail nicht verschickt", e) }
    } }
    fun gone(): Nothing = throw ApiError(HttpStatusCode.NotFound, tr("Dieser Link gilt nicht mehr. Bitte fordere einen neuen an.", "This link is no longer valid. Please ask for a new one."))

    if (letters != null) {
        post("/password/forgot") {
            val name = Accounts.normalize(call.receive<ForgotRequest>().name).take(254)
            if (!byAddress.allow(call.address()) || !byTarget.allow("passwort $name")) tooMany()
            withContext(Dispatchers.IO) { administration.requirePasswords(config) }
            later { recovery.forgot(name)?.let { (user, email, token) -> letters.reset(email, user, token) } }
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
            if (old != null) later { letters.changed(old, user.shown) }
            call.respond(HttpStatusCode.NoContent)
        }
    }
    if (config.registration) {
        suspend fun check() = withContext(Dispatchers.IO) {
            administration.requirePasswords(config)
            if (!accounts.hasUsers()) throw ApiError(HttpStatusCode.Conflict, tr("Der Server ist noch nicht eingerichtet.", "The server has not been set up yet."))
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
                val real = RealName.of(request.firstName, request.lastName)
                if (!registrations.allow(call.address())) tooMany()
                check()
                withContext(Dispatchers.IO) {
                    val user = accounts.rename(administration.register(request.name, request.password, request.timezone), real)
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
            if (!accounts.knowsPassword(user, request.password)) throw ApiError(HttpStatusCode.UnprocessableEntity, tr("Das Passwort stimmt nicht.", "The password is wrong."))
            if (email == null) recovery.removeEmail(user) else mailing { letters.confirm(email, user.shown, recovery.changeEmail(user, email)) }
        }
        call.respond(HttpStatusCode.NoContent)
    }
}

internal fun <T> mailing(send: () -> T): T = try { send() } catch (e: MailException) {
    throw ApiError(HttpStatusCode.BadGateway, tr("Die Mail ließ sich nicht verschicken. Den Grund findet der Admin im Log des Servers.", "The email could not be sent. The admin will find the reason in the server log."))
}
