package de.lauftakt.test.place

import de.lauftakt.test.history.RunRecord
import java.time.Instant
import java.time.ZoneId

/** Name aus Tageszeit und Ort, etwa „Mittagslauf in Bottrop“. Ohne bekannten Ort bleibt die Tageszeit. */
object RunName {
    fun of(run: RunRecord, places: Map<String, String>, zone: ZoneId = ZoneId.systemDefault()): String {
        val time = when (Instant.ofEpochMilli(run.startedAtMs).atZone(zone).hour) {
            in 5..9 -> "Morgenlauf"
            in 10..11 -> "Vormittagslauf"
            in 12..13 -> "Mittagslauf"
            in 14..17 -> "Nachmittagslauf"
            in 18..21 -> "Abendlauf"
            else -> "Nachtlauf"
        }
        val place = PlaceStore.cell(run)?.let(places::get)
        return if (place.isNullOrEmpty()) time else "$time in $place"
    }
}
