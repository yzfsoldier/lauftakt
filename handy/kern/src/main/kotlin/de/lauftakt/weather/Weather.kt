package de.lauftakt.weather

import de.lauftakt.tr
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
            0 -> tr("Klar", "Clear")
            1 -> tr("Überwiegend klar", "Mostly clear")
            2 -> tr("Teils bewölkt", "Partly cloudy")
            3 -> tr("Bedeckt", "Overcast")
            45, 48 -> tr("Nebel", "Fog")
            51, 53, 55 -> tr("Nieselregen", "Drizzle")
            56, 57 -> tr("Gefrierender Nieselregen", "Freezing drizzle")
            61 -> tr("Leichter Regen", "Light rain")
            63 -> tr("Regen", "Rain")
            65 -> tr("Starker Regen", "Heavy rain")
            66, 67 -> tr("Gefrierender Regen", "Freezing rain")
            71 -> tr("Leichter Schneefall", "Light snow")
            73 -> tr("Schneefall", "Snow")
            75 -> tr("Starker Schneefall", "Heavy snow")
            77 -> tr("Schneegriesel", "Snow grains")
            80, 81, 82 -> tr("Regenschauer", "Rain showers")
            85, 86 -> tr("Schneeschauer", "Snow showers")
            95 -> tr("Gewitter", "Thunderstorm")
            96, 99 -> tr("Gewitter mit Hagel", "Thunderstorm with hail")
            else -> tr("Unbekannt", "Unknown")
        }

    /** Himmelsrichtung, aus der der Wind kommt. */
    val windOrigin: String? get() = windDirection?.let { DIRECTIONS[(it + 22) / 45 % 8] }

    fun toJson(): String = JSONObject()
        .put("temperatur", temperature).put("gefuehlt", apparent).put("feuchte", humidity)
        .put("niederschlag", precipitation).put("code", code).put("wind", wind).put("boeen", gusts)
        .putOpt("windrichtung", windDirection)
        .toString()

    companion object {
        private val DIRECTIONS get() = listOf(tr("Nord", "north"), tr("Nordost", "north-east"), tr("Ost", "east"), tr("Südost", "south-east"), tr("Süd", "south"), tr("Südwest", "south-west"), tr("West", "west"), tr("Nordwest", "north-west"))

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
