package de.lauftakt.history

import android.util.Log
import de.lauftakt.place.RunName
import de.lauftakt.sync.SharedSetting
import de.lauftakt.tr
import java.io.File
import java.io.IOException

/** Bewahrt die eigenen Namen der Läufe neben den Läufen auf. */
object NameStore {
    /** Eigene Namen nach Kennung des Laufs, Stand nach dem letzten [load]. */
    @Volatile var names: Map<Long, String> = emptyMap()
        private set

    @Synchronized
    fun load(directory: File) {
        names = read(directory).mapNotNull { (id, it) -> if (it.value.isEmpty()) null else id to it.value }.toMap()
    }

    /** Auch wieder entfernte Namen, dann leer. */
    @Synchronized
    fun read(directory: File): Map<Long, SharedSetting> {
        val file = file(directory)
        if (!file.exists()) return emptyMap()
        val entries = SharedSetting.parse(file.readText())
        if (entries == null) Log.w("Lauftakt", "${file.name} nicht lesbar")
        return clean(entries.orEmpty())
    }

    /** Ein leerer Name gibt dem Lauf wieder den automatischen. */
    @Synchronized
    @Throws(IOException::class)
    fun rename(directory: File, id: Long, name: String) {
        val title = RunName.clean(name) ?: throw IOException(tr("Der Name darf höchstens ${RunName.MAX} Zeichen haben.", "The name can have at most ${RunName.MAX} characters."))
        val old = read(directory)
        // Auch gegen einen Eintrag eines Geräts, dessen Uhr vorgeht, soll die Änderung gelten.
        write(directory, old + (id to SharedSetting(title, maxOf(System.currentTimeMillis(), (old[id]?.at ?: 0) + 1))))
    }

    /** Übernimmt spätere Änderungen vom Server oder aus einer Datensicherung. */
    @Synchronized
    @Throws(IOException::class)
    fun merge(directory: File, entries: Map<String, SharedSetting>): Boolean {
        val old = read(directory)
        val later = clean(entries).filter { (id, it) -> it.at > (old[id]?.at ?: 0) }
        if (later.isNotEmpty()) write(directory, old + later)
        return later.any { (id, it) -> it.value != old[id]?.value.orEmpty() }
    }

    @Synchronized
    @Throws(IOException::class)
    fun delete(directory: File, id: Long) {
        val old = read(directory)
        if (id in old) write(directory, old - id)
    }

    fun toJson(names: Map<Long, SharedSetting>) = SharedSetting.toJson(names.mapKeys { "${it.key}" })

    private fun clean(entries: Map<String, SharedSetting>): Map<Long, SharedSetting> = entries.mapNotNull { (key, it) ->
        val name = RunName.clean(it.value)
        key.toLongOrNull()?.let { id -> if (name == null) null else id to it.copy(value = name) }
    }.toMap()

    private fun write(directory: File, names: Map<Long, SharedSetting>) {
        directory.mkdirs()
        // Erst vollständig schreiben, damit ein Abbruch die alten Angaben nicht zerstört.
        val temp = File(directory, "names.tmp")
        temp.writeText(toJson(names))
        if (!temp.renameTo(file(directory))) throw IOException(tr("Name nicht gespeichert", "Name not saved"))
    }

    private fun file(directory: File) = File(directory, RunName.FILE)
}
