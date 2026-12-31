package de.lauftakt.test.weather

import org.json.JSONException
import org.json.JSONObject

/** Wetter zur Mitte eines Laufs. */
data class Weather(
    val temperature: Double,
    val apparent: Double,
    /** Prozent */
    val humidity: Int,
    /** Millimeter in der Stunde davor */
    val precipitation: Double,
    /** Wetterschlüssel der WMO */
    val code: Int,
    /** km/h */
    val wind: Double,
    val gusts: Double,
    /** Grad, aus denen der Wind kommt (0 = Nord, 90 = Ost); null bei Abrufen vor App 0.17. */
    val windDirection: Int? = null,
) {
    val description: String
        get() = when (code) {
            0 -> "Klar"
            1 -> "Überwiegend klar"
            2 -> "Teils bewölkt"
            3 -> "Bedeckt"
            45, 48 -> "Nebel"
            51, 53, 55 -> "Nieselregen"
            56, 57 -> "Gefrierender Nieselregen"
            61 -> "Leichter Regen"
            63 -> "Regen"
            65 -> "Starker Regen"
            66, 67 -> "Gefrierender Regen"
            71 -> "Leichter Schneefall"
            73 -> "Schneefall"
            75 -> "Starker Schneefall"
            77 -> "Schneegriesel"
            80, 81, 82 -> "Regenschauer"
            85, 86 -> "Schneeschauer"
            95 -> "Gewitter"
            96, 99 -> "Gewitter mit Hagel"
            else -> "Unbekannt"
        }

    /** Himmelsrichtung, aus der der Wind kommt. */
    val windOrigin: String? get() = windDirection?.let { DIRECTIONS[(it + 22) / 45 % 8] }

    fun toJson(): String = JSONObject()
        .put("temperatur", temperature).put("gefuehlt", apparent).put("feuchte", humidity)
        .put("niederschlag", precipitation).put("code", code).put("wind", wind).put("boeen", gusts)
        .putOpt("windrichtung", windDirection)
        .toString()

    companion object {
        private val DIRECTIONS = listOf("Nord", "Nordost", "Ost", "Südost", "Süd", "Südwest", "West", "Nordwest")

        fun fromJson(json: String): Weather? = try {
            val o = JSONObject(json)
            Weather(
                o.getDouble("temperatur"), o.getDouble("gefuehlt"), o.getInt("feuchte"),
                o.getDouble("niederschlag"), o.getInt("code"), o.getDouble("wind"), o.getDouble("boeen"),
                if (o.has("windrichtung")) o.getInt("windrichtung") else null,
            )
        } catch (e: JSONException) {
            null
        }
    }
}
