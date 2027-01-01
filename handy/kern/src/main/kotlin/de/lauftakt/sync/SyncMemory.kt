package de.lauftakt.sync

import de.lauftakt.tr
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Gemeinsamer Stand eines Laufs nach dem letzten Abgleich. */
sealed interface Known {
    data class Same(val hash: String, val rating: String?) : Known
    /** Auf dem Handy gelöscht, der Server weiß es noch nicht. */
    data object DeletedHere : Known
    /** Auf beiden Seiten gelöscht. Taucht er hier wieder auf, hat ihn der Nutzer selbst eingelesen. */
    data object Gone : Known
}

/** Merkt sich den gemeinsamen Stand in [file]. Darf aus mehreren Threads benutzt werden. */
class SyncMemory(val file: File) {
    private val runs: MutableMap<Long, Known> = if (file.exists()) read(file.readText()) else mutableMapOf()

    @Synchronized fun all(): Map<Long, Known> = runs.toMap()

    /** Trägt [new] ein, außer der Nutzer hat den Lauf seit [old] gelöscht. */
    @Synchronized
    fun update(id: Long, old: Known?, new: Known) {
        if (runs[id] == old) runs[id] = new
    }

    @Synchronized fun isStill(id: Long, known: Known?) = runs[id] == known

    /** Sofort gespeichert, sonst käme der Lauf nach einem Absturz vom Server zurück. */
    @Synchronized
    @Throws(IOException::class)
    fun deletedHere(id: Long) {
        runs[id] = Known.DeletedHere
        save()
    }

    @Synchronized
    @Throws(IOException::class)
    fun clear() {
        runs.clear()
        save()
    }

    @Synchronized
    @Throws(IOException::class)
    fun save() {
        val json = JSONObject()
        for ((id, known) in runs) json.put("$id", when (known) {
            is Known.Same -> JSONObject().put("csv", known.hash).putOpt("bewertung", known.rating)
            Known.DeletedHere -> JSONObject().put("geloescht", "hier")
            Known.Gone -> JSONObject().put("geloescht", "beide")
        })
        val temp = File(file.path + ".tmp")
        temp.writeText(json.toString())
        if (!temp.renameTo(file)) throw IOException(tr("${file.name} nicht gespeichert", "${file.name} not saved"))
    }

    private companion object {
        /** Bei einer unlesbaren Datei leer. Dann gilt nur der Vergleich mit dem Server. */
        fun read(text: String): MutableMap<Long, Known> = try {
            val json = JSONObject(text)
            json.keys().asSequence().associateTo(mutableMapOf()) { key ->
                val run = json.getJSONObject(key)
                key.toLong() to when (run.optString("geloescht")) {
                    "hier" -> Known.DeletedHere
                    "beide" -> Known.Gone
                    else -> Known.Same(run.getString("csv"), if (run.has("bewertung")) run.getString("bewertung") else null)
                }
            }
        } catch (e: JSONException) {
            mutableMapOf()
        } catch (e: NumberFormatException) {
            mutableMapOf()
        }
    }
}
