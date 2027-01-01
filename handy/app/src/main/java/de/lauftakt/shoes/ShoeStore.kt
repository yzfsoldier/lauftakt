package de.lauftakt.shoes

import de.lauftakt.tr
import android.util.Log
import java.io.File
import java.io.IOException
import de.lauftakt.sync.SharedSetting

/** Bewahrt die Schuhe neben den Läufen auf. */
object ShoeStore {
    /** Stand nach dem letzten [load] oder [change]. */
    @Volatile var box = ShoeBox()
        private set

    @Synchronized
    fun load(directory: File) {
        box = read(directory)
    }

    @Synchronized
    fun read(directory: File): ShoeBox = file(directory).takeIf(File::exists)?.let { file ->
        val entries = SharedSetting.parse(file.readText())
        if (entries == null) Log.w("Lauftakt", "${file.name} nicht lesbar")
        entries?.let { ShoeBox().merge(it) }
    } ?: ShoeBox()

    @Synchronized
    @Throws(IOException::class)
    fun change(directory: File, change: (ShoeBox, now: Long) -> ShoeBox): Boolean {
        val old = read(directory)
        val new = change(old, System.currentTimeMillis())
        if (new.entries != old.entries) {
            directory.mkdirs()
            // Erst vollständig schreiben, damit ein Abbruch die alten Angaben nicht zerstört.
            val temp = File(directory, "shoes.tmp")
            temp.writeText(new.toJson())
            if (!temp.renameTo(file(directory))) throw IOException(tr("Schuhe nicht gespeichert", "Shoes not saved"))
        }
        box = new
        return new.entries != old.entries
    }

    /** Übernimmt spätere Änderungen vom Server oder aus einer Datensicherung. */
    fun merge(directory: File, entries: Map<String, SharedSetting>): Boolean = change(directory) { box, _ -> box.merge(entries) }

    fun file(directory: File) = File(directory, ShoeBox.FILE)
}
