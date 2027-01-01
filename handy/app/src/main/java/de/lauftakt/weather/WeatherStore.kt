package de.lauftakt.weather

import android.util.Log
import de.lauftakt.history.RunRecord
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Bewahrt das Wetter neben den Läufen auf und holt fehlendes nach. */
object WeatherStore {
    private const val TAG = "Lauftakt"
    private val updating = AtomicBoolean()

    /** Wetter nach Kennung des Laufs. */
    @Volatile var weather: Map<Long, Weather> = emptyMap()
        private set

    @Synchronized
    fun load(directory: File) {
        weather = directory.listFiles().orEmpty().mapNotNull { file ->
            val id = file.name.removeSurrounding("weather_", ".json").toLongOrNull() ?: return@mapNotNull null
            try {
                Weather.fromJson(file.readText())?.let { id to it }
            } catch (e: IOException) {
                Log.w(TAG, "${file.name} nicht lesbar", e)
                null
            }
        }.toMap()
    }

    /** Blockiert während der Abrufe. Was ohne Internet fehlt, folgt beim nächsten Aufruf. */
    fun update(directory: File, runs: List<RunRecord>, client: WeatherClient = WeatherClient()) {
        if (!updating.compareAndSet(false, true)) return
        try {
            for (run in runs) {
                // Vor App 0.17 fehlte die Windrichtung, solche Einträge werden einmal erneuert.
                if (weather[run.id]?.windDirection != null) continue
                val found = client.fetch(run) ?: continue
                save(directory, run.id, found)
            }
        } catch (e: IOException) {
            Log.w(TAG, "Wetter nicht abgerufen: ${e.javaClass.simpleName}")
        } finally {
            updating.set(false)
        }
    }

    /** Übernimmt Wetter vom eigenen Server, wenn es hier fehlt. */
    @Synchronized
    fun take(directory: File, runId: Long, json: String): Boolean {
        if (file(directory, runId).exists()) return false
        save(directory, runId, Weather.fromJson(json) ?: return false)
        return true
    }

    @Synchronized
    fun delete(directory: File, runId: Long) {
        file(directory, runId).delete()
        weather = weather - runId
    }

    @Synchronized
    private fun save(directory: File, runId: Long, found: Weather) {
        file(directory, runId).writeText(found.toJson())
        weather = weather + (runId to found)
    }

    private fun file(directory: File, runId: Long) = File(directory, "weather_$runId.json")
}
