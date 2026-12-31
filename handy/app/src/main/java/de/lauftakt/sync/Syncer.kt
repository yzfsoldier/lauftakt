package de.lauftakt.sync

import android.util.Log
import de.lauftakt.history.RunRepository
import de.lauftakt.rating.RatingStore
import de.lauftakt.rating.RunRating
import de.lauftakt.sync.ServerException.Problem
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Gleicht die Läufe des Handys mit dem Server ab. Blockiert. */
class Syncer(
    private val client: ServerClient, private val runs: RunRepository, private val directory: File, private val memory: SyncMemory,
    /** Entfernt einen Lauf samt allem, was die App dazu gespeichert hat. */ private val remove: (Long) -> Unit,
    private val loggedOut: () -> Unit,
) {
    /** Zahl der betroffenen Läufe; [reason] erklärt die letzte Ablehnung. */
    data class Result(
        val added: Int = 0, val updated: Int = 0, val deletedThere: Int = 0, val fetched: Int = 0, val updatedHere: Int = 0, val deletedHere: Int = 0,
        val rejected: Int = 0, val reason: String = "",
    ) {
        val changedPhone get() = fetched + updatedHere + deletedHere > 0
    }

    /** Was zu tun wäre und wie viele Läufe auf dem Server liegen. Verlangt einen Server, der beide Richtungen kann. */
    fun plan(recording: String?): Pair<List<Task>, Int> = guarded {
        val remote = client.state()
        if (remote.deleted == null) throw ServerException("Für den Abgleich braucht der Server Version 0.5. Bitte aktualisiere ihn.", Problem.UNSUITABLE)
        SyncPlan.of(local(recording), remote, memory.all()) to remote.runs.size
    }

    /** Ohne [twoWay] lädt er nur hoch und ändert auf dem Handy nichts. */
    fun sync(recording: String?, rejected: MutableSet<String>, twoWay: Boolean, progress: (Int, Int) -> Unit): Result = guarded {
        var result = Result()
        try {
            val remote = client.state()
            val tasks = SyncPlan.of(local(recording), remote, memory.all())
            val sending = tasks.filter { task ->
                task.steps.any { it.sends && (twoWay || it != Step.DELETE_THERE && it != Step.RESTORE) } &&
                    (twoWay || Step.RESTORE !in task.steps) && task.local?.hash !in rejected
            }
            remember(tasks)
            sending.forEachIndexed { i, task ->
                progress(i + 1, sending.size)
                result = try {
                    send(task, recording, result)
                } catch (e: ServerException) {
                    if (e.problem != Problem.REJECTED) throw e
                    task.local?.let { rejected += it.hash }
                    result.copy(rejected = result.rejected + 1, reason = e.message.orEmpty())
                }
            }
            if (twoWay && remote.deleted != null) {
                // Der Server kann beim Annehmen ergänzt oder Doppeltes entfernt haben.
                val now = if (sending.isEmpty()) tasks else SyncPlan.of(local(recording), client.state(), memory.all()).also(::remember)
                val taking = now.filter { task -> task.steps.any { !it.sends } }
                taking.forEachIndexed { i, task ->
                    progress(i + 1, taking.size)
                    result = take(task, recording, result)
                }
            }
        } finally {
            try { memory.save() } catch (e: IOException) { Log.w("Lauftakt", "Stand des Abgleichs", e) }
        }
        result
    }

    /** Hält fest, was schon übereinstimmt. */
    private fun remember(tasks: List<Task>) {
        for (task in tasks) if (task.steps.isEmpty()) {
            memory.update(task.id, task.known, task.local?.let { Known.Same(it.hash, it.rating) } ?: Known.Gone)
        }
    }

    private fun send(task: Task, recording: String?, result: Result): Result {
        if (Step.DELETE_THERE in task.steps) {
            client.delete(task.id)
            memory.update(task.id, task.known, Known.Gone)
            return result.copy(deletedThere = result.deletedThere + 1)
        }
        val local = task.local!!
        var hash = local.hash
        if (task.steps.any { it == Step.UPLOAD_NEW || it == Step.UPLOAD_CHANGED || it == Step.RESTORE }) {
            // Inzwischen gelöscht
            val csv = runs.csv(task.id, recording) ?: return result
            // Kennt der Server ihn nur noch als gelöscht, folgt das Handy beim nächsten Vergleich.
            if (client.upload(csv, restore = Step.RESTORE in task.steps) == ServerClient.Uploaded.DELETED) return result
            // Die Uhr kann ihn seit dem Vergleich ergänzt haben.
            hash = sha256(csv)
        }
        if (Step.SEND_RATING in task.steps) client.rate(task.id, local.rating, local.ratingAt.takeIf { it > 0 })
        memory.update(task.id, task.known, Known.Same(hash, local.rating))
        return if (Step.UPLOAD_NEW in task.steps || Step.RESTORE in task.steps) result.copy(added = result.added + 1) else result.copy(updated = result.updated + 1)
    }

    private fun take(task: Task, recording: String?, result: Result): Result {
        // Seit dem Vergleich in der App gelöscht
        if (!memory.isStill(task.id, task.known)) return result
        if (Step.DELETE_HERE in task.steps) {
            remove(task.id)
            memory.update(task.id, task.known, Known.Gone)
            return result.copy(deletedHere = result.deletedHere + 1)
        }
        var hash = task.local?.hash
        if (Step.DOWNLOAD_NEW in task.steps || Step.DOWNLOAD_CHANGED in task.steps) {
            val csv = try {
                client.download(task.id)
            } catch (e: ServerException) {
                if (e.problem != Problem.REJECTED) throw e
                return result // gerade dort gelöscht
            }
            if (!runs.put(task.id, csv, expected = hash, recording)) return result
            hash = sha256(csv)
        }
        var rating = task.local?.rating
        if (Step.TAKE_RATING in task.steps) {
            rating = task.remote!!.rating
            // Eine gerade geänderte Bewertung nicht überschreiben; sie zählt beim nächsten Mal.
            if (rating(task.id) != task.local?.rating) return result
            RatingStore.save(directory, task.id, rating?.let(RunRating::fromJson) ?: RunRating(), task.remote!!.ratingAt)
        }
        memory.update(task.id, task.known, Known.Same(hash!!, rating))
        return if (task.local == null) result.copy(fetched = result.fetched + 1) else result.copy(updatedHere = result.updatedHere + 1)
    }

    private fun local(recording: String?): List<LocalRun> = runs.hashes(recording).map { (id, hash) ->
        LocalRun(id, hash, rating(id), RatingStore.file(directory, id).lastModified())
    }

    /** Neu geschrieben, damit gleiche Bewertungen auch gleich aussehen. */
    private fun rating(id: Long): String? =
        RatingStore.file(directory, id).takeIf(File::exists)?.let { RunRating.fromJson(it.readText()) }?.toJson()

    private fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: ServerException) {
        if (e.problem == Problem.LOGGED_OUT) loggedOut()
        throw e
    }

    companion object {
        fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
