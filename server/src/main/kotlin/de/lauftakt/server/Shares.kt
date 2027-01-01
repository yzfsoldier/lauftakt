package de.lauftakt.server

import de.lauftakt.photo.Photo
import io.ktor.server.response.respondBytes
import io.ktor.http.ContentType
import de.lauftakt.tr
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.sql.Connection
import java.time.Clock
import java.time.Duration
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot

internal const val SHARED_PAGE = "/shared"
internal const val SHARED_API = "/api/shared"

/** Ein Lauf, den jeder mit dem Link sehen darf. */
class Share(val userId: Long, val runId: Long, val token: String, /** Start und Ziel fehlen auf der Karte. */ val hideEnds: Boolean, val zone: ZoneId, /** Dann verfällt der Link. */ val until: Long)

/** [url] ist null, wenn der Lauf nicht geteilt ist. */
@Serializable data class ShareAnswer(
    val url: String? = null, val hideEnds: Boolean = true, /** Ablauf des Links in Millisekunden. */ val until: Long? = null,
    /** So lange gilt ein neuer Link. */ val hours: Long = Shares.LIFETIME.toHours(),
)
@Serializable data class ShareRequest(val hideEnds: Boolean = true)
@Serializable data class ShareRow(val run: RunRow, val url: String, val hideEnds: Boolean, val until: Long)
@Serializable data class SharedRunAnswer(val run: RunAnswer, val timezone: String, val map: MapSource?)

/** Links zu einzelnen Läufen, gültig für [LIFETIME]. Der Schlüssel steht im Klartext in der Datenbank, damit der Nutzer seinen Link wieder abrufen kann. */
class Shares(private val db: Database, private val clock: Clock = Clock.systemUTC()) {
    fun find(userId: Long, runId: Long): Share? = list(userId).find { it.runId == runId }

    fun list(userId: Long): List<Share> = select("s.user_id = ?", userId)

    /** Nur solange es den Lauf gibt und das Konto nicht gesperrt ist. */
    fun open(token: String): Share? = select("s.token = ? AND u.locked = 0", token).singleOrNull()

    /** Abgelaufene Links gelten schon vorher nicht mehr, hier verschwinden sie auch aus der Datenbank. */
    fun purgeOld() = db.transaction { deleteOld() }

    private fun Connection.deleteOld() = update("DELETE FROM shares WHERE created_at <= ?", clock.millis() - LIFETIME.toMillis())

    private fun select(where: String, value: Any) = db.transaction {
        query(
            """SELECT s.user_id, s.run_id, s.token, s.hide_ends, u.timezone, s.created_at FROM shares s JOIN users u ON u.id = s.user_id
               JOIN runs r ON r.user_id = s.user_id AND r.id = s.run_id WHERE $where AND r.deleted_at IS NULL AND s.created_at > ? ORDER BY s.run_id DESC""",
            value, clock.millis() - LIFETIME.toMillis(),
        ) { Share(it.getLong(1), it.getLong(2), it.getString(3), it.getInt(4) != 0, ZoneId.of(it.getString(5)), it.getLong(6) + LIFETIME.toMillis()) }
    }

    /** Ein schon vorhandener Link bleibt gleich und gilt dadurch nicht länger. Null, wenn dieser Nutzer den Lauf nicht hat. */
    fun start(userId: Long, runId: Long, hideEnds: Boolean): Share? {
        db.transaction {
            deleteOld()
            update(
                """INSERT INTO shares (user_id, run_id, token, hide_ends, created_at)
                   SELECT user_id, id, ?, ?, ? FROM runs WHERE user_id = ? AND id = ? AND deleted_at IS NULL
                   ON CONFLICT (user_id, run_id) DO UPDATE SET hide_ends = excluded.hide_ends""",
                Passwords.randomToken(), if (hideEnds) 1 else 0, clock.millis(), userId, runId,
            )
        }
        return find(userId, runId)
    }

    /** Der Link gilt sofort nicht mehr; ein neuer sieht anders aus. */
    fun end(userId: Long, runId: Long) {
        db.transaction { update("DELETE FROM shares WHERE user_id = ? AND run_id = ?", userId, runId) }
    }

    companion object {
        val LIFETIME: Duration = Duration.ofHours(48)
    }
}

private fun Share?.answer(config: Config) = if (this == null) ShareAnswer() else ShareAnswer(url(config), hideEnds, until)
private fun Share.url(config: Config) = "${config.origin}$SHARED_PAGE/$token"

