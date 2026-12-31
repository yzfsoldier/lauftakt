package de.lauftakt.test.weather

import de.lauftakt.test.history.RunRecord
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/** Schätzt den Sonnenstand, damit ein klarer Abend keine Sonne als Symbol bekommt. */
object Daylight {
    /** Mittelpunkt der Sonne bei Auf- und Untergang, mit Lichtbrechung. */
    private const val HORIZON = -0.83

    /** Zur Mitte des Laufs, wie das Wetter. Ohne Position gilt es als Tag. */
    fun during(run: RunRecord): Boolean {
        val start = run.points.firstOrNull { it.latitude != null && it.longitude != null } ?: return true
        val middle = run.startedAtMs + (run.durationMs + run.pausedMs) / 2
        return elevation(start.latitude!!.toDouble(), start.longitude!!.toDouble(), middle) > HORIZON
    }

    /** Höhe der Sonne in Grad, auf etwa ein halbes Grad genau (Näherung des Astronomical Almanac). */
    fun elevation(latitude: Double, longitude: Double, epochMs: Long): Double {
        val days = epochMs / 86_400_000.0 - 10_957.5 // seit 1.1.2000, 12 Uhr UTC
        val anomaly = Math.toRadians(357.528 + 0.9856003 * days)
        val ecliptic = Math.toRadians(280.460 + 0.9856474 * days + 1.915 * sin(anomaly) + 0.020 * sin(2 * anomaly))
        val tilt = Math.toRadians(23.439)
        val declination = asin(sin(tilt) * sin(ecliptic))
        val ascension = Math.atan2(cos(tilt) * sin(ecliptic), cos(ecliptic))
        val sidereal = Math.toRadians((280.46062 + 360.98564737 * days + longitude) % 360)
        val phi = Math.toRadians(latitude)
        return Math.toDegrees(asin(sin(phi) * sin(declination) + cos(phi) * cos(declination) * cos(sidereal - ascension)))
    }
}
