package de.lauftakt.place

import de.lauftakt.history.RunRecord
import java.time.Instant
import java.time.ZoneId

/** Name aus Tageszeit und Ort, etwa „Mittagslauf in Bottrop“. Ohne bekannten Ort bleibt die Tageszeit. */
object RunName {
    fun of(run: RunRecord, places: Map<String, String>, zone: ZoneId): String =
        of(run.startedAtMs, PlaceClient.cell(run)?.let(places::get), zone)

    fun of(startedAtMs: Long, place: String?, zone: ZoneId): String {
        val time = when (Instant.ofEpochMilli(startedAtMs).atZone(zone).hour) {
            in 5..9 -> "Morgenlauf"
            in 10..11 -> "Vormittagslauf"
            in 12..13 -> "Mittagslauf"
            in 14..17 -> "Nachmittagslauf"
            in 18..21 -> "Abendlauf"
            else -> "Nachtlauf"
        }
        return if (place.isNullOrEmpty()) time else "$time in $place"
    }
}
