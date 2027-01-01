package de.lauftakt.server

import de.lauftakt.tr
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.time.Clock

@Serializable data class ManagedUserAnswer(
    val id: Long, val name: String, val admin: Boolean, val locked: Boolean, val self: Boolean, val createdAt: Long, val lastSeen: Long?,
    val devices: Int, val bytes: Long, val hasPassword: Boolean, val linked: Boolean, val email: String?,
    val firstName: String, val lastName: String,
)
@Serializable data class InviteAnswer(val id: Long, val createdBy: String, val expiresAt: Long, val email: String?)
@Serializable data class LogAnswer(val at: Long, val actor: String, val action: String)
@Serializable data class AdminAnswer(
    val users: List<ManagedUserAnswer>, val invites: List<InviteAnswer>, val log: List<LogAnswer>, val freeBytes: Long,
    val passwordLogin: Boolean, /** Dieser Admin ist über den Anbieter angemeldet und sperrt sich nicht aus. */ val canDisablePasswords: Boolean,
    /** Letzte nächtliche Kopie der Datenbank. */ val backupAt: Long?,
)
@Serializable data class NewUserRequest(val name: String)
@Serializable data class SwitchRequest(val on: Boolean)
@Serializable data class NewPasswordAnswer(val password: String)
@Serializable data class NewInviteRequest(val email: String? = null)
/** Ohne [url], wenn der Link per Mail hinausging. */
@Serializable data class NewInviteAnswer(val url: String? = null)
@Serializable data class InviteRequest(val token: String)
@Serializable data class AcceptRequest(val token: String, val name: String, val password: String, val timezone: String, val firstName: String = "", val lastName: String = "")

/** Nur nach [LoginRequired]. Die Rolle kommt bei jeder Anfrage frisch aus der Datenbank. */
private val AdminRequired = createRouteScopedPlugin("AdminRequired") {
    onCall { call ->
        if (call.session.user.role != Role.ADMIN) throw ApiError(HttpStatusCode.Forbidden, tr("Das dürfen nur Admins.", "Only admins may do that."))
    }
}

