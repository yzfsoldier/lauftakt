package de.lauftakt.server

import java.net.URI
import java.net.URISyntaxException
import java.nio.file.Path

class ConfigException(message: String) : Exception(message)

/** Einstellungen aus Umgebungsvariablen. */
data class Config(
    /** Adresse, unter der Browser den Server erreichen, ohne Pfad. */
    val origin: String,
    val data: Path,
    /** Ordner mit der gebauten Weboberfläche; null in Tests und bei der Entwicklung. */
    val web: Path?,
    val port: Int = 8080,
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
