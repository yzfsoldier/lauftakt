package de.lauftakt.sync

/** Ein Lauf auf dem Handy; [hash] und [rating] wie in [RemoteRun]. */
data class LocalRun(val id: Long, val hash: String, val rating: String?, /** Letzte Änderung der Bewertung, 0 bei unbekannt. */ val ratingAt: Long = 0)

enum class Step {
    UPLOAD_NEW, UPLOAD_CHANGED,
    /** Dort gelöscht, hier danach bewusst wieder eingelesen. */ RESTORE,
    SEND_RATING, DELETE_THERE,
    DOWNLOAD_NEW, DOWNLOAD_CHANGED, TAKE_RATING, DELETE_HERE;

    /** Ändert den Server und nicht das Handy. */
    val sends get() = this < DOWNLOAD_NEW
}

/** Was mit einem Lauf zu tun ist, in dieser Reihenfolge. [local] und [known] sind der Stand, auf dem das beruht. */
data class Task(val id: Long, val steps: List<Step>, val local: LocalRun?, val remote: RemoteRun?, val known: Known?)

/**
 * Vergleicht Handy, Server und den gemeinsamen Stand vom letzten Abgleich. Gelöscht wird nur, wofür es eine
 * ausdrückliche Löschmarke gibt; dass ein Lauf fehlt, genügt nie.
 */
object SyncPlan {
    /** Älteste zuerst. */
    fun of(local: List<LocalRun>, remote: RemoteState, memory: Map<Long, Known>): List<Task> {
        val here = local.associateBy { it.id }
        val deleted = remote.deleted.orEmpty()
        return (here.keys + remote.runs.keys + deleted).sorted().map { id ->
            Task(id, steps(here[id], remote.runs[id], id in deleted, memory[id]), here[id], remote.runs[id], memory[id])
        }
    }

    private fun steps(local: LocalRun?, remote: RemoteRun?, deleted: Boolean, known: Known?): List<Step> = when {
        local == null && remote == null -> emptyList()
        local == null -> if (known == Known.DeletedHere) listOf(Step.DELETE_THERE) else listOfNotNull(Step.DOWNLOAD_NEW, Step.TAKE_RATING.takeIf { remote!!.rating != null })
        remote == null -> {
            val send = when {
                !deleted -> Step.UPLOAD_NEW
                known is Known.Same || known == null -> return listOf(Step.DELETE_HERE)
                else -> Step.RESTORE
            }
            listOfNotNull(send, Step.SEND_RATING.takeIf { local.rating != null })
        }
        else -> {
            val same = known as? Known.Same
            val csv = when {
                local.hash == remote.hash -> null
                // Seit dem letzten Abgleich hier unverändert, also hat der Server die neuere Fassung.
                same?.hash == local.hash -> Step.DOWNLOAD_CHANGED
                // Der Server behält die vollständigere; ist das seine, holt sie der nächste Vergleich.
                else -> Step.UPLOAD_CHANGED
            }
            listOfNotNull(csv, rating(local, remote, same))
        }
    }

    private fun rating(local: LocalRun, remote: RemoteRun, same: Known.Same?): Step? = when {
        local.rating == remote.rating -> null
        same != null && local.rating == same.rating -> Step.TAKE_RATING
        same != null && remote.rating == same.rating -> Step.SEND_RATING
        // Auf beiden Seiten geändert: Eine vorhandene Bewertung geht vor, sonst die spätere.
        local.rating == null -> Step.TAKE_RATING
        remote.rating == null || local.ratingAt > remote.ratingAt -> Step.SEND_RATING
        else -> Step.TAKE_RATING
    }
}
