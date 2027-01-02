package de.lauftakt.server

import de.lauftakt.tr
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.request.receiveStream
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.time.Clock
import java.util.Base64

/** Erhöhen, wenn ältere Apps mit den Adressen hier nicht mehr zurechtkommen; gleich ServerClient.PROTOCOL in der App. */
internal const val APP_PROTOCOL = 1

internal const val APP_TOKEN_PATH = "/api/app/token"
internal const val SYNC_PATH = "/api/sync"
internal const val UPLOAD_PATH = "$SYNC_PATH/runs"

@Serializable data class AppCodeRequest(val challenge: String, val device: String)
@Serializable data class AppCodeAnswer(val code: String)
@Serializable data class AppTokenRequest(val code: String, val verifier: String)
@Serializable data class AppTokenAnswer(val token: String, val user: String)
@Serializable data class SyncRun(
    val id: Long, /** SHA-256 der CSV-Datei. */ val hash: String?, val rating: String?, /** 0 bei unbekannt. */ val ratingAt: Long,
    /** JSON wie in der App. */ val weather: String? = null, /** 0 ohne Bericht. */ val reportAt: Long = 0,
    /** Eigener Name (ab 0.20), leer ohne. */ val title: String, val titleAt: Long,
)
/** An [deleted] erkennt die App, dass der Server beide Richtungen kann (ab 0.5). */
@Serializable data class SyncAnswer(
    val user: String, val runs: List<SyncRun>, val deleted: List<Long>, /** Für die Karte von CARTO, null ohne. */ val mapKey: String?,
    /** Ortsnamen nach Gegend. */ val places: Map<String, String>, val settings: Map<String, SettingValue>, /** Der Server kann Berichte erstellen. */ val reports: Boolean,
    /** Damit sucht die App auf GitHub nach Updates, null ohne. */ val updateKey: String?,
    /** Läufe lassen sich teilen (ab 0.8). */ val sharing: Boolean,
    /** Einträge von ShoeBox (ab 0.9). */ val shoes: Map<String, SettingValue>,
    /** Die App kann den Papierkorb zeigen (ab 0.12). */ val trash: Boolean = true,
    /** Vorname zum Anzeigen, leer ohne (ab 0.12). user bleibt der Benutzername, daran erkennt die App das Konto. */ val firstName: String = "",
    /** Für die Profilseite (ab 0.13). */ val profile: ProfileAnswer,
    /** Dateinamen der Bilder und der gelöschten Bilder (ab 0.20). */ val photos: List<String>, val deletedPhotos: List<String>,
    /** Beschreibungen nach Dateinamen des Bilds (ab 0.21). */ val captions: Map<String, SettingValue>,
    /** Offene Anfragen zum Folgen (ab 0.25). Daran erkennt die App auch, dass es Leute gibt. */ val requests: Int,
    /** Benachrichtigungen (ab 0.26). */ val notices: NoticesAnswer,
    /** Namen derer, denen ein Lauf gefällt, nach Kennung des Laufs (ab 0.28). */ val likes: Map<Long, List<String>>,
    /** Es gibt den Feed (ab 0.30). */ val feed: Boolean = true,
    /** settings darf Training.DARK_MAP enthalten (ab 0.31). */ val darkMap: Boolean = true,
)
@Serializable data class RatingRequest(/** JSON wie in der App; null entfernt die Bewertung. */ val rating: String?, val changedAt: Long? = null)
@Serializable data class UploadAnswer(/** added, completed, known oder deleted */ val result: String)

/** Codes, mit denen die App ihren Schlüssel abholt. Sie gelten einmal, kurz und nur zusammen mit dem Geheimnis der App (PKCE). */
class AppCodes(private val clock: Clock) {
    private class Waiting(val session: Long, val challenge: String, val device: String, val expires: Long)

    private val waiting = mutableMapOf<String, Waiting>()

    @Synchronized
    fun create(session: Session, challenge: String, device: String): String {
        if (!CHALLENGE.matches(challenge)) throw InvalidInput(tr("Der Link aus der App ist unvollständig. Bitte beginne dort noch einmal.", "The link from the app is incomplete. Please start again in the app."))
        val now = clock.millis()
        // Je Sitzung nur einer, sonst könnte sich der Speicher füllen.
        waiting.values.removeIf { it.expires <= now || it.session == session.id }
        val code = Passwords.randomToken()
        waiting[Accounts.digest(code)] = Waiting(session.id, challenge, deviceLabel(device), now + LIFETIME_MS)
        return code
    }

    /** Sitzung im Browser und Name des Geräts; null, wenn der Code nicht (mehr) gilt. */
    @Synchronized
    fun take(code: String, verifier: String): Pair<Long, String>? {
        val found = waiting.remove(Accounts.digest(code)) ?: return null
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        return (found.session to found.device).takeIf { found.expires > clock.millis() && MessageDigest.isEqual(challenge.toByteArray(), found.challenge.toByteArray()) }
    }

