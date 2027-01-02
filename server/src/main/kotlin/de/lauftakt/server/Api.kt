package de.lauftakt.server

import de.lauftakt.photo.Photo
import de.lauftakt.sync.SharedSetting
import de.lauftakt.sync.Training
import de.lauftakt.tr
import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.CookieEncoding
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.defaultForFile
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.http.content.staticFiles
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.PayloadTooLargeException
import io.ktor.server.plugins.autohead.AutoHeadResponse
import io.ktor.server.plugins.bodylimit.RequestBodyLimit
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RouteSelector
import io.ktor.server.routing.RouteSelectorEvaluation
import io.ktor.server.routing.RoutingResolveContext
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.util.AttributeKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.time.Clock

@Serializable data class MapAnswer(val source: MapSource?)
@Serializable data class MapRequest(val dark: Boolean)
@Serializable data class ErrorAnswer(val error: String)
@Serializable data class StatusAnswer(
    val version: String, val setupNeeded: Boolean, val passwordLogin: Boolean, /** Name des Anbieters, null ohne. */ val oidc: String?,
    /** Der Server kann Mails verschicken. */ val mail: Boolean, /** Jeder darf ein Konto anlegen. */ val registration: Boolean,
    /** Womit die App erkennt, ob sie zum Server passt. */ val app: Int = APP_PROTOCOL,
)
@Serializable data class OwnLoginAnswer(val hasPassword: Boolean, val linked: Boolean, val email: String? = null)
@Serializable data class SetupRequest(val code: String, val name: String, val password: String, val timezone: String, val firstName: String = "", val lastName: String = "")
@Serializable data class LoginRequest(val name: String, val password: String)
@Serializable data class PasswordRequest(val current: String, val new: String)
@Serializable data class TimezoneRequest(val timezone: String)
@Serializable data class RealNameRequest(val firstName: String, val lastName: String)
/** [confirmation] ist das Passwort oder, wenn es keines gibt, der eigene Name. */
@Serializable data class LeaveRequest(val confirmation: String)
@Serializable data class UserAnswer(/** Benutzername */ val name: String, val admin: Boolean, val timezone: String, /** Leer ohne Angabe. */ val firstName: String, val lastName: String, /** Wie in [User]. */ val picture: Long, val privacy: PrivacyAnswer, val bio: String)
@Serializable data class DeviceAnswer(val id: Long, val name: String, val createdAt: Long, val lastSeen: Long, val current: Boolean)

/** Antwort mit Fehler; die Meldung ist für den Nutzer bestimmt. */
class ApiError(val status: HttpStatusCode, message: String) : Exception(message)

private val log = LoggerFactory.getLogger("de.lauftakt.server.Api")
private val SessionKey = AttributeKey<Session>("session")

/** Nur innerhalb von [LoginRequired] verfügbar. */
internal val ApplicationCall.session: Session get() = attributes[SessionKey]

val VERSION: String = Config::class.java.getResource("/version.txt")!!.readText().trim()

