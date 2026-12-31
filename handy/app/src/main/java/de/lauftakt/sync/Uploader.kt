package de.lauftakt.sync

import android.util.Log
import de.lauftakt.history.RunRepository
import de.lauftakt.rating.RatingStore
import de.lauftakt.rating.RunRating
import de.lauftakt.sync.ServerException.Problem
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Vergleicht die Läufe des Handys mit dem Server und schickt, was dort fehlt. Blockiert. */
class Uploader(
    private val client: ServerClient, private val runs: RunRepository, private val directory: File,
    /** Liste aus [Uploaded]. */ private val list: File, private val loggedOut: () -> Unit,
) {
    /** [reason] erklärt die letzte Ablehnung. */
    data class Result(val added: Int = 0, val updated: Int = 0, val rejected: Int = 0, val reason: String = "")

    /** Was zu schicken wäre und wie viele Läufe schon auf dem Server liegen. */
    fun plan(recording: String?): Pair<List<Upload>, Int> = guarded {
        val remote = client.state().runs
        UploadPlan.of(local(recording), remote, uploaded()) to remote.size
    }

    fun upload(recording: String?, rejected: MutableSet<String>, progress: (Int, Int) -> Unit): Result = guarded {
        val remote = client.state().runs
        val local = local(recording)
        val uploaded = uploaded().apply { keep(local.mapTo(mutableSetOf()) { it.id }) }
        // Auch was schon vor der App dort war, gilt als hochgeladen.
        for (run in local) if (remote[run.id].let { it != null && it.hash == run.hash && it.rating == run.rating }) uploaded.put(run)
        var result = Result()
        val plan = UploadPlan.of(local, remote, uploaded).filter { it.run.hash !in rejected }
        try {
            plan.forEachIndexed { i, upload ->
                progress(i + 1, plan.size)
                try {
                    val sent = send(upload, recording) ?: return@forEachIndexed
                    uploaded.put(sent)
                    result = if (upload.isNew) result.copy(added = result.added + 1) else result.copy(updated = result.updated + 1)
                } catch (e: ServerException) {
                    if (e.problem != Problem.REJECTED) throw e
                    rejected += upload.run.hash
                    result = result.copy(rejected = result.rejected + 1, reason = e.message.orEmpty())
                }
            }
        } finally {
            save(uploaded)
        }
        result
    }

    /** Null, wenn der Lauf inzwischen gelöscht wurde. */
    private fun send(upload: Upload, recording: String?): LocalRun? {
        var run = upload.run
        if (upload.csv) {
            val csv = runs.csv(run.id, recording) ?: return null
            client.upload(csv)
            // Die Uhr kann ihn seit dem Vergleich ergänzt haben.
            run = run.copy(hash = sha256(csv))
        }
        if (upload.rating) client.rate(run.id, run.rating)
        return run
    }

    private fun local(recording: String?): List<LocalRun> = runs.hashes(recording).map { (id, hash) -> LocalRun(id, hash, rating(id)) }

    /** Neu geschrieben, damit gleiche Bewertungen auch gleich aussehen. */
    private fun rating(id: Long): String? =
        RatingStore.file(directory, id).takeIf(File::exists)?.let { RunRating.fromJson(it.readText()) }?.toJson()

    private fun uploaded() = if (list.exists()) Uploaded.fromJson(list.readText()) else Uploaded()

    private fun save(uploaded: Uploaded) {
        val temp = File(list.path + ".tmp")
        try {
            temp.writeText(uploaded.toJson())
            if (!temp.renameTo(list)) throw IOException("${list.name} nicht gespeichert")
        } catch (e: IOException) {
            // Kostet nur einen erneuten Vergleich.
            Log.w("Lauftakt", "Liste der hochgeladenen Läufe", e)
        }
    }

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
