package de.lauftakt.server

import de.lauftakt.photo.Photo
import de.lauftakt.social.Audience
import de.lauftakt.tr
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.sql.Connection
import java.time.Clock
import java.time.ZoneId

/** Ein anderes Konto aus Sicht des angemeldeten Nutzers. Nachname und E-Mail-Adresse bleiben privat. */
@Serializable data class PersonAnswer(
    val id: Long, /** Vorname, sonst der Benutzername. */ val name: String, val username: String, /** Folgen geht ohne Zustimmung. */ val open: Boolean,
    /** Ich folge. */ val following: Boolean, /** Ich habe angefragt. */ val requested: Boolean,
    /** Folgt mir. */ val followsMe: Boolean, /** Möchte mir folgen. */ val asksMe: Boolean, /** Ich darf die Läufe sehen. */ val visible: Boolean,
    /** Stand des Profilbilds; 0 ohne oder wenn ich es nicht sehen darf. */ val picture: Long,
    /** Leer ohne oder wenn ich sie nicht lesen darf. */ val bio: String,
)
/** [following] enthält auch eigene, noch offene Anfragen. */
@Serializable data class PeopleAnswer(val requests: List<PersonAnswer>, val following: List<PersonAnswer>, val followers: List<PersonAnswer>)
/** [runs] ist null, wenn ich sie nicht sehen darf. */
@Serializable data class PersonRunsAnswer(val person: PersonAnswer, val runs: List<RunRow>?, val timezone: String)
@Serializable data class SeenRunAnswer(val person: PersonAnswer, val run: RunAnswer, val timezone: String, val likes: LikesAnswer)
/** Für die App: Sie wertet die Aufzeichnung selbst aus, wie bei eigenen Läufen. */
@Serializable data class SeenRecordingAnswer(val name: String, /** JSON wie in der App. */ val weather: String?, val photos: List<PhotoAnswer>, val csv: String, /** Ab 0.28. */ val likes: LikesAnswer)

/** Wer wem folgt. Was jemand sehen darf, entscheidet nur [find] mit [PersonAnswer.visible], [PersonAnswer.picture] und [PersonAnswer.bio]. */
class People(private val db: Database, private val clock: Clock = Clock.systemUTC()) {
    private class Found(val person: PersonAnswer, val zone: String)

    /** Null auch bei gesperrten Konten und dem eigenen. */
    fun find(me: Long, id: Long): PersonAnswer? = db.transaction { select(me, id) }.singleOrNull()?.person

    fun zone(me: Long, id: Long): ZoneId? = db.transaction { select(me, id) }.singleOrNull()?.let { ZoneId.of(it.zone) }

    /** Denen ich folge und deren Läufe ich sehen darf, mit ihrer Zeitzone. */
    fun followed(me: Long): List<Pair<PersonAnswer, ZoneId>> = db.transaction { select(me) }.filter { it.person.following && it.person.visible }.map { it.person to ZoneId.of(it.zone) }

    fun all(me: Long): PeopleAnswer = db.transaction { select(me) }.map(Found::person).let { all ->
        PeopleAnswer(all.filter { it.asksMe }, all.filter { it.following || it.requested }, all.filter { it.followsMe })
    }

    /** Sucht im Benutzernamen und Vornamen. Nach dem Nachnamen nicht, sonst ließe er sich erraten. */
    fun search(me: Long, text: String): List<PersonAnswer> {
        val wanted = Accounts.normalize(text.removePrefix("@"))
        if (wanted.length < MIN_SEARCH) return emptyList()
        return db.transaction { select(me) }.map(Found::person).filter { wanted in it.username || wanted in Accounts.normalize(it.name) }
            .sortedBy { !(it.username.startsWith(wanted) || Accounts.normalize(it.name).startsWith(wanted)) }.take(MAX_HITS)
    }

    /** Offenen Konten folgt man sofort, bei privaten entsteht eine Anfrage. */
    fun follow(me: Long, id: Long): PersonAnswer? = change(me, id) {
        update(
            """INSERT INTO follows (follower_id, followed_id, accepted, created_at) SELECT ?, id, open_account, ? FROM users WHERE id = ?
               ON CONFLICT (follower_id, followed_id) DO UPDATE SET accepted = MAX(accepted, excluded.accepted)""", me, clock.millis(), id,
        )
    }

