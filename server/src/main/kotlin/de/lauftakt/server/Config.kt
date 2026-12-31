package de.lauftakt.server

import kotlinx.serialization.Serializable
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import java.nio.file.Path

class ConfigException(message: String) : Exception(message)

/**
 * Kartenkacheln lädt der Browser selbst: OpenStreetMap rät von eigenen Zwischenspeichern ab und verlangt von
 * Webseiten die Angabe, von welcher Seite der Abruf kommt (https://operations.osmfoundation.org/policies/tiles/).
 */
@Serializable
data class MapSource(val url: String, val attribution: String, val attributionUrl: String) {
    /** Für die Content-Security-Policy. */
    val host: String get() = url.split('/').take(3).joinToString("/")

    companion object {
        fun openStreetMap() = MapSource(
            "https://tile.openstreetmap.org/{z}/{x}/{y}.png", "© OpenStreetMap-Mitwirkende", "https://www.openstreetmap.org/copyright",
        )

        /** [key] ist im Browser sichtbar und sollte bei CARTO auf die eigene Adresse beschränkt sein. */
        fun carto(key: String) = MapSource(
            "https://basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}@2x.png?key=${URLEncoder.encode(key, Charsets.UTF_8)}",
            "© OpenStreetMap-Mitwirkende © CARTO", "https://carto.com/attribution/",
        )
    }
}

/** Einstellungen aus Umgebungsvariablen. */
data class Config(
    /** Adresse, unter der Browser den Server erreichen, ohne Pfad. */
    val origin: String,
    val data: Path,
    /** Ordner mit der gebauten Weboberfläche; null in Tests und bei der Entwicklung. */
    val web: Path?,
    val port: Int = 8080,
    /** Null, wenn die Karte ausgeschaltet ist. */
    val map: MapSource? = MapSource.openStreetMap(),
) {
    /** Ohne HTTPS nur auf dem eigenen Rechner, siehe [parseOrigin]. */
    val secure: Boolean get() = origin.startsWith("https://")

    companion object {
        private val LOCAL = setOf("localhost", "127.0.0.1")

        fun fromEnvironment(env: Map<String, String> = System.getenv()) = Config(
            parseOrigin(env["LAUFTAKT_URL"].orEmpty()),
            Path.of(env["LAUFTAKT_DATEN"] ?: "/daten"),
            env["LAUFTAKT_WEB"]?.let(Path::of),
            (env["LAUFTAKT_PORT"] ?: "8080").toIntOrNull() ?: throw ConfigException("LAUFTAKT_PORT ist keine Zahl."),
            when (env["LAUFTAKT_KARTE"].orEmpty().lowercase()) {
                "", "an" -> env["LAUFTAKT_CARTO_KEY"]?.trim()?.ifEmpty { null }?.let(MapSource::carto) ?: MapSource.openStreetMap()
                "aus" -> null
                else -> throw ConfigException("LAUFTAKT_KARTE muss „an“ oder „aus“ sein.")
            },
        )

        fun parseOrigin(url: String): String {
            val uri = try { URI(url.trim()) } catch (e: URISyntaxException) { null }
            val host = uri?.host?.lowercase()
            val scheme = uri?.scheme?.lowercase()
            if (uri == null || host == null || uri.userInfo != null || uri.query != null || uri.path !in setOf("", "/") ||
                scheme != "https" && !(scheme == "http" && host in LOCAL)
            ) {
                throw ConfigException("LAUFTAKT_URL muss die Adresse des Servers mit https:// und ohne Pfad enthalten, etwa https://lauf.example.de.")
            }
            val port = uri.port.takeIf { it != -1 && it != if (scheme == "https") 443 else 80 }
            return "$scheme://$host${port?.let { ":$it" } ?: ""}"
        }
    }
}