/** [setupCode] schützt die Einrichtung, solange es noch kein Konto gibt. */
fun Application.lauftakt(
    config: Config, accounts: Accounts, administration: Administration, recovery: Recovery, runs: RunStore, setupCode: String, clock: Clock = Clock.systemUTC(),
    surroundings: Surroundings = Surroundings.of(config, runs, clock), reports: Reports = Reports.of(config, runs, surroundings),
) {
    val cookies = SafeCookie(config, "lauftakt", Accounts.LIFETIME.toSeconds().toInt())
    val flowCookie = SafeCookie(config, "lauftakt-anmeldung", OidcClient.FLOW_LIFETIME_S)
    val letters = config.mail?.let { Letters(Mailer(it, config.origin), config.origin) }
    val oidc = config.oidc?.let { OidcClient(it, config.origin, clock) }
    val codes = AppCodes(clock)
    val shares = Shares(runs.db, clock)
    val pictures = Pictures(runs.db, clock)
    val people = People(runs.db, clock)
    val likes = LikeStore(runs.db, clock)
    val notices = NoticeStore(runs.db, config.mail != null)
    val followMails = letters?.let { FollowMails(notices, it, this, clock) }
    surroundings.start()
    monitor.subscribe(ApplicationStopped) {
        surroundings.close()
        reports.close()
    }
    languages()
    install(ContentNegotiation) { json() }
    install(AutoHeadResponse)
    install(RequestBodyLimit) {
        bodyLimit { call ->
            when (call.request.path()) {
                IMPORT_PATH -> RunStore.MAX_UPLOAD
                UPLOAD_PATH -> RunStore.MAX_BYTES.toLong()
                in PICTURE_PATHS -> Pictures.MAX_UPLOAD
                else -> if (PHOTO_PATH.matches(call.request.path())) Photo.MAX_BYTES.toLong() else 64 * 1024
            }
        }
    }
    install(StatusPages) {
        exception<ApiError> { call, e -> call.respond(e.status, ErrorAnswer(e.message!!)) }
        exception<InvalidInput> { call, e -> call.respond(HttpStatusCode.UnprocessableEntity, ErrorAnswer(e.message!!)) }
        exception<BadRequestException> { call, _ -> call.respond(HttpStatusCode.BadRequest, ErrorAnswer(tr("Die Anfrage ist unvollständig oder fehlerhaft.", "The request is incomplete or faulty."))) }
        exception<PayloadTooLargeException> { call, _ -> call.respond(HttpStatusCode.PayloadTooLarge, ErrorAnswer(tr("Die Anfrage ist zu groß.", "The request is too large."))) }
        exception<Throwable> { call, e ->
            log.error("Fehler bei {} {}", call.request.httpMethod.value, call.request.path(), e)
            call.respond(HttpStatusCode.InternalServerError, ErrorAnswer(tr("Auf dem Server ist ein Fehler aufgetreten.", "An error occurred on the server.")))
        }
    }
    install(SafeHeaders) { mapHosts = listOfNotNull(config.map?.host, config.sharedMap?.host).distinct() }
    install(SameOrigin) { origin = config.origin }

    routing {
        get("/health") {
            withContext(Dispatchers.IO) { accounts.hasUsers() }
            call.respond(mapOf("status" to "ok"))
        }
        route("/api") {
            open(config, accounts, administration, cookies, setupCode, clock)
            invites(config, accounts, administration, cookies, clock)
            recovery(config, accounts, administration, recovery, letters, cookies, clock)
            if (oidc != null) oidcLogin(config.oidc, oidc, accounts, administration, cookies, flowCookie, clock)
            appToken(codes, accounts, clock)
            shared(config, shares, runs)
            sharedPicture(config, shares, runs)
            sharedPhoto(shares, runs)
            protected("App") {
                install(LoginRequired) { this.accounts = accounts }
                sync(config, accounts, people, likes, notices, runs, surroundings, reports)
                syncServices(runs, reports)
                syncShoes(runs)
                syncPhotos(runs)
                shareRun("/sync/runs/{id}", config, shares)
                trash("/sync/trash", runs)
                profile("/sync/profile", accounts, pictures) { it.profile() }
                feed("/sync/feed", people, likes, runs)
                people("/sync/people", people, likes, runs, pictures, followMails)
                notices("/sync/profile", notices)
                seenRecording(people, likes, runs)
            }
            protected("Browser") {
                install(LoginRequired) {
                    this.accounts = accounts
                    this.cookies = cookies
                }
                appCode(codes)
                account(accounts, administration, notices, runs, cookies, clock)
                if (oidc != null) oidcLink(config, config.oidc, oidc, accounts, administration, flowCookie, clock)
                if (letters != null) ownEmail(accounts, recovery, letters, clock)
                administration(config, administration, runs, letters)
                runs(runs, likes, surroundings, clock)
                trash("/trash", runs)
                profile("/me", accounts, pictures) { it.answer() }
                feed("/feed", people, likes, runs)
                people("/people", people, likes, runs, pictures, followMails)
                notices("/me", notices)
                seenRun(people, likes, runs)
                services(runs, reports, clock)
                shoes(runs)
                photos(runs)
                shareRun("/runs/{id}", config, shares)
                ownShares(config, shares, runs)
                // null heißt: Karte ausgeschaltet
                get("/map") {
                    val map = config.map?.translated()
                    val dark = map != null && withContext(Dispatchers.IO) { runs.training(call.session.user.id) }[Training.DARK_MAP]?.value == Training.ON
                    call.respond(MapAnswer(if (dark) map?.darkened() else map))
                }
                post("/me/map") {
                    val value = if (call.receive<MapRequest>().dark) Training.ON else Training.OFF
                    withContext(Dispatchers.IO) { runs.saveTraining(call.session.user.id, mapOf(Training.DARK_MAP to SharedSetting(value, clock.millis()))) }
                    call.respond(HttpStatusCode.NoContent)
                }
            }
            route("{...}") { handle { throw ApiError(HttpStatusCode.NotFound, tr("Das gibt es hier nicht.", "There is nothing here.")) } }
        }
        config.web?.let { directory ->
            sharedPage(config, directory, shares, runs)
            // Diese Dateinamen enthalten eine Prüfsumme ihres Inhalts. Fehlt eine, darf keine Startseite an ihre Stelle treten.
            staticFiles("/assets", directory.resolve("assets").toFile(), index = null) {
                contentType { file -> if (file.extension == "js") ContentType.Text.JavaScript else ContentType.defaultForFile(file) }
                cacheControl { listOf(CacheControl.MaxAge(365 * 24 * 3600, visibility = CacheControl.Visibility.Public)) }
            }
            staticFiles("/", directory.toFile()) {
                // Alle übrigen Adressen gehören der Weboberfläche.
                default("index.html")
                cacheControl { listOf(CacheControl.NoCache(null)) }
            }
        }
    }
}

