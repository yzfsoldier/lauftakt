package de.lauftakt.sync

import de.lauftakt.tr
import android.util.Log
import de.lauftakt.shoes.ShoeStore
import de.lauftakt.history.NameStore
import de.lauftakt.history.RunRepository
import de.lauftakt.rating.RatingStore
import de.lauftakt.rating.RunRating
import de.lauftakt.photo.Photo
import de.lauftakt.photo.PhotoStore
import de.lauftakt.place.PlaceStore
import de.lauftakt.report.ReportException
import de.lauftakt.report.ReportRunner
import de.lauftakt.report.RunReport
import de.lauftakt.weather.WeatherStore
import de.lauftakt.sync.ServerException.Problem
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Einstellungen, die auf allen Geräten gleich sein sollen; Namen aus [Training]. */
interface SettingsStore {
    fun read(): Map<String, SharedSetting>
    /** False, wenn sie gerade nicht übernommen werden kann. */
    fun take(name: String, setting: SharedSetting): Boolean
}

/** Gleicht die Läufe des Handys mit dem Server ab. Blockiert. */
class Syncer(
    private val client: ServerClient, private val runs: RunRepository, private val directory: File, private val memory: SyncMemory,
    /** Entfernt einen Lauf samt allem, was die App dazu gespeichert hat. */ private val remove: (Long) -> Unit,
    private val settings: SettingsStore,
    /** Erhält bei jedem Vergleich, was der Server der App anbietet. */ private val seen: (RemoteState) -> Unit,
    private val loggedOut: () -> Unit,
) {
    /** Zahl der betroffenen Läufe; [reason] erklärt die letzte Ablehnung. */
    data class Result(
        val added: Int = 0, val updated: Int = 0, val deletedThere: Int = 0, val fetched: Int = 0, val updatedHere: Int = 0, val deletedHere: Int = 0,
        val rejected: Int = 0, val reason: String = "",
        /** Berichte in beiden Richtungen */ val reports: Int = 0, /** Bilder in beiden Richtungen */ val photos: Int = 0, /** Berichte, Wetter, Orte oder Einstellungen kamen vom Server. */ val extras: Boolean = false,
    ) {
        val changedPhone get() = fetched + updatedHere + deletedHere > 0 || extras
    }

    /** Was zu tun wäre und wie viele Läufe auf dem Server liegen. Verlangt einen Server, der beide Richtungen kann. */
    fun plan(recording: String?): Pair<List<Task>, Int> = guarded {
        val remote = state()
        if (remote.deleted == null) throw ServerException(tr("Für den Abgleich braucht der Server Version 0.5. Bitte aktualisiere ihn.", "Syncing needs server version 0.5. Please update it."), Problem.UNSUITABLE)
        SyncPlan.of(local(recording), remote, memory.all()) to remote.runs.size
    }

    /** Ohne [twoWay] lädt er nur hoch und ändert auf dem Handy nichts. */
    fun sync(recording: String?, rejected: MutableSet<String>, twoWay: Boolean, progress: (Int, Int) -> Unit): Result = synchronized(running) { guarded {
        var result = Result()
        try {
            var remote = state()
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
            if (sending.isNotEmpty()) remote = client.state()
            if (twoWay && remote.deleted != null) {
                // Der Server kann beim Annehmen ergänzt oder Doppeltes entfernt haben.
                val now = if (sending.isEmpty()) tasks else SyncPlan.of(local(recording), remote, memory.all()).also(::remember)
                val taking = now.filter { task -> task.steps.any { !it.sends } }
                taking.forEachIndexed { i, task ->
                    progress(i + 1, taking.size)
                    result = take(task, recording, result)
                }
            }
            // Server vor 0.6 kennen das noch nicht.
            remote.settings?.let { result = photos(remote, recording, rejected, twoWay, extras(remote, it, recording, twoWay, result)) }
        } finally {
            try { memory.save() } catch (e: IOException) { Log.w("Lauftakt", "Stand des Abgleichs", e) }
        }
        result
    } }

    /** Nur zu Läufen, die es auf beiden Seiten gibt. Eine Löschmarke zählt immer mehr als das Bild. */
    private fun photos(remote: RemoteState, recording: String?, rejected: MutableSet<String>, twoWay: Boolean, before: Result): Result {
        val theirs = remote.photos ?: return before
        val folder = PhotoStore.folder(directory)
        val runs = runs.hashes(recording).keys.filterTo(mutableSetOf()) { it in remote.runs }
        val ours = folder.all().toSet()
        val deleted = folder.deleted()
        var result = before
        for (photo in (ours + theirs).filter { it.run in runs }.sortedBy { it.fileName }) try {
            when {
                photo in ours && photo in remote.deletedPhotos -> if (twoWay) {
                    folder.delete(photo)
                    result = result.copy(extras = true, photos = result.photos + 1)
                }
                photo in theirs && photo in deleted -> if (twoWay) {
                    client.deletePhoto(photo)
                    result = result.copy(photos = result.photos + 1)
                }
                photo !in theirs -> if (photo.fileName !in rejected) {
                    client.sendPhoto(photo, folder.read(photo) ?: continue)
                    result = result.copy(photos = result.photos + 1)
                }
                photo !in ours && twoWay -> {
                    val jpeg = client.photo(photo)
                    if (Photo.isJpeg(jpeg) && folder.put(photo, jpeg)) result = result.copy(extras = true, photos = result.photos + 1)
                }
            }
        } catch (e: ServerException) {
            // Nur dieses eine, etwa gerade dort gelöscht; nicht bei jedem Abgleich neu schicken.
            if (e.problem != Problem.REJECTED) throw e
            rejected += photo.fileName
        }
        remote.captions?.let { theirCaptions ->
            val mine = folder.captions().mapKeys { it.key.fileName }.filterKeys { name -> name !in rejected && Photo.parse(name)!!.run in runs }
            val later = mine.filter { (name, it) -> theirCaptions[name].let { other -> it.value != other?.value.orEmpty() && it.at > (other?.at ?: 0) } }
            if (later.isNotEmpty()) client.sendCaptions(later)
            if (twoWay && folder.mergeCaptions(theirCaptions)) result = result.copy(extras = true)
        }
        return result
    }

    /** Berichte, Wetter, Orte und Einstellungen. Ohne [twoWay] gehen sie nur zum Server. */
    private fun extras(remote: RemoteState, theirs: Map<String, SharedSetting>, recording: String?, twoWay: Boolean, before: Result): Result {
        var result = before
        val names = NameStore.read(directory)
        val theirNames = mutableMapOf<String, SharedSetting>()
        for (id in runs.hashes(recording).keys) {
            val run = remote.runs[id] ?: continue
            // In Sekunden, weil manches Dateisystem nicht genauer speichert.
            val here = ReportRunner.createdAt(directory, id) / 1000
            val there = run.reportAt / 1000
            try {
                val name = names[id] ?: SharedSetting("", 0)
                // null: Der Server kennt noch keine eigenen Namen.
                run.title?.let { title ->
                    if (name.value != title.value && name.at > title.at) client.nameRun(id, name)
                    else if (title.at > name.at) theirNames["$id"] = title
                }
                if (here > there) ReportRunner.read(directory, id)?.let {
                    client.sendReport(id, it, here * 1000)
                    result = result.copy(reports = result.reports + 1)
                } else if (twoWay && there > here) client.report(id).let { found ->
                    if (found.report != null && ReportRunner.take(directory, id, found.report!!, found.at)) result = result.copy(reports = result.reports + 1, extras = true)
                }
            } catch (e: ServerException) {
                if (e.problem != Problem.REJECTED) throw e // sonst nur dieser eine, etwa gerade dort gelöscht
            }
            if (twoWay && run.weather != null && WeatherStore.take(directory, id, run.weather!!)) result = result.copy(extras = true)
        }
        if (twoWay && NameStore.merge(directory, theirNames)) result = result.copy(extras = true)
        if (twoWay && remote.places.isNotEmpty() && PlaceStore.take(directory, remote.places)) result = result.copy(extras = true)
        // Ältere Server lehnten sonst alle Einstellungen ab.
        val ours = settings.read().filterKeys { it != Training.DARK_MAP || remote.darkMap }
        val newer = ours.filter { (name, it) -> theirs[name].let { other -> other == null || it.value != other.value && it.at > other.at } }
        if (newer.isNotEmpty()) client.sendSettings(newer)
        if (twoWay) for ((name, setting) in theirs) {
            if (name !in newer && ours[name]?.value != setting.value && settings.take(name, setting)) result = result.copy(extras = true)
        }
        remote.shoes?.let { shoes ->
            val mine = ShoeStore.read(directory).entries
            val later = mine.filter { (key, it) -> shoes[key].let { other -> other == null || it.value != other.value && it.at > other.at } }
            if (later.isNotEmpty()) client.sendShoes(later)
            if (twoWay && ShoeStore.merge(directory, shoes)) result = result.copy(extras = true)
        }
        return result
    }

    /** Lässt den Server einen Bericht erstellen und wartet darauf. Der Lauf muss schon dort sein. */
    fun report(id: Long, pollMs: Long = 5_000): Pair<RunReport, Long> = guarded {
        val before = client.report(id).at
        client.startReport(id)
        val end = System.currentTimeMillis() + MAX_WAIT_MS
        var failures = 0
        while (System.currentTimeMillis() < end) {
            Thread.sleep(pollMs)
            val now = try {
                client.report(id).also { failures = 0 }
            } catch (e: ServerException) {
                // Der Server arbeitet weiter, auch wenn das Handy kurz kein Netz hat.
                if (e.problem != Problem.UNREACHABLE || ++failures >= MAX_FAILURES) throw e
                continue
            }
            if (now.working) continue
            now.error?.let { throw ReportException(it) }
            val report = now.report?.takeIf { now.at > before }?.let(RunReport::fromJson)
                ?: throw ReportException(tr("Der Server hat den Bericht nicht fertiggestellt. Versuche es noch einmal.", "The server did not finish the report. Please try again."))
            return@guarded report to now.at
        }
        throw ReportException(tr("Der Server braucht länger als erwartet. Der Bericht erscheint nach einem späteren Abgleich.", "The server is taking longer than expected. The report will appear after a later sync."))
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

    private fun state() = client.state().also(seen)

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
        /** Nur ein Abgleich zur Zeit, auch wenn ein Bericht nebenher einen braucht. */
        private val running = Any()
        private const val MAX_WAIT_MS = 24 * 60_000L
        private const val MAX_FAILURES = 12

        fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
