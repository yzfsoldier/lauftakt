package de.lauftakt.server

import de.lauftakt.tr
import de.lauftakt.shoes.Shoe
import de.lauftakt.shoes.ShoeBox
import de.lauftakt.sync.SharedSetting
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.sql.Connection
import java.time.Clock
import java.util.UUID

/** [distanceM] enthält [startM]. */
@Serializable data class ShoeRow(val id: String, val model: String, val size: String, val startM: Int, val distanceM: Int, val runs: Int, val active: Boolean)
/** Ohne [id] kommt ein neuer Schuh dazu. */
@Serializable data class ShoeRequest(val id: String? = null, val model: String, val size: String = "", val startM: Int = 0, val active: Boolean = false)
/** Null heißt ohne Schuh. */
@Serializable data class RunShoeRequest(val shoe: String?)
@Serializable data class RunShoe(val id: String, val label: String)

/** Die Einträge von [ShoeBox] aller Nutzer. */
class ShoeStore(private val db: Database, private val clock: Clock) {
    fun box(userId: Long): ShoeBox = db.transaction { read(userId) }

    private fun Connection.read(userId: Long) =
        ShoeBox(query("SELECT name, value, changed_at FROM shoes WHERE user_id = ?", userId) { it.getString(1) to SharedSetting(it.getString(2), it.getLong(3)) }.toMap())

    fun change(userId: Long, change: (ShoeBox, now: Long) -> ShoeBox) {
        db.transaction {
            val old = read(userId)
            val new = change(old, clock.millis())
            if (new.entries.size > MAX_ENTRIES) throw InvalidInput(tr("Das sind zu viele Schuhe.", "These are too many shoes."))
            for ((name, it) in new.entries) if (old.entries[name] != it) update(
                "INSERT OR REPLACE INTO shoes (user_id, name, value, changed_at) VALUES (?, ?, ?, ?)", userId, name, it.value, it.at,
            )
        }
    }

    /** Je Eintrag gewinnt die spätere Änderung. Eine vorgehende Uhr soll nicht dauerhaft gewinnen. */
    fun merge(userId: Long, entries: Map<String, SharedSetting>) =
        change(userId) { box, now -> box.merge(entries.mapValues { it.value.copy(at = minOf(it.value.at, now)) }) }

    private companion object {
        /** Reicht für einen Lauf am Tag über Jahrzehnte, füllt aber nicht die Festplatte. */
        const val MAX_ENTRIES = 20_000
    }
}

private fun noShoe(): Nothing = throw ApiError(HttpStatusCode.NotFound, tr("Diesen Schuh gibt es nicht.", "This pair of shoes does not exist."))

/** Schuhe des angemeldeten Nutzers im Browser. */
internal fun Route.shoes(store: RunStore) {
    get("/shoes") {
        val user = call.session.user.id
        call.respond(withContext(Dispatchers.IO) {
            val box = store.shoes.box(user)
            val runs = store.list(user).map { it.summary.startedAtMs to it.summary.distanceM }
            val distances = box.distances(runs)
            val counts = runs.groupingBy { box.of(it.first)?.id }.eachCount()
            box.shoes.map { ShoeRow(it.id, it.model, it.size, it.startM, distances.getValue(it.id), counts[it.id] ?: 0, it == box.active) }
        })
    }
    post("/shoes") {
        val request = call.receive<ShoeRequest>()
        val shoe = Shoe(request.id ?: UUID.randomUUID().toString(), request.model.trim(), request.size.trim(), request.startM)
        if (shoe.model.isEmpty() || shoe.model.length > Shoe.MAX_MODEL || shoe.size.length > Shoe.MAX_SIZE || shoe.startM !in 0..Shoe.MAX_START_M) {
            throw InvalidInput(tr("Diese Angaben zum Schuh sind nicht gültig.", "These details about the shoes are not valid."))
        }
        withContext(Dispatchers.IO) {
            store.shoes.change(call.session.user.id) { box, now ->
                if (request.id != null && box[request.id] == null) noShoe()
                box.save(shoe, request.active, now)
            }
        }
        call.respond(HttpStatusCode.NoContent)
    }
    delete("/shoes/{id}") {
        val id = call.parameters["id"].orEmpty()
        withContext(Dispatchers.IO) { store.shoes.change(call.session.user.id) { box, now -> if (box[id] == null) noShoe() else box.delete(id, now) } }
        call.respond(HttpStatusCode.NoContent)
    }
    post("/runs/{id}/shoe") {
        val request = call.receive<RunShoeRequest>()
        call.onRun { user, id ->
            store.find(user, id)?.let {
                store.shoes.change(user) { box, now -> if (request.shoe != null && box[request.shoe] == null) noShoe() else box.assign(id, request.shoe, now) }
            }
        }
        call.respond(HttpStatusCode.NoContent)
    }
}

internal fun Route.syncShoes(store: RunStore) = put("/sync/shoes") {
    val request = call.receive<Map<String, SettingValue>>()
    withContext(Dispatchers.IO) { store.shoes.merge(call.session.user.id, request.mapValues { SharedSetting(it.value.value, it.value.at) }) }
    call.respond(HttpStatusCode.NoContent)
}
