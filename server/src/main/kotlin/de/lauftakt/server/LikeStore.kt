package de.lauftakt.server

import de.lauftakt.social.Likes
import kotlinx.serialization.Serializable
import java.sql.Connection
import java.time.Clock

/** Fremde erfahren nur die Anzahl, wer es war, sieht nur der Besitzer des Laufs. */
@Serializable data class LikesAnswer(val count: Int, /** Meiner ist dabei. */ val mine: Boolean)

/** Wem welcher Lauf gefällt. Ob jemand den Lauf sehen und damit liken darf, prüft vorher [onSeenRun]. Gesperrte Konten zählen nicht. */
class LikeStore(private val db: Database, private val clock: Clock = Clock.systemUTC()) {
    fun of(me: Long, owner: Long, run: Long): LikesAnswer = db.transaction { read(me, owner, run) }

    /** Null, wenn es den Lauf nicht gibt. Zweimal liken zählt einmal. */
    fun change(me: Long, owner: Long, run: Long, on: Boolean): LikesAnswer? = db.transaction {
        if (query("SELECT 1 FROM runs WHERE user_id = ? AND id = ? AND deleted_at IS NULL", owner, run) {}.isEmpty()) return@transaction null
        if (on) update("INSERT INTO likes (owner_id, run_id, user_id, created_at) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING", owner, run, me, clock.millis())
        else update("DELETE FROM likes WHERE owner_id = ? AND run_id = ? AND user_id = ?", owner, run, me)
        read(me, owner, run)
    }

    /** Anzeigenamen nach Lauf, die ersten zuerst. Nur für den Besitzer. */
    fun names(owner: Long): Map<Long, List<String>> = db.transaction {
        query(
            """SELECT l.run_id, IIF(u.first_name = '', u.name, u.first_name) FROM likes l JOIN users u ON u.id = l.user_id
               WHERE l.owner_id = ? AND u.locked = 0 ORDER BY l.created_at, u.name""", owner,
        ) { it.getLong(1) to it.getString(2) }
    }.groupBy({ it.first }, { it.second })

    /** Läufe von [owner], die mir gefallen. */
    fun mine(me: Long, owner: Long): Set<Long> = db.transaction { query("SELECT run_id FROM likes WHERE owner_id = ? AND user_id = ?", owner, me) { it.getLong(1) } }.toSet()

    fun text(owner: Long, run: Long): String = Likes.by(names(owner)[run].orEmpty())

    private fun Connection.read(me: Long, owner: Long, run: Long) =
        query("SELECT COUNT(*), IFNULL(SUM(l.user_id = ?), 0) FROM likes l JOIN users u ON u.id = l.user_id WHERE l.owner_id = ? AND l.run_id = ? AND u.locked = 0", me, owner, run) {
            LikesAnswer(it.getInt(1), it.getInt(2) > 0)
        }.single()
}