    private fun deviceLabel(device: String) =
        tr("Lauftakt-App auf ${device.filter { it.isLetterOrDigit() || it in " .-_()+" }.trim().take(40).ifEmpty { "Android" }}", "Lauftakt app on ${device.filter { it.isLetterOrDigit() || it in " .-_()+" }.trim().take(40).ifEmpty { "Android" }}")

    private companion object {
        const val LIFETIME_MS = 5 * 60_000L
        val CHALLENGE = Regex("[A-Za-z0-9_-]{43}")
    }
}

/** Im Browser: Der angemeldete Nutzer erlaubt der App den Zugriff. */
internal fun Route.appCode(codes: AppCodes) {
    post("/app/code") {
        val request = call.receive<AppCodeRequest>()
        call.respond(AppCodeAnswer(codes.create(call.session, request.challenge, request.device)))
    }
}

/** Die App tauscht den Code gegen ihren Schlüssel. */
internal fun Route.appToken(codes: AppCodes, accounts: Accounts, clock: Clock) {
    val attempts = Throttle(30, clock)
    post("/app/token") {
        val request = call.receive<AppTokenRequest>()
        if (!attempts.allow(call.address())) tooMany()
        val (token, user) = withContext(Dispatchers.IO) {
            codes.take(request.code, request.verifier)?.let { (session, device) -> accounts.startAppSession(session, device) }
        } ?: throw ApiError(HttpStatusCode.Forbidden, tr("Die Anmeldung ist abgelaufen. Bitte beginne in der App noch einmal.", "The sign-in has expired. Please start again in the app."))
        call.respond(AppTokenAnswer(token, user.name))
    }
}

/** Nur mit dem Schlüssel der App erreichbar. Alles hier ist an ihren Nutzer gebunden. */
internal fun Route.sync(config: Config, accounts: Accounts, people: People, likes: LikeStore, notices: NoticeStore, store: RunStore, surroundings: Surroundings, reports: Reports) {
    get("/sync") {
        val user = call.session.user
        call.respond(
            withContext(Dispatchers.IO) {
                val (photos, deletedPhotos) = store.photoStates(user.id)
                SyncAnswer(
                    user.name, store.states(user.id), store.deleted(user.id), config.appMapKey, store.places(user.id),
                    store.training(user.id).mapValues { SettingValue(it.value.value, it.value.at) }, reports.available, config.updateKey, true,
                    store.shoes.box(user.id).entries.mapValues { SettingValue(it.value.value, it.value.at) },
                    firstName = user.real.first, profile = user.profile(), photos = photos, deletedPhotos = deletedPhotos,
                    captions = store.captions(user.id).mapValues { SettingValue(it.value.value, it.value.at) },
                    requests = people.all(user.id).requests.size, notices = notices.of(user.id).answer(), likes = likes.names(user.id),
                )
            },
        )
    }
    post("/sync/runs") {
        val user = call.session.user
        val restore = call.request.queryParameters["restore"] == "1"
        val result = withContext(Dispatchers.IO) { call.receiveStream().use { store.upload(user.id, it, restore) } }
        surroundings.request()
        when {
            result.added > 0 -> call.respond(UploadAnswer("added"))
            result.completed > 0 -> call.respond(UploadAnswer("completed"))
            result.known > 0 -> call.respond(UploadAnswer("known"))
            result.trashed > 0 -> call.respond(UploadAnswer("deleted"))
            else -> throw ApiError(HttpStatusCode.UnprocessableEntity, tr("Diese Aufzeichnung ist nicht lesbar.", "This recording cannot be read."))
        }
    }
    get("/sync/runs/{id}") {
        call.respondBytes(call.onRun { user, id -> store.csv(user, id) }, ContentType.Text.CSV)
    }
    delete("/sync/runs/{id}") {
        // Schon gelöscht ist auch gut: Die App wiederholt nach einem Abbruch.
        call.onRun { user, id -> store.delete(user, id) }
        call.respond(HttpStatusCode.NoContent)
    }
    put("/sync/runs/{id}/rating") {
        val request = call.receive<RatingRequest>()
        val id = call.parameters["id"]?.toLongOrNull()
        if (id == null || !withContext(Dispatchers.IO) { store.rate(call.session.user.id, id, request.rating, request.changedAt) }) {
            throw ApiError(HttpStatusCode.NotFound, tr("Diesen Lauf gibt es nicht.", "This run does not exist."))
        }
        call.respond(HttpStatusCode.NoContent)
    }
    put("/sync/runs/{id}/name") {
        val request = call.receive<NameRequest>()
        call.done { user, id -> store.rename(user, id, request.name, request.changedAt ?: 0) }
    }
    post("/sync/logout") {
        withContext(Dispatchers.IO) { accounts.endSession(call.session.user, call.session.id) }
        call.respond(HttpStatusCode.NoContent)
    }
}