    /** Auch eine noch offene Anfrage. */
    fun unfollow(me: Long, id: Long): PersonAnswer? = change(me, id) { update("DELETE FROM follows WHERE follower_id = ? AND followed_id = ?", me, id) }

    /** Ohne Anfrage ändert sich nichts. */
    fun accept(me: Long, id: Long): PersonAnswer? = change(me, id) { update("UPDATE follows SET accepted = 1 WHERE follower_id = ? AND followed_id = ?", id, me) }

    /** Lehnt die Anfrage ab oder entfernt den Follower. */
    fun remove(me: Long, id: Long): PersonAnswer? = change(me, id) { update("DELETE FROM follows WHERE follower_id = ? AND followed_id = ?", id, me) }

    private fun change(me: Long, id: Long, action: Connection.() -> Unit): PersonAnswer? = db.transaction {
        if (select(me, id).isEmpty()) return@transaction null
        action()
        select(me, id).single().person
    }

    private fun Connection.select(me: Long, id: Long? = null): List<Found> = query(
        """SELECT u.id, u.name, u.first_name, u.open_account, u.run_audience, IFNULL(mine.accepted, -1), IFNULL(theirs.accepted, -1), u.timezone, u.picture_audience, IFNULL(u.picture_at, 0), u.bio_audience, u.bio FROM users u
           LEFT JOIN follows mine ON mine.follower_id = ? AND mine.followed_id = u.id
           LEFT JOIN follows theirs ON theirs.follower_id = u.id AND theirs.followed_id = ?
           WHERE u.locked = 0 AND u.id <> ? AND u.id = IFNULL(?, u.id) ORDER BY u.name""", me, me, me, id,
    ) {
        val following = it.getInt(6) == 1
        fun allows(column: Int) = when (Audience.of(it.getString(column))) {
            Audience.EVERYONE -> true
            Audience.FOLLOWERS -> following
            Audience.ME, null -> false
        }
        Found(
            PersonAnswer(it.getLong(1), it.getString(3).ifEmpty { it.getString(2) }, it.getString(2), it.getInt(4) != 0, following, it.getInt(6) == 0, it.getInt(7) == 1, it.getInt(7) == 0, allows(5), if (allows(9)) it.getLong(10) else 0, if (allows(11)) it.getString(12) else ""),
            it.getString(8),
        )
    }

    private companion object {
        /** Einzelne Buchstaben würden nur alle Konten auflisten. */
        const val MIN_SEARCH = 2
        const val MAX_HITS = 20
    }
}

private fun ApplicationCall.number(name: String) = parameters[name]?.toLongOrNull()

private suspend fun ApplicationCall.onPerson(action: (me: Long, id: Long) -> PersonAnswer?): PersonAnswer =
    number("person")?.let { id -> withContext(Dispatchers.IO) { action(session.user.id, id) } } ?: throw ApiError(HttpStatusCode.NotFound, tr("Dieses Konto gibt es nicht.", "This account does not exist."))

/** Der einzige Weg zu fremden Läufen: [action] läuft nur, wenn der Besitzer es erlaubt. Warum etwas fehlt, verrät die Antwort nicht. */
private suspend fun <T : Any> ApplicationCall.onSeenRun(people: People, action: (person: PersonAnswer, id: Long) -> T?): T {
    val id = number("id")
    val owner = number("person")
    return withContext(Dispatchers.IO) {
        if (id == null || owner == null) null else people.find(session.user.id, owner)?.takeIf { it.visible }?.let { action(it, id) }
    } ?: throw ApiError(HttpStatusCode.NotFound, tr("Diesen Lauf gibt es nicht, oder du darfst ihn nicht sehen.", "This run does not exist, or you may not see it."))
}

