package de.lauftakt.test.history

import android.content.ContentResolver
import android.content.ContentUris
import android.os.Environment
import android.provider.MediaStore
import android.util.Log

/**
 * Findet die Aufzeichnungen unter Download/Lauftakt. Android zeigt der App dort nur Dateien,
 * die sie selbst angelegt hat; dafür braucht sie keine Speicherberechtigung.
 */
class RunRepository(private val resolver: ContentResolver) {
    private class Cached(val size: Long, val record: RunRecord?)

    private val cache = mutableMapOf<Long, Cached>()

    /** Neueste zuerst. Liest nur neue oder geänderte Dateien; nicht auf dem Main-Thread aufrufen. */
    @Synchronized
    fun load(exceptFile: String?): List<RunRecord> {
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val found = mutableListOf<RunRecord>()
        resolver.query(
            collection,
            arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.SIZE),
            "${MediaStore.Downloads.RELATIVE_PATH} = ? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE ?",
            arrayOf("${Environment.DIRECTORY_DOWNLOADS}/Lauftakt/", "lauftakt%.csv"), null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val size = cursor.getLong(2)
                if (cursor.getString(1) == exceptFile) continue
                val known = cache[id]?.takeIf { it.size == size } ?: read(id, size)?.also { cache[id] = it }
                known?.record?.let(found::add)
            }
        }
        return found.sortedByDescending { it.startedAtMs }
    }

    private fun read(id: Long, size: Long): Cached? = try {
        val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
        resolver.openInputStream(uri)?.bufferedReader()?.useLines { Cached(size, RunParser.parse(id, it)) }
    } catch (e: Exception) {
        Log.w("Lauftakt", "Aufzeichnung $id nicht lesbar", e)
        null
    }
}
