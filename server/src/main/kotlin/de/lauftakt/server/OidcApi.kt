package de.lauftakt.server

import de.lauftakt.tr
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.DateTimeException
import java.time.ZoneId

@Serializable data class OidcStartRequest(val timezone: String)
@Serializable data class OidcLinkRequest(val password: String)
@Serializable data class RedirectAnswer(val url: String)

private val log = LoggerFactory.getLogger("de.lauftakt.server.Oidc")

/** Anmeldung über den Anbieter, ohne bestehende Sitzung erreichbar. */
internal fun Route.oidcLogin(
    config: OidcConfig, client: OidcClient, accounts: Accounts, administration: Administration, cookies: SafeCookie, flowCookie: SafeCookie, clock: Clock,
) {
    val attempts = Throttle(50, clock)

    // Kein einfacher Link: Nur die eigene Seite darf eine Anmeldung beginnen.
    post("/oidc/login") {
        val request = call.receive<OidcStartRequest>()
        if (!attempts.allow(call.address())) tooMany()
        val timezone = try { ZoneId.of(request.timezone).id } catch (e: DateTimeException) { "UTC" }
        val (key, url) = begin(config) { client.start(timezone, null) }
        flowCookie.set(call, key)
        call.respond(RedirectAnswer(url))
    }
    // Hierher schickt der Anbieter den Browser zurück. Fehler zeigt die Weboberfläche.
    get("/oidc/callback") {
        val flow = client.take(flowCookie.get(call), call.parameters["state"])
        flowCookie.clear(call)
        val page = if (flow?.linkSession != null) "/account" else "/"
        val problem = try {
            if (flow == null) throw OidcException(OidcProblem.EXPIRED)
            if (call.parameters["error"] == "access_denied") throw OidcException(OidcProblem.DENIED)
            val code = call.parameters["code"]?.ifEmpty { null } ?: throw OidcException(OidcProblem.FAILED)
            withContext(Dispatchers.IO) {
                val person = client.finish(flow, code)
                if (flow.linkSession == null) {
                    val user = administration.enter(person, flow.timezone, config.adminGroup, config.createUsers)
                    cookies.set(call, accounts.startSession(user, call.device(), oidc = true))
                } else {
                    val session = cookies.get(call)?.let(accounts::session)
                    if (session?.id != flow.linkSession) throw OidcException(OidcProblem.EXPIRED)
                    administration.link(session.user, person)
                }
            }
            null
        } catch (e: OidcException) {
            if (e.problem == OidcProblem.FAILED) log.warn("Anmeldung über {} fehlgeschlagen: {}", config.label, reason(e))
            e.problem
        }
        call.respondRedirect(if (problem == null) page else "$page?error=${problem.code}")
    }
}

/** Das eigene Konto mit dem Anbieter verbinden. Beides verlangt das Passwort, damit immer ein Weg zurück bleibt. */
internal fun Route.oidcLink(server: Config, config: OidcConfig, client: OidcClient, accounts: Accounts, administration: Administration, flowCookie: SafeCookie, clock: Clock) {
    val attempts = Throttle(10, clock)
    fun check(user: User, password: String) {
        if (!attempts.allow("${user.id}")) tooMany()
        if (!accounts.knowsPassword(user, password)) throw ApiError(HttpStatusCode.UnprocessableEntity, tr("Das Passwort stimmt nicht.", "The password is wrong."))
        attempts.reset("${user.id}")
    }

    post("/me/oidc") {
        val request = call.receive<OidcLinkRequest>()
        val session = call.session
        val (key, url) = begin(config) {
            check(session.user, request.password)
            client.start(session.user.timezone, session.id)
        }
        flowCookie.set(call, key)
        call.respond(RedirectAnswer(url))
    }
    post("/me/oidc/remove") {
        val request = call.receive<OidcLinkRequest>()
        withContext(Dispatchers.IO) {
            check(call.session.user, request.password)
            administration.requirePasswords(server)
            administration.unlink(call.session.user)
        }
        call.respond(HttpStatusCode.NoContent)
    }
}

private suspend fun begin(config: OidcConfig, start: () -> Pair<String, String>) = try {
    withContext(Dispatchers.IO) { start() }
} catch (e: OidcException) {
    log.warn("{} ist nicht erreichbar oder falsch eingerichtet: {}", config.label, reason(e))
    throw ApiError(HttpStatusCode.BadGateway, tr("${config.label} ist gerade nicht erreichbar.", "${config.label} cannot be reached right now."))
}

/** Reicht zur Fehlersuche und enthält weder Code noch Token. */
private fun reason(e: OidcException) = e.cause?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: "keine Antwort mit Code"
