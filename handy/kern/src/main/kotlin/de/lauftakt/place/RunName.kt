package de.lauftakt.place

import de.lauftakt.tr
import de.lauftakt.history.RunRecord
import java.time.Instant
import java.time.ZoneId

/** Name aus Tageszeit und Ort, etwa „Mittagslauf in Bottrop“. Ohne bekannten Ort bleibt die Tageszeit. */
object RunName {
    /** Eigene Namen in Datensicherungen und auf dem Handy, nach Kennung des Laufs; leer heißt wieder automatisch. */
    const val FILE = "names.json"
    const val MAX = 80

    /** Eigener Name in einer Zeile; null, wenn er zu lang ist. */
    fun clean(text: String): String? = text.replace(Regex("[\\s\\p{Cc}]+"), " ").trim().takeIf { it.length <= MAX }

    fun of(run: RunRecord, places: Map<String, String>, zone: ZoneId): String =
        of(run.startedAtMs, PlaceClient.cell(run)?.let(places::get), zone)

    fun of(startedAtMs: Long, place: String?, zone: ZoneId): String {
        val time = when (Instant.ofEpochMilli(startedAtMs).atZone(zone).hour) {
            in 5..9 -> tr("Morgenlauf", "Morning run")
            in 10..11 -> tr("Vormittagslauf", "Late morning run")
            in 12..13 -> tr("Mittagslauf", "Midday run")
            in 14..17 -> tr("Nachmittagslauf", "Afternoon run")
            in 18..21 -> tr("Abendlauf", "Evening run")
            else -> tr("Nachtlauf", "Night run")
        }
        return if (place.isNullOrEmpty()) time else tr("$time in $place", "$time in $place")
    }
}
