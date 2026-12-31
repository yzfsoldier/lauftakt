package de.lauftakt.test.place

import de.lauftakt.test.BuildConfig
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fragt den Ort bei Nominatim ab, dem Suchdienst von OpenStreetMap. Dessen Regeln verlangen
 * eine Kennung der App, gespeicherte Ergebnisse und höchstens eine Anfrage pro Sekunde.
 */
class PlaceClient(private val load: (String) -> String = ::download) {
    /** Leer, wenn der Dienst dort keinen Ort kennt. [cell] siehe [PlaceStore.cell]. */
    @Throws(IOException::class)
    fun fetch(cell: String): String = parse(load(url(cell)))

    companion object {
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
                else -> throw IOException("Unerwartete Antwort")
            }
        } catch (e: JSONException) {
            throw IOException("Unerwartete Antwort", e)
        }

        private fun download(url: String): String {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 20_000
                // Der Zwischenspeicher der Karte gilt sonst für die ganze App.
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", "PrivateRunTracker/${BuildConfig.VERSION_NAME} (Android, personal use)")
                if (connection.responseCode != 200) throw IOException("Ortsdienst meldet ${connection.responseCode}")
                return connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }
    }
}
