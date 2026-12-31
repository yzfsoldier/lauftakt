package de.lauftakt.test.place

import android.util.Log
import de.lauftakt.test.history.RunRecord
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Merkt sich Ortsnamen je Gegend. Läufe vom selben Startpunkt brauchen so nur eine Anfrage. */
object PlaceStore {
    private const val TAG = "Lauftakt"
    private const val PAUSE_MS = 1100L
    private val updating = AtomicBoolean()

    /** Ort nach Gegend, leer wo es keinen gibt. */
    @Volatile var places: Map<String, String> = emptyMap()
        private set

    /** Start des Laufs auf 0,01 Grad (etwa 1 km) gerundet, damit er nicht genau nach außen gelangt. */
    fun cell(run: RunRecord): String? =
        run.points.firstOrNull { it.latitude != null && it.longitude != null }
            ?.let { String.format(Locale.ROOT, "%.2f,%.2f", it.latitude, it.longitude) }

    @Synchronized
    fun load(directory: File) {
        val file = file(directory)
        places = if (!file.exists()) emptyMap() else try {
            JSONObject(file.readText()).let { o -> o.keys().asSequence().associateWith(o::getString) }
        } catch (e: IOException) {
            unreadable(e)
        } catch (e: JSONException) {
            unreadable(e)
        }
    }

    /** Blockiert während der Abrufe. Was ohne Internet fehlt, folgt beim nächsten Aufruf. */
    fun update(directory: File, runs: List<RunRecord>, client: PlaceClient = PlaceClient(), pauseMs: Long = PAUSE_MS) {
        if (!updating.compareAndSet(false, true)) return
        try {
            val missing = runs.mapNotNull(::cell).distinct().filter { it !in places }
            missing.forEachIndexed { i, cell ->
                if (i > 0) Thread.sleep(pauseMs)
                save(directory, places + (cell to client.fetch(cell)))
            }
        } catch (e: IOException) {
            Log.w(TAG, "Ort nicht abgerufen: ${e.javaClass.simpleName}")
        } finally {
            updating.set(false)
        }
    }

    /** Vergisst Gegenden, in denen kein Lauf mehr beginnt. */
    fun prune(directory: File, runs: List<RunRecord>) {
        val used = runs.mapNotNull(::cell).toSet()
        val kept = places.filterKeys { it in used }
        if (kept.size < places.size) save(directory, kept)
    }

    @Synchronized
    private fun save(directory: File, changed: Map<String, String>) {
        file(directory).writeText(JSONObject(changed).toString())
        places = changed
    }

    private fun unreadable(e: Exception): Map<String, String> {
        Log.w(TAG, "Orte nicht lesbar", e)
        return emptyMap()
    }

    private fun file(directory: File) = File(directory, "orte.json")
}