/** Eigener Zweig, damit der Anmeldeschutz nicht auf die offenen Adressen daneben wirkt. */
private fun Route.protected(who: String, build: Route.() -> Unit) {
    val transparent = object : RouteSelector() {
        override suspend fun evaluate(context: RoutingResolveContext, segmentIndex: Int) = RouteSelectorEvaluation.Transparent
        override fun toString() = "(angemeldet: $who)"
    }
    createChild(transparent).build()
}

/** Ohne Anmeldung erreichbar. Hier gehört sonst nichts hin. */
private fun Route.open(config: Config, accounts: Accounts, administration: Administration, cookies: SafeCookie, setupCode: String, clock: Clock) {
    val setupAttempts = Throttle(10, clock)
    val loginsByName = Throttle(100, clock)
    val loginsByAddress = Throttle(50, clock)
    val loginsByBoth = Throttle(10, clock)

    get("/status") {
        call.respond(
            withContext(Dispatchers.IO) {
                StatusAnswer(VERSION, !accounts.hasUsers(), config.oidc == null || administration.passwordLogin, config.oidc?.label, config.mail != null, config.registration)
            },
        )
    }
    post("/setup") {
        val request = call.receive<SetupRequest>()
        withContext(Dispatchers.IO) {
            if (accounts.hasUsers()) throw ApiError(HttpStatusCode.Conflict, tr("Der Server ist schon eingerichtet.", "The server has already been set up."))
            if (!setupAttempts.allow(call.address())) tooMany()
            if (!MessageDigest.isEqual(request.code.trim().lowercase().toByteArray(), setupCode.toByteArray())) {
                throw ApiError(HttpStatusCode.Forbidden, tr("Der Einrichtungscode stimmt nicht. Er steht im Log des Servers.", "The setup code is wrong. You will find it in the server log."))
            }
            val real = RealName.of(request.firstName, request.lastName)
            val user = accounts.createFirstAdmin(request.name, request.password, request.timezone)?.let { accounts.rename(it, real) }
                ?: throw ApiError(HttpStatusCode.Conflict, tr("Der Server ist schon eingerichtet.", "The server has already been set up."))
            cookies.set(call, accounts.startSession(user, call.device()))
            call.respond(user.answer())
        }
    }
    post("/login") {
        val request = call.receive<LoginRequest>()
        val name = Accounts.normalize(request.name).take(100)
        val address = call.address()
        // Beide Grenzen je Name: die enge trifft nur eine Adresse, damit niemand andere aussperren kann.
        if (!loginsByAddress.allow(address) || !loginsByBoth.allow("$address $name") || !loginsByName.allow(name)) tooMany()
        withContext(Dispatchers.IO) {
            administration.requirePasswords(config)
            val user = accounts.login(name, request.password)
                ?: throw ApiError(HttpStatusCode.Unauthorized, tr("Benutzername oder Passwort stimmt nicht.", "The username or password is wrong."))
            loginsByBoth.reset("$address $name")
            loginsByName.reset(name)
            cookies.set(call, accounts.startSession(user, call.device()))
            call.respond(user.answer())
        }
    }
}

