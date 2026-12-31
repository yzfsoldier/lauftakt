package de.lauftakt.test.weather

import de.lauftakt.test.history.RunPoint
import de.lauftakt.test.history.RunRecord
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Schätzt den Wind entlang der Strecke aus Windrichtung und Laufrichtung. Die Werte gelten für
 * freies Gelände; Häuser und Bäume lenken den Wind um und bremsen ihn.
 */
class Headwind private constructor(
    /** km/h je Abschnitt von 100 m, positiv von vorn, negativ von hinten; null ohne klare Laufrichtung. */
    val alongKmh: List<Int?>,
    /** Anteile der Abschnitte mit bekannter Richtung, der Rest ist Seitenwind. */
    val against: Float, val behind: Float,
) {
    companion object {
        /** Schwächerer Wind spielt beim Laufen kaum eine Rolle, und seine Richtung schwankt stark. */
        private const val MIN_WIND_KMH = 8.0
        /** Kommt man in 100 m kaum vom Fleck (Kehrtwende, enge Runde), gibt es keine sinnvolle Richtung. */
        private const val MIN_MOVE_M = 40.0
        private const val METERS_PER_DEGREE = 111_320.0
        private const val STRETCH_M = 100
        /** Bis 60° neben der Laufrichtung zählt der Wind als Gegen- oder Rückenwind. */
        private const val CLEAR = 0.5

        /** Null ohne GPS, ohne Windrichtung oder bei schwachem Wind. */
        fun of(run: RunRecord, weather: Weather?): Headwind? {
            val from = weather?.windDirection ?: return null
            if (weather.wind < MIN_WIND_KMH) return null
            val places = run.points.filter { it.latitude != null && it.longitude != null }
            if (places.size < 2) return null
            val parts = run.stretches.map { stretch ->
                facing(nearest(places, stretch.untilM - STRETCH_M), nearest(places, stretch.untilM), from)
            }
            val known = parts.filterNotNull()
            if (known.isEmpty()) return null
            return Headwind(
                parts.map { part -> part?.let { (it * weather.wind).roundToInt() } },
                known.count { it >= CLEAR } / known.size.toFloat(), known.count { it <= -CLEAR } / known.size.toFloat(),
            )
        }

        private fun nearest(places: List<RunPoint>, meters: Int): RunPoint {
            val i = places.binarySearchBy(meters) { it.distanceM }.let { if (it >= 0) it else (-it - 1).coerceAtMost(places.lastIndex) }
            val before = places[(i - 1).coerceAtLeast(0)]
            return if (abs(before.distanceM - meters) < abs(places[i].distanceM - meters)) before else places[i]
        }

        /** Kosinus zwischen Laufrichtung und Windherkunft: 1 genau von vorn, -1 genau von hinten. */
        private fun facing(a: RunPoint, b: RunPoint, from: Int): Double? {
            val north = (b.latitude!! - a.latitude!!) * METERS_PER_DEGREE
            val east = (b.longitude!! - a.longitude!!) * METERS_PER_DEGREE * cos(Math.toRadians(a.latitude))
            val move = hypot(north, east)
            if (move < MIN_MOVE_M) return null
            val angle = Math.toRadians(from.toDouble())
            return (north * cos(angle) + east * sin(angle)) / move
        }
    }
}
