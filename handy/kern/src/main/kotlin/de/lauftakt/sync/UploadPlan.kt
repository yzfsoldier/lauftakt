package de.lauftakt.sync

import org.json.JSONException
import org.json.JSONObject

/** Ein Lauf auf dem Handy; [hash] wie in [RemoteRun], [rating] als JSON von RunRating. */
data class LocalRun(val id: Long, val hash: String, val rating: String?)

/**
 * Was zuletzt hochgeladen wurde, je Lauf. Ohne diese Liste würde die App einen Lauf immer wieder schicken,
 * den der Server selbst ergänzt hat und der deshalb dort anders aussieht.
 */
class Uploaded(runs: Map<Long, LocalRun> = emptyMap()) {
    private val runs = runs.toMutableMap()

    operator fun get(id: Long): LocalRun? = runs[id]
    fun put(run: LocalRun) { runs[run.id] = run }
    /** Vergisst Läufe, die es auf dem Handy nicht mehr gibt. */
    fun keep(ids: Set<Long>) { runs.keys.retainAll(ids) }

    fun toJson(): String = JSONObject().also { json ->
        for (run in runs.values) json.put("${run.id}", JSONObject().put("csv", run.hash).putOpt("bewertung", run.rating))
    }.toString()

    companion object {
        /** Bei einer unlesbaren Datei leer; dann vergleicht die App nur mit dem Server. */
        fun fromJson(text: String): Uploaded = try {
            val json = JSONObject(text)
            Uploaded(json.keys().asSequence().associate { key ->
                val run = json.getJSONObject(key)
                key.toLong() to LocalRun(key.toLong(), run.getString("csv"), if (run.has("bewertung")) run.getString("bewertung") else null)
            })
        } catch (e: JSONException) {
            Uploaded()
        } catch (e: NumberFormatException) {
            Uploaded()
        }
    }
}

/** Was zu einem Lauf noch zu schicken ist. */
data class Upload(val run: LocalRun, val csv: Boolean, val rating: Boolean, /** Den Lauf gibt es dort noch nicht. */ val isNew: Boolean)

object UploadPlan {
    /** Älteste zuerst. Vom Server verschwindet nichts, auch wenn der Lauf auf dem Handy gelöscht wurde. */
    fun of(local: List<LocalRun>, remote: Map<Long, RemoteRun>, uploaded: Uploaded): List<Upload> = local.sortedBy { it.id }.mapNotNull { run ->
        val there = remote[run.id]
        val last = uploaded[run.id]
        val csv = there == null || there.hash != run.hash && last?.hash != run.hash
        val rating = when {
            run.rating == there?.rating -> false
            // Fehlt sie hier, ist sie nur dann gelöscht, wenn sie von hier kam. Sonst kennt sie allein der Server.
            run.rating == null -> last?.rating != null
            else -> there == null || last == null || run.rating != last.rating
        }
        Upload(run, csv, rating, there == null).takeIf { csv || rating }
    }
}
