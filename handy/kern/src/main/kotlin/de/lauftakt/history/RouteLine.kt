package de.lauftakt.history

import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Vereinfachte Strecke für kleine Karten in Listen: Breite und Länge in Grad. */
object RouteLine {
    /** Genügt für ein paar Hundert Pixel Breite. */
    private const val MAX_POINTS = 100
    private const val PRECISION = 1e5

    /** Leer, wenn der Lauf keine Strecke hat. */
    fun of(run: RunRecord): List<Pair<Double, Double>> {
        val places = run.points.mapNotNull { p ->
            val latitude = p.latitude?.takeIf { it in -85.0..85.0 }
            val longitude = p.longitude?.takeIf { it in -180.0..180.0 }
            if (latitude == null || longitude == null) null else latitude to longitude
        }
        if (places.size < 2) return emptyList()
        if (places.size <= MAX_POINTS) return places
        // Gleichmäßig verteilt, Anfang und Ende bleiben.
        return List(MAX_POINTS) { places[(it * places.lastIndex / (MAX_POINTS - 1.0)).roundToInt()] }
    }

    /** Kurzer Text nach Googles „Encoded Polyline Algorithm“, auf etwa einen Meter genau. */
    fun encode(places: List<Pair<Double, Double>>): String = buildString {
        var before = 0L to 0L
        for (place in places) {
            val now = (place.first * PRECISION).roundToLong() to (place.second * PRECISION).roundToLong()
            for (step in listOf(now.first - before.first, now.second - before.second)) {
                var rest = if (step < 0) (step shl 1).inv() else step shl 1
                while (rest >= 0x20) {
                    append(((rest and 0x1f or 0x20) + 63).toInt().toChar())
                    rest = rest shr 5
                }
                append((rest + 63).toInt().toChar())
            }
            before = now
        }
    }

    /** Leer, wenn der Text nicht passt. */
    fun decode(text: String): List<Pair<Double, Double>> {
        val steps = mutableListOf<Long>()
        var value = 0L
        var shift = 0
        for (char in text) {
            val bits = char.code - 63
            if (bits !in 0..63 || shift > 30) return emptyList()
            value = value or ((bits and 0x1f).toLong() shl shift)
            if (bits >= 0x20) shift += 5
            else {
                steps += if (value and 1L == 1L) (value shr 1).inv() else value shr 1
                value = 0
                shift = 0
            }
        }
        if (shift != 0 || steps.size % 2 != 0) return emptyList()
        var latitude = 0L
        var longitude = 0L
        return steps.chunked(2) { (north, east) ->
            latitude += north
            longitude += east
            latitude / PRECISION to longitude / PRECISION
        }.takeIf { places -> places.size > 1 && places.all { it.first in -85.0..85.0 && it.second in -180.0..180.0 } }.orEmpty()
    }
}