/** Für Browser und App gleich; [path] ist die Adresse des Laufs, der Zweig darüber prüft die Anmeldung. */
internal fun Route.shareRun(path: String, config: Config, shares: Shares) {
    get("$path/share") { call.respond(call.onRun { user, id -> shares.find(user, id).answer(config) }) }
    post("$path/share") {
        val request = call.receive<ShareRequest>()
        call.respond(call.onRun { user, id -> shares.start(user, id, request.hideEnds)?.answer(config) })
    }
    delete("$path/share") {
        call.onRun { user, id -> shares.end(user, id) }
        call.respond(HttpStatusCode.NoContent)
    }
}

internal fun Route.ownShares(config: Config, shares: Shares, store: RunStore) = get("/shares") {
    val user = call.session.user
    call.respond(
        withContext(Dispatchers.IO) {
            val places = store.places(user.id)
            shares.list(user.id).mapNotNull { share -> store.find(user.id, share.runId)?.let { ShareRow(it.row(places, ZoneId.of(user.timezone)), share.url(config), share.hideEnds, share.until) } }
        },
    )
}

/** Was Fremde von einem Lauf sehen dürfen. */
internal class VisibleRun(val run: RunAnswer, val zone: ZoneId, /** Start und Ziel fehlen. */ val hidden: Boolean)

/** Ohne Bewertung, Notizen und KI-Bericht. Auch der Name des Kontos steht nicht darin. Null, wenn der Link nicht gilt. */
internal fun sharedRun(token: String, shares: Shares, store: RunStore): VisibleRun? {
    val share = shares.open(token) ?: return null
    val stored = store.find(share.userId, share.runId) ?: return null
    val run = store.load(share.userId, share.runId)?.first ?: return null
    val answer = run.answer(stored, store.places(share.userId), share.zone).copy(rating = null, photos = store.photoAnswers(share.userId, share.runId))
    return VisibleRun(if (share.hideEnds) answer.copy(course = answer.course.withoutEnds()) else answer, share.zone, share.hideEnds)
}

/** Ohne Anmeldung: genau ein Lauf. */
internal fun Route.shared(config: Config, shares: Shares, store: RunStore) = get("/shared/{token}") {
    val answer = withContext(Dispatchers.IO) {
        sharedRun(call.parameters["token"].orEmpty(), shares, store)?.let { SharedRunAnswer(it.run, it.zone.id, config.sharedMap?.translated()) }
    } ?: throw ApiError(HttpStatusCode.NotFound, tr("Diesen Link gibt es nicht oder nicht mehr.", "This link does not exist or no longer works."))
    call.respond(answer)
}

/** Ein Bild aus einem geteilten Lauf, solange der Link gilt. */
internal fun Route.sharedPhoto(shares: Shares, store: RunStore) = get("/shared/{token}/photos/{photo}") {
    val image = withContext(Dispatchers.IO) {
        shares.open(call.parameters["token"].orEmpty())?.let { share -> Photo.of(share.runId, call.parameters["photo"].orEmpty())?.let { store.photo(share.userId, it) } }
    } ?: throw ApiError(HttpStatusCode.NotFound, tr("Dieses Bild gibt es nicht oder nicht mehr.", "This picture does not exist or is no longer available."))
    call.respondBytes(image, ContentType.Image.JPEG)
}

private const val HIDDEN_M = 200.0
private const val METERS_PER_DEGREE = 111_320.0

/** Entfernt alle Positionen im Umkreis von Start und Ziel, auch wenn der Lauf zwischendurch dort vorbeikommt. */
internal fun Course.withoutEnds(): Course {
    val places = latitude.indices.mapNotNull { i -> latitude[i]?.let { lat -> longitude[i]?.let { lat to it } } }
    val ends = listOfNotNull(places.firstOrNull(), places.lastOrNull())
    val hidden = latitude.indices.map { i ->
        val lat = latitude[i]
        val lon = longitude[i]
        lat == null || lon == null || ends.any { (y, x) -> hypot((lat - y) * METERS_PER_DEGREE, (lon - x) * METERS_PER_DEGREE * cos(y * PI / 180)) < HIDDEN_M }
    }
    return copy(latitude = latitude.mapIndexed { i, it -> it.takeUnless { hidden[i] } }, longitude = longitude.mapIndexed { i, it -> it.takeUnless { hidden[i] } })
}
