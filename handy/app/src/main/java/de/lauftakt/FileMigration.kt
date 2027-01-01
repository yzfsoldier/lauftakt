package de.lauftakt

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * Benennt die Dateien bis App 0.44 auf Englisch um. Läuft vor allem anderen in [App] und macht nach einem Abbruch dort weiter.
 * Nur für den Übergang: fliegt heraus, sobald das Handy einmal mit App 0.45 gestartet ist.
 */
internal object FileMigration {
    /**
     * Klappt etwas nicht, startet die App lieber gar nicht. Mit leerem Verlauf hielte der Abgleich alle Läufe für gelöscht
     * und entfernte sie auch vom Server.
     */
    @JvmStatic
    fun run(context: Context) {
        moveSettings(context)
        var count = 0
        for ((from, to) in moves(context.filesDir, context.cacheDir)) {
            move(from, to)
            count++
        }
        if (count > 0) Log.i("Lauftakt", "$count Dateien und Ordner umbenannt")
    }

    /** Erst die Ordner, dann ihr Inhalt; deshalb entsteht jeder Schritt erst, wenn der vorige erledigt ist. */
    internal fun moves(files: File, cache: File): Sequence<Pair<File, File>> = sequence {
        val runs = File(files, "runs")
        yield(File(files, "laeufe") to runs)
        for (file in runs.listFiles().orEmpty()) yield(file to File(runs, english(file.name) ?: continue))
        val backup = File(files, "backup")
        yield(File(files, "sicherung") to backup)
        yield(File(backup, "vor-abgleich.zip") to File(backup, "before-sync.zip"))
        yield(File(files, "profil") to File(files, "profile"))
        yield(File(files, "hochgeladen.json") to File(files, "synced.json"))
        yield(File(files, "absturz.txt") to File(files, "crash.txt"))
        yield(File(cache, "karte") to File(cache, "map"))
    }.filter { (from) -> from.exists() }

    private fun english(name: String): String? = NAMES[name] ?: PREFIXES.firstNotNullOfOrNull { (old, new) ->
        if (name.matches(Regex("$old\\d+\\.json"))) new + name.removePrefix(old) else null
    }

    internal fun move(from: File, to: File) {
        when {
            !to.exists() -> if (!from.renameTo(to)) throw IOException("$from ließ sich nicht in $to umbenennen")
            from.isDirectory && to.isDirectory -> {
                for (child in from.listFiles().orEmpty()) move(child, File(to, child.name))
                from.delete() // nur, wenn er leer ist
            }
            // Nie etwas überschreiben, was unter dem neuen Namen schon da ist.
            from.isFile && to.isFile && from.readBytes().contentEquals(to.readBytes()) -> from.delete()
            else -> Log.w("Lauftakt", "$from bleibt liegen, $to gibt es schon")
        }
    }

    private fun moveSettings(context: Context) {
        val old = context.getSharedPreferences("einstellungen", Context.MODE_PRIVATE).all
        if (old.isEmpty()) return
        val edit = context.getSharedPreferences(Settings.FILE, Context.MODE_PRIVATE).edit()
        for ((key, value) in old) when (value) {
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Float -> edit.putFloat(key, value)
            is String -> edit.putString(key, value)
            else -> throw IOException("Einstellung $key hat einen unbekannten Typ")
        }
        if (!edit.commit()) throw IOException("Einstellungen nicht gespeichert")
        context.deleteSharedPreferences("einstellungen")
    }

    private val NAMES = mapOf(
        "orte.json" to "places.json", "schuhe.json" to "shoes.json", "von_der_uhr.txt" to "from_watch.txt",
        "uebernommen.txt" to "adopted.txt", "bericht.offen" to "report.pending",
    )
    private val PREFIXES = listOf("bewertung_" to "rating_", "bericht_" to "report_", "wetter_" to "weather_")
}