/** Für Browser und App gleich; der Zweig über [path] prüft die Anmeldung. */
internal fun Route.people(path: String, people: People, likes: LikeStore, store: RunStore, pictures: Pictures, /** Null, wenn der Server keine verschickt. */ mails: FollowMails?) {
    get(path) { call.respond(withContext(Dispatchers.IO) { people.all(call.session.user.id) }) }
    get("$path/search") {
        val text = call.request.queryParameters["text"].orEmpty()
        call.respond(withContext(Dispatchers.IO) { people.search(call.session.user.id, text) })
    }
    get("$path/{person}") {
        val person = call.onPerson(people::find)
        call.respond(
            withContext(Dispatchers.IO) {
                val zone = people.zone(call.session.user.id, person.id) ?: ZoneId.of("UTC")
                val liked = if (person.visible) likes.names(person.id) else emptyMap()
                val mine = likes.mine(call.session.user.id, person.id)
                val places = if (person.visible) store.places(person.id) else emptyMap()
                PersonRunsAnswer(person, if (person.visible) store.list(person.id).filter { it.summary.distanceM >= RunStore.MIN_DISTANCE_M }.map { it.seenRow(places, zone, liked, mine) } else null, zone.id)
            },
        )
    }
    get("$path/{person}/picture") {
        val person = call.onPerson(people::find)
        val image = if (person.picture == 0L) null else withContext(Dispatchers.IO) { pictures.find(person.id) }
        call.respondBytes(image ?: throw ApiError(HttpStatusCode.NotFound, tr("Es gibt kein Profilbild.", "There is no profile picture.")), ContentType.Image.JPEG)
    }
    post("$path/{person}/follow") {
        var isNew = false
        val person = call.onPerson { me, id ->
            val before = people.find(me, id)
            people.follow(me, id).also { isNew = it?.requested == true && before?.requested == false }
        }
        if (isNew) mails?.requested(call.session.user, person.id)
        call.respond(person)
    }
    delete("$path/{person}/follow") { call.respond(call.onPerson(people::unfollow)) }
    post("$path/{person}/follower") { call.respond(call.onPerson(people::accept)) }
    delete("$path/{person}/follower") { call.respond(call.onPerson(people::remove)) }
    suspend fun ApplicationCall.like(on: Boolean) = respond(onSeenRun(people) { person, id -> likes.change(session.user.id, person.id, id, on) })
    post("$path/{person}/runs/{id}/like") { call.like(true) }
    delete("$path/{person}/runs/{id}/like") { call.like(false) }
    get("$path/{person}/runs/{id}/photos/{photo}") {
        call.respondBytes(call.onSeenRun(people) { person, id -> Photo.of(id, call.parameters["photo"].orEmpty())?.let { store.photo(person.id, it) } }, ContentType.Image.JPEG)
    }
}

/** Ohne Bewertung, Notizen, KI-Bericht, Schuh und Rekorde. */
internal fun Route.seenRun(people: People, likes: LikeStore, store: RunStore) = get("/people/{person}/runs/{id}") {
    val me = call.session.user.id
    call.respond(
        call.onSeenRun(people) { person, id ->
            val zone = people.zone(me, person.id) ?: return@onSeenRun null
            val stored = store.find(person.id, id) ?: return@onSeenRun null
            val run = store.load(person.id, id)?.first ?: return@onSeenRun null
            SeenRunAnswer(person, run.answer(stored, store.places(person.id), zone).copy(rating = null, photos = store.photoAnswers(person.id, id)), zone.id, likes.of(me, person.id, id))
        },
    )
}

internal fun Route.seenRecording(people: People, likes: LikeStore, store: RunStore) = get("/sync/people/{person}/runs/{id}") {
    val me = call.session.user.id
    call.respond(
        call.onSeenRun(people) { person, id ->
            val zone = people.zone(me, person.id) ?: return@onSeenRun null
            val stored = store.find(person.id, id) ?: return@onSeenRun null
            val csv = store.csv(person.id, id) ?: return@onSeenRun null
            SeenRecordingAnswer(stored.row(store.places(person.id), zone).name, stored.weather?.toJson(), store.photoAnswers(person.id, id), csv.decodeToString(), likes.of(me, person.id, id))
        },
    )
}
