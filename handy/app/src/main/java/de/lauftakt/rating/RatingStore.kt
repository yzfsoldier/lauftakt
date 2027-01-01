package de.lauftakt.rating

import de.lauftakt.tr
import android.util.Log
import java.io.File
import java.io.IOException

/** Bewahrt die Bewertungen neben den Läufen auf. */
object RatingStore {
    private const val PREFIX = "bewertung_"
    private const val SUFFIX = ".json"

    /** Bewertungen nach Kennung des Laufs. */
    @Volatile var ratings: Map<Long, RunRating> = emptyMap()
        private set

    @Synchronized
    fun load(directory: File) {
        ratings = directory.listFiles().orEmpty().mapNotNull { file ->
            val id = runId(file.name) ?: return@mapNotNull null
            try {
                RunRating.fromJson(file.readText())?.let { id to it }
            } catch (e: IOException) {
                Log.w("Lauftakt", "${file.name} nicht lesbar", e)
                null
            }
        }.toMap()
    }

    /** Eine leere Bewertung löscht die vorhandene. */
    @Synchronized
    @Throws(IOException::class)
    fun save(directory: File, runId: Long, rating: RunRating, /** Zeitpunkt der Änderung, falls nicht gerade eben. */ changedAt: Long = 0) {
        if (rating.isEmpty) return delete(directory, runId)
        // Erst vollständig schreiben, damit ein Abbruch die alte Notiz nicht zerstört.
        val temp = File(directory, "bewertung.tmp")
        temp.writeText(rating.toJson())
        if (!temp.renameTo(file(directory, runId))) throw IOException(tr("Bewertung nicht gespeichert", "Rating not saved"))
        if (changedAt > 0) file(directory, runId).setLastModified(changedAt)
        ratings = ratings + (runId to rating)
    }

    @Synchronized
    fun delete(directory: File, runId: Long) {
        file(directory, runId).delete()
        ratings = ratings - runId
    }

    fun file(directory: File, runId: Long) = File(directory, "$PREFIX$runId$SUFFIX")

    /** Kennung des Laufs, wenn [name] zu einer Bewertung gehört. */
    fun runId(name: String): Long? =
        if (name.startsWith(PREFIX) && name.endsWith(SUFFIX)) name.removeSurrounding(PREFIX, SUFFIX).toLongOrNull() else null
}