/** Eigenes Konto. Jeder Zugriff ist an den angemeldeten Nutzer gebunden. */
private fun Route.account(accounts: Accounts, administration: Administration, notices: NoticeStore, runs: RunStore, cookies: SafeCookie, clock: Clock) {
    val passwordAttempts = Throttle(10, clock)

    get("/me") {
        withContext(Dispatchers.IO) { notices.rememberLanguage(call.session.user.id) }
        call.respond(call.session.user.answer())
    }
    get("/me/login") {
        val user = call.session.user
        call.respond(withContext(Dispatchers.IO) { OwnLoginAnswer(accounts.hasPassword(user), administration.isLinked(user), accounts.email(user)) })
    }
    post("/logout") {
        withContext(Dispatchers.IO) { accounts.endSession(call.session.user, call.session.id) }
        cookies.clear(call)
        call.respond(HttpStatusCode.NoContent)
    }
    post("/me/password") {
        val request = call.receive<PasswordRequest>()
        val key = "${call.session.user.id}"
        if (!passwordAttempts.allow(key)) tooMany()
        val changed = withContext(Dispatchers.IO) { accounts.changePassword(call.session, request.current, request.new) }
        if (!changed) throw ApiError(HttpStatusCode.UnprocessableEntity, tr("Das bisherige Passwort stimmt nicht.", "The current password is wrong."))
        passwordAttempts.reset(key)
        call.respond(HttpStatusCode.NoContent)
    }
    post("/me/delete") {
        val request = call.receive<LeaveRequest>()
        val user = call.session.user
        if (!passwordAttempts.allow("${user.id}")) tooMany()
        withContext(Dispatchers.IO) {
            if (accounts.hasPassword(user)) {
                if (!accounts.knowsPassword(user, request.confirmation)) throw InvalidInput(tr("Das Passwort stimmt nicht.", "The password is wrong."))
            } else if (Accounts.normalize(request.confirmation) != user.name) throw InvalidInput(tr("Der eingegebene Benutzername stimmt nicht.", "The username you entered is wrong."))
            runs.remove(user.id) { administration.leave(user) }
        }
        cookies.clear(call)
        call.respond(HttpStatusCode.NoContent)
    }
    get("/me/devices") {
        val devices = withContext(Dispatchers.IO) { accounts.devices(call.session.user) }
        call.respond(devices.map { DeviceAnswer(it.id, it.name, it.createdAt, it.lastSeen, it.id == call.session.id) })
    }
    delete("/me/devices/{id}") {
        val id = call.parameters["id"]?.toLongOrNull()
        if (id == null || !withContext(Dispatchers.IO) { accounts.endSession(call.session.user, id) }) {
            throw ApiError(HttpStatusCode.NotFound, tr("Dieses Gerät ist nicht mehr angemeldet.", "This device is no longer signed in."))
        }
        if (id == call.session.id) cookies.clear(call)
        call.respond(HttpStatusCode.NoContent)
    }
}

internal fun User.answer() = UserAnswer(name, role == Role.ADMIN, timezone, real.first, real.last, picture, privacy.answer(), bio)

internal fun tooMany(): Nothing =
    throw ApiError(HttpStatusCode.TooManyRequests, tr("Zu viele Versuche. Bitte warte 15 Minuten.", "Too many attempts. Please wait 15 minutes."))

/** Den letzten Eintrag setzt der eigene Reverse Proxy, die davor kann der Absender erfinden. */
internal fun ApplicationCall.address(): String =
    request.header(HttpHeaders.XForwardedFor)?.substringAfterLast(',')?.trim()?.take(60)?.ifEmpty { null } ?: request.origin.remoteAddress

internal fun ApplicationCall.device(): String = deviceName(request.header(HttpHeaders.UserAgent).orEmpty())

