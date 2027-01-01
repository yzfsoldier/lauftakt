package de.lauftakt.server

import de.lauftakt.tr
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.time.ZoneId

/** [person] ist null bei eigenen Läufen; [timezone] gilt dort, wo gelaufen wurde. */
@Serializable data class FeedEntry(val person: PersonAnswer?, val run: RunRow, val timezone: String)
/** [next] ist null, wenn nichts Älteres folgt, sonst der Wert für before. */
@Serializable data class FeedAnswer(val entries: List<FeedEntry>, val next: Long?)

/** Wie ein Lauf in fremden Listen steht: Bewertung und Notiz gehen nur den Besitzer etwas an. */
internal fun StoredRun.seenRow(places: Map<String, String>, zone: ZoneId, liked: Map<Long, List<String>>, mine: Set<Long>) = row(places, zone).let {
    it.copy(symbol = null, note = null, likes = liked[it.id]?.size ?: 0, liked = it.id in mine, route = summary.route)
}

/** Eigene Läufe und die aller, denen ich folge und deren Läufe ich sehen darf, neueste zuerst. Für Browser und App gleich. */
internal fun Route.feed(path: String, people: People, likes: LikeStore, store: RunStore) = get(path) {
    val me = call.session.user
    val before = call.request.queryParameters["before"]?.let { it.toLongOrNull() ?: throw ApiError(HttpStatusCode.BadRequest, tr("Die Anfrage ist unvollständig oder fehlerhaft.", "The request is incomplete or faulty.")) }
    call.respond(
        withContext(Dispatchers.IO) {
            // Je Konto einer mehr als nötig, damit feststeht, ob noch etwas folgt.
            val own = store.latest(me.id, before, FEED_PAGE + 1).map { null to it }
            val theirs = people.followed(me.id).flatMap { found -> store.latest(found.first.id, before, FEED_PAGE + 1).map { found to it } }
            val all = (own + theirs).sortedByDescending { it.second.summary.startedAtMs }
            // Zur selben Zeit begonnene Läufe bleiben zusammen, sonst fehlte beim Weiterblättern einer.
            val last = all.getOrNull(FEED_PAGE - 1)?.second?.summary?.startedAtMs
            val page = if (last == null) all else all.filter { it.second.summary.startedAtMs >= last }
            val entries = page.groupBy { it.first }.flatMap { (found, runs) ->
                val owner = found?.first?.id ?: me.id
                val zone = found?.second ?: ZoneId.of(me.timezone)
                val places = store.places(owner)
                val liked = likes.names(owner)
                val mine = if (found == null) emptySet() else likes.mine(me.id, owner)
                runs.map { (_, run) ->
                    val row = if (found != null) run.seenRow(places, zone, liked, mine) else run.row(places, zone).let { it.copy(likes = liked[it.id]?.size ?: 0, route = run.summary.route) }
                    FeedEntry(found?.first, row, zone.id)
                }
            }.sortedByDescending { it.run.id }
            FeedAnswer(entries, last.takeIf { page.size < all.size })
        },
    )
}

private const val FEED_PAGE = 20
