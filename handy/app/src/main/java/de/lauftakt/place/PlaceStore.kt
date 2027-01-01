package de.lauftakt.place

import android.util.Log
import de.lauftakt.BuildConfig
import de.lauftakt.history.RunRecord
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Merkt sich Ortsnamen je Gegend. Läufe vom selben Startpunkt brauchen so nur eine Anfrage. */
object PlaceStore {
    private const val TAG = "Lauftakt"
    private const val AGENT = "PrivateRunTracker/${BuildConfig.VERSION_NAME} (Android, personal use)"
    private const val PAUSE_MS = 1100L
    private val updating = AtomicBoolean()

    /** Ort nach Gegend, leer wo es keinen gibt. */
    @Volatile var places: Map<String, String> = emptyMap()
        private set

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
    fun update(directory: File, runs: List<RunRecord>, client: PlaceClient = PlaceClient(AGENT), pauseMs: Long = PAUSE_MS) {
        if (!updating.compareAndSet(false, true)) return
        try {
            val missing = runs.mapNotNull(PlaceClient::cell).distinct().filter { it !in places }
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

    /** Übernimmt Ortsnamen vom eigenen Server, die hier fehlen. */
    @Synchronized
    fun take(directory: File, found: Map<String, String>): Boolean {
        // Im Hintergrund ist die Datei vielleicht noch nicht gelesen, Speichern würde sie sonst leeren.
        load(directory)
        val new = found - places.keys
        if (new.isNotEmpty()) save(directory, places + new)
        return new.isNotEmpty()
    }

    /** Vergisst Gegenden, in denen kein Lauf mehr beginnt. */
    fun prune(directory: File, runs: List<RunRecord>) {
        val used = runs.mapNotNull(PlaceClient::cell).toSet()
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

    private fun file(directory: File) = File(directory, "places.json")
}
