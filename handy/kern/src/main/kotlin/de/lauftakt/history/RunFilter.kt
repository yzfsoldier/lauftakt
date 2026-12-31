package de.lauftakt.history

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Auswahl im Verlauf. Dieselben Regeln stehen für das Web in `web/src/filter.svelte.ts`, bitte immer beide ändern. */
data class RunFilter(val text: String = "", val year: Int? = null, val length: Length? = null) {
    /** In Metern, etwas großzügig: Ein gemessener Zehner hat oft nur 9,95 km. */
    enum class Length(val label: String, val from: Int, /** ausschließlich */ val to: Int) {
        SHORT("unter 5 km", 0, 4950), MEDIUM("5 bis 10 km", 4950, 9900), LONG("10 bis 21 km", 9900, 20_900),
        HALF_MARATHON("ab Halbmarathon", 20_900, Int.MAX_VALUE),
    }

    private val words = text.lowercase(Locale.GERMAN).split(Regex("\\s+")).filter { it.isNotEmpty() }
    val active: Boolean get() = words.isNotEmpty() || year != null || length != null

    /** Jedes Wort muss vorkommen: in Name mit Ort, Datum, Wetter oder Notiz. */
    fun matches(run: RunRecord, name: String, weather: String?, note: String?, zone: ZoneId): Boolean {
        if (year != null && year(run, zone) != year) return false
        if (length != null && (run.distanceM < length.from || run.distanceM >= length.to)) return false
        if (words.isEmpty()) return true
        val all = listOfNotNull(name, Instant.ofEpochMilli(run.startedAtMs).atZone(zone).format(DATE), weather, note).joinToString(" ").lowercase(Locale.GERMAN)
        return words.all { it in all }
    }

    companion object {
        /** Kurz und lang, damit „30. dez.“ ebenso passt wie „dezember“. */
        private val DATE = DateTimeFormatter.ofPattern("d. MMM yyyy, HH:mm MMMM yyyy", Locale.GERMAN)

        fun year(run: RunRecord, zone: ZoneId): Int = Instant.ofEpochMilli(run.startedAtMs).atZone(zone).year
    }
}
