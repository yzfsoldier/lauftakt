package de.lauftakt.weather

import de.lauftakt.tr
import de.lauftakt.history.RunRecord
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Fragt das Wetter bei Open-Meteo ab (kostenlos für private Nutzung, ohne Konto). */
class WeatherClient(private val load: (String) -> String) {
    /** [agent] nennt dem Dienst das Programm. Die Vorgabe von Android enthielte das genaue Handymodell. */
    constructor(agent: String = "Android") : this({ url -> download(url, agent) })

    /** Null, wenn der Lauf keine Position hat oder der Dienst nichts dazu weiß. */
    @Throws(IOException::class)
    fun fetch(run: RunRecord, now: Instant = Instant.now()): Weather? {
        val url = url(run, now) ?: return null
        return parse(load(url), middle(run).epochSecond)
    }

    companion object {
        /** So weit reicht die Vorhersage-Schnittstelle sicher zurück, danach hilft das Archiv. */
        private const val RECENT_DAYS = 60L
        private const val VALUES = "temperature_2m,apparent_temperature,relative_humidity_2m,precipitation," +
            "weather_code,wind_speed_10m,wind_gusts_10m,wind_direction_10m"

        private fun middle(run: RunRecord) = Instant.ofEpochMilli(run.startedAtMs + (run.durationMs + run.pausedMs) / 2)

        fun url(run: RunRecord, now: Instant): String? {
            val start = run.points.firstOrNull { it.latitude != null && it.longitude != null } ?: return null
            val time = middle(run)
            val base = if (Duration.between(time, now).toDays() > RECENT_DAYS) {
                "https://archive-api.open-meteo.com/v1/archive"
            } else {
                "https://api.open-meteo.com/v1/forecast"
            }
            val day = time.atOffset(ZoneOffset.UTC).toLocalDate()
            // Auf 0,1 Grad (etwa 10 km) gerundet, damit der Startpunkt nicht nach außen gelangt.
            // Die Höhe gleicht den Temperaturunterschied in hügeligem Gelände aus.
            val place = String.format(Locale.ROOT, "latitude=%.1f&longitude=%.1f", start.latitude, start.longitude) +
                (start.altitudeM?.let { "&elevation=${(it / 10).roundToInt() * 10}" } ?: "")
            return "$base?$place&hourly=$VALUES&start_date=$day&end_date=$day&timeformat=unixtime&timezone=UTC"
        }

        /** Nimmt die volle Stunde, die [epochSecond] am nächsten liegt. */
        fun parse(json: String, epochSecond: Long): Weather? = try {
            val hourly = JSONObject(json).getJSONObject("hourly")
            val times = hourly.getJSONArray("time")
            val i = (0 until times.length()).minByOrNull { abs(times.getLong(it) - epochSecond) }
            fun value(name: String) = hourly.getJSONArray(name).getDouble(i!!)
            if (i == null) null
            else Weather(
                value("temperature_2m"), value("apparent_temperature"), value("relative_humidity_2m").roundToInt(),
                value("precipitation"), value("weather_code").toInt(), value("wind_speed_10m"), value("wind_gusts_10m"),
                value("wind_direction_10m").roundToInt(),
            )
        } catch (e: JSONException) {
            null // etwa null-Werte, solange das Archiv einen Tag noch nicht enthält
        }

        private fun download(url: String, agent: String): String {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
            // Der Zwischenspeicher der Karte gilt sonst für die ganze App.
            connection.useCaches = false
                connection.readTimeout = 20_000
                connection.setRequestProperty("User-Agent", agent)
                if (connection.responseCode != 200) throw IOException(tr("Wetterdienst meldet ${connection.responseCode}", "Weather service reports ${connection.responseCode}"))
                return connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }
    }
}