/** Konten verwalten. Läufe anderer Nutzer sind auch für Admins nicht erreichbar. */
internal fun Route.administration(config: Config, administration: Administration, runs: RunStore, letters: Letters?) = route("/admin") {
    install(AdminRequired)

    suspend fun ApplicationCall.change(action: (User, Long) -> Unit) {
        val id = parameters["id"]?.toLongOrNull() ?: throw ApiError(HttpStatusCode.NotFound, tr("Dieses Konto gibt es nicht.", "This account does not exist."))
        withContext(Dispatchers.IO) { action(session.user, id) }
        respond(HttpStatusCode.NoContent)
    }

    get {
        val session = call.session
        call.respond(
            withContext(Dispatchers.IO) {
                AdminAnswer(
                    administration.users().map {
                        ManagedUserAnswer(
                            it.user.id, it.user.name, it.user.role == Role.ADMIN, it.locked, it.user.id == session.user.id, it.createdAt, it.lastSeen,
                            it.devices, runs.size(it.user.id), it.hasPassword, it.linked, it.email,
                            it.user.real.first, it.user.real.last,
                        )
                    },
                    administration.invites().map { InviteAnswer(it.id, it.createdBy, it.expiresAt, it.email) },
                    administration.log().map { LogAnswer(it.at, LogText.show(it.actor), LogText.show(it.action)) },
                    runs.freeSpace(), config.oidc == null || administration.passwordLogin, config.oidc != null && session.oidc,
                    Backup.last(config.data),
                )
            },
        )
    }
    post("/users") {
        val request = call.receive<NewUserRequest>()
        withContext(Dispatchers.IO) {
            administration.requirePasswords(config)
            call.respond(NewPasswordAnswer(administration.createUser(call.session.user, request.name)))
        }
    }
    post("/users/{id}/lock") { call.receive<SwitchRequest>().let { call.change { admin, id -> administration.setLocked(admin, id, it.on) } } }
    post("/users/{id}/admin") {
        call.receive<SwitchRequest>().let { call.change { admin, id -> administration.setRole(admin, id, if (it.on) Role.ADMIN else Role.USER) } }
    }
    post("/users/{id}/logout") { call.change(administration::endSessions) }
    post("/users/{id}/password") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw ApiError(HttpStatusCode.NotFound, tr("Dieses Konto gibt es nicht.", "This account does not exist."))
        call.respond(NewPasswordAnswer(withContext(Dispatchers.IO) { administration.resetPassword(call.session.user, id) }))
    }
    delete("/users/{id}") { call.change { admin, id -> runs.remove(id) { administration.delete(admin, id) } } }
    post("/invites") {
        val email = call.receive<NewInviteRequest>().email?.let(Mailer::address)
        if (email != null && letters == null) throw ApiError(HttpStatusCode.Conflict, tr("Der Server kann keine Mails verschicken.", "The server cannot send emails."))
        val answer = withContext(Dispatchers.IO) {
            administration.requirePasswords(config)
            val admin = call.session.user
            val token = administration.invite(admin, email)
            if (email == null || letters == null) return@withContext NewInviteAnswer("${config.origin}/einladung#$token")
            try {
                mailing { letters.invite(email, admin.shown, token) }
            } catch (e: ApiError) {
                administration.dropInvite(token)
                throw e
            }
            NewInviteAnswer()
        }
        call.respond(answer)
    }
    delete("/invites/{id}") {
        val id = call.parameters["id"]?.toLongOrNull()
        withContext(Dispatchers.IO) { if (id != null) administration.revokeInvite(call.session.user, id) }
        call.respond(HttpStatusCode.NoContent)
    }
    post("/password-login") {
        val on = call.receive<SwitchRequest>().on
        if (!on && (config.oidc == null || !call.session.oidc)) {
            throw ApiError(HttpStatusCode.Conflict, tr("Melde dich zuerst über ${config.oidc?.label ?: "einen Anbieter"} an, damit du dich nicht aussperrst.", "Sign in through ${config.oidc?.label ?: "a provider"} first, so that you do not lock yourself out."))
        }
        withContext(Dispatchers.IO) { administration.setPasswordLogin(call.session.user.name, on) }
        call.respond(HttpStatusCode.NoContent)
    }
}

/** Ohne Anmeldung erreichbar, geschützt durch den Schlüssel im Einladungslink. */
internal fun Route.invites(config: Config, accounts: Accounts, administration: Administration, cookies: SafeCookie, clock: Clock) {
    val attempts = Throttle(30, clock)
    fun gone(): Nothing = throw ApiError(HttpStatusCode.NotFound, tr("Diese Einladung gilt nicht mehr. Bitte lass dir eine neue schicken.", "This invitation is no longer valid. Please ask for a new one."))

    post("/invite") {
        val request = call.receive<InviteRequest>()
        if (!attempts.allow(call.address())) tooMany()
        if (!withContext(Dispatchers.IO) { administration.isInvite(request.token) }) gone()
        call.respond(HttpStatusCode.NoContent)
    }
    post("/invite/accept") {
        val request = call.receive<AcceptRequest>()
        if (!attempts.allow(call.address())) tooMany()
        withContext(Dispatchers.IO) {
            administration.requirePasswords(config)
            val real = RealName.of(request.firstName, request.lastName)
            val user = administration.acceptInvite(request.token, request.name, request.password, request.timezone)?.let { accounts.rename(it, real) } ?: gone()
            cookies.set(call, accounts.startSession(user, call.device()))
            call.respond(user.answer())
        }
    }
}

/** Ohne Anbieter bleibt das Passwort der einzige Weg hinein, auch wenn es früher ausgeschaltet wurde. */
internal fun Administration.requirePasswords(config: Config) {
    if (config.oidc != null && !passwordLogin) {
        throw ApiError(HttpStatusCode.Forbidden, tr("Die Anmeldung mit Passwort ist ausgeschaltet. Bitte melde dich über ${config.oidc.label} an.", "Signing in with a password is switched off. Please sign in through ${config.oidc.label}."))
    }
}
