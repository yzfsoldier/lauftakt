package de.lauftakt.test.map

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.http.HttpResponseCache
import android.util.Log
import de.lauftakt.test.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lädt Kartenkacheln. OpenStreetMap verlangt eine eigene Kennung, einen
 * Zwischenspeicher nach den Angaben des Servers und keinen Abruf auf Vorrat:
 * https://operations.osmfoundation.org/policies/tiles/
 */
object TileClient {
    private const val CACHE_BYTES = 50L * 1024 * 1024
    private const val STALE_SECONDS = 365 * 24 * 60 * 60

    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(4)

    /** Null, wenn die Kachel weder abrufbar noch gespeichert ist. */
    suspend fun load(cacheDirectory: File, source: MapSource, tile: MapTile, key: String): Bitmap? = withContext(io) {
        installCache(cacheDirectory)
        val url = URL(source.url(tile, key))
        try {
            fetch(url, offline = false)
        } catch (e: IOException) {
            // Ohne Verbindung genügt auch eine ältere gespeicherte Kachel.
            try {
                fetch(url, offline = true)
            } catch (e: IOException) {
                Log.w("Lauftakt", "Kartenkachel nicht geladen: ${e.javaClass.simpleName}")
                null
            }
        }
    }

    /**
     * Bei einem falschen Schlüssel liefert CARTO ein Hinweisbild, das 30 Tage gültig bliebe.
     * Deshalb beginnt der Speicher nach jeder Änderung des Schlüssels neu.
     */
    @Synchronized
    fun clearCache(directory: File) {
        installCache(directory)
        try {
            HttpResponseCache.getInstalled()?.delete()
        } catch (e: IOException) {
            Log.w("Lauftakt", "Kartenspeicher nicht geleert", e)
        }
    }

    @Synchronized
    private fun installCache(directory: File) {
        if (HttpResponseCache.getInstalled() != null) return
        try {
            HttpResponseCache.install(File(directory, "karte"), CACHE_BYTES)
        } catch (e: IOException) {
            Log.w("Lauftakt", "Kein Zwischenspeicher für die Karte", e)
        }
    }

    private fun fetch(url: URL, offline: Boolean): Bitmap {
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", "PrivateRunTracker/${BuildConfig.VERSION_NAME} (Android, personal use)")
            if (offline) connection.setRequestProperty("Cache-Control", "only-if-cached, max-stale=$STALE_SECONDS")
            if (connection.responseCode != 200) throw IOException("Kartendienst meldet ${connection.responseCode}")
            val bytes = connection.inputStream.use { it.readBytes() }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("Kein Bild")
        } finally {
            connection.disconnect()
        }
    }
}
