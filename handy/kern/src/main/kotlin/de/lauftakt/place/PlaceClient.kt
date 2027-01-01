package de.lauftakt.place

import de.lauftakt.tr
import de.lauftakt.history.RunRecord
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Fragt den Ort bei Nominatim ab, dem Suchdienst von OpenStreetMap. Dessen Regeln verlangen
 * eine Kennung der App, gespeicherte Ergebnisse und höchstens eine Anfrage pro Sekunde.
 */
class PlaceClient(private val load: (String) -> String) {
    /** [agent] nennt dem Dienst Programm und Version. */
    constructor(agent: String) : this({ url -> download(url, agent) })

    /** Leer, wenn der Dienst dort keinen Ort kennt. [cell] siehe [PlaceClient.cell]. */
    @Throws(IOException::class)
    fun fetch(cell: String): String = parse(load(url(cell)))

    companion object {
        /** Start des Laufs auf 0,01 Grad (etwa 1 km) gerundet, damit er nicht genau nach außen gelangt. */
        fun cell(run: RunRecord): String? =
            run.points.firstOrNull { it.latitude != null && it.longitude != null }
                ?.let { String.format(Locale.ROOT, "%.2f,%.2f", it.latitude, it.longitude) }

        /** Stufe 10 liefert die Stadt oder Gemeinde, keine Straßen. */
        fun url(cell: String): String {
            val (latitude, longitude) = cell.split(",")
            return "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=$latitude&lon=$longitude" +
                "&zoom=10&layer=address&accept-language=de"
        }

        @Throws(IOException::class)
        fun parse(json: String): String = try {
            val answer = JSONObject(json)
            val address = answer.optJSONObject("address")
            when {
                address != null -> listOf("city", "town", "village", "municipality")
                    .firstNotNullOfOrNull { address.optString(it).ifBlank { null } }.orEmpty()
                answer.has("error") -> ""
                else -> throw IOException(tr("Unerwartete Antwort", "Unexpected answer"))
            }
        } catch (e: JSONException) {
            throw IOException(tr("Unerwartete Antwort", "Unexpected answer"), e)
        }

        private fun download(url: String, agent: String): String {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 20_000
                // Der Zwischenspeicher der Karte gilt sonst für die ganze App.
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", agent)
                if (connection.responseCode != 200) throw IOException(tr("Ortsdienst meldet ${connection.responseCode}", "Place service reports ${connection.responseCode}"))
                return connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }
    }
}