/** Reicht, um eigene Geräte in der Liste wiederzuerkennen. */
internal fun deviceName(agent: String): String {
    fun find(vararg names: Pair<String, String>) = names.firstOrNull { it.first in agent }?.second
    val browser = find("Edg/" to "Edge", "OPR/" to "Opera", "Firefox/" to "Firefox", "SamsungBrowser/" to "Samsung Internet", "Chrome/" to "Chrome", "Safari/" to "Safari")
    val system = find("Android" to "Android", "iPhone" to "iPhone", "iPad" to "iPad", "Windows" to "Windows", "Mac OS X" to "Mac", "Linux" to "Linux")
    return listOfNotNull(browser ?: tr("Unbekannter Browser", "Unknown browser"), system).joinToString(tr(" auf ", " on "))
}

/** Für Skripte unlesbar und nur an diesen Server geschickt. */
internal class SafeCookie(private val config: Config, name: String, private val lifetimeS: Int) {
    /** Das Präfix verbietet dem Browser, das Cookie von einer anderen Subdomain anzunehmen. */
    private val name = if (config.secure) "__Host-$name" else name

    fun get(call: ApplicationCall): String? = call.request.cookies[name, CookieEncoding.RAW]

    fun set(call: ApplicationCall, token: String) = append(call, token, lifetimeS)

    fun clear(call: ApplicationCall) = append(call, "", 0)

    private fun append(call: ApplicationCall, value: String, maxAge: Int) = call.response.cookies.append(
        Cookie(name, value, CookieEncoding.RAW, maxAge, path = "/", secure = config.secure, httpOnly = true, extensions = mapOf("SameSite" to "Lax")),
    )
}

private class LoginConfig {
    lateinit var accounts: Accounts
    /** Null: Statt des Cookies gilt der Schlüssel der App. */
    var cookies: SafeCookie? = null
}

private val LoginRequired = createRouteScopedPlugin("LoginRequired", ::LoginConfig) {
    val accounts = pluginConfig.accounts
    val cookies = pluginConfig.cookies
    onCall { call ->
        val token = if (cookies != null) cookies.get(call)
        else call.request.header(HttpHeaders.Authorization)?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")
        val session = token?.let { withContext(Dispatchers.IO) { accounts.session(it, app = cookies == null) } }
            ?: throw ApiError(HttpStatusCode.Unauthorized, tr("Bitte melde dich an.", "Please sign in."))
        if (session.renewed) cookies?.set(call, token)
        call.attributes.put(SessionKey, session)
    }
}

private class OriginConfig {
    var origin = ""
}

/** Änderungen nimmt der Server nur von der eigenen Seite an, nicht von Formularen fremder Seiten (CSRF). */
private val SameOrigin = createApplicationPlugin("SameOrigin", ::OriginConfig) {
    val origin = pluginConfig.origin
    onCall { call ->
        val reading = call.request.httpMethod in setOf(HttpMethod.Get, HttpMethod.Head, HttpMethod.Options)
        // Diese Adressen beachten kein Cookie, eine fremde Seite könnte dort also nichts im Namen des Nutzers tun.
        val forApp = call.request.path().let { it == APP_TOKEN_PATH || it.startsWith("$SYNC_PATH/") }
        if (!reading && !forApp && call.request.header(HttpHeaders.Origin) != origin) {
            throw ApiError(HttpStatusCode.Forbidden, tr("Die Anfrage kommt nicht von $origin. Stimmt LAUFTAKT_URL mit der Adresse im Browser überein?", "The request does not come from $origin. Does LAUFTAKT_URL match the address in the browser?"))
        }
    }
}

private class HeaderConfig {
    /** Eigene Karte und die für geteilte Läufe. */
    var mapHosts: List<String> = emptyList()
}

private val SafeHeaders = createApplicationPlugin("SafeHeaders", ::HeaderConfig) {
    val images = (listOf("'self'", "data:") + pluginConfig.mapHosts).joinToString(" ")
    onCall { call ->
        call.response.header("Content-Security-Policy", "default-src 'self'; img-src $images; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'")
        call.response.header("X-Content-Type-Options", "nosniff")
        call.response.header("Referrer-Policy", "same-origin")
        // Wer einen Lauf teilt, will ihn nicht in Suchmaschinen finden.
        if (listOf(SHARED_PAGE, SHARED_API).any { call.request.path().startsWith("$it/") }) call.response.header("X-Robots-Tag", "noindex, nofollow")
        if (call.request.path().startsWith("/api")) call.response.header(HttpHeaders.CacheControl, "no-store")
    }
}
