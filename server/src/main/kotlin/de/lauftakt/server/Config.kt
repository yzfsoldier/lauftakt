package de.lauftakt.server

import jakarta.mail.internet.InternetAddress
import kotlinx.serialization.Serializable
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import java.nio.file.Files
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

        /** [key] ist im Browser sichtbar. Auf eine Adresse beschränkt gälte er in der App nicht. */
        fun carto(key: String) = MapSource(
            "https://basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}@2x.png?key=${URLEncoder.encode(key, Charsets.UTF_8)}",
            "© OpenStreetMap-Mitwirkende © CARTO", "https://carto.com/attribution/",
        )
    }
}

/** Anmeldung über einen Anbieter mit OpenID Connect, gedacht für Authentik. */
data class OidcConfig(
    /** Ohne / am Ende. */ val issuer: String,
    val clientId: String,
    val clientSecret: String,
    /** Beschriftung des Knopfs. */ val label: String = "Authentik",
    /** Ist sie gesetzt, bestimmt diese Gruppe bei jeder Anmeldung, wer Admin ist. */ val adminGroup: String? = null,
    /** Legt bei der ersten Anmeldung ein Konto an. */ val createUsers: Boolean = true,
) {
    override fun toString() = "OidcConfig($issuer, $clientId)"

    companion object {
        fun fromEnvironment(env: Map<String, String>): OidcConfig? {
            fun value(name: String) = env.value(name)
            val issuer = value("OIDC_ISSUER") ?: return null
            val uri = try { URI(issuer) } catch (e: URISyntaxException) { null }
            if (uri?.host == null || uri.scheme != "https" && !(uri.scheme == "http" && uri.host in Config.LOCAL)) {
                throw ConfigException("OIDC_ISSUER muss mit https:// beginnen, etwa https://auth.example.de/application/o/lauftakt/.")
            }
            val secret = env.secret("OIDC_CLIENT_SECRET")
            return OidcConfig(
                issuer.removeSuffix("/.well-known/openid-configuration").trimEnd('/'),
                value("OIDC_CLIENT_ID") ?: throw ConfigException("Zu OIDC_ISSUER fehlt OIDC_CLIENT_ID."),
                secret ?: throw ConfigException("Zu OIDC_ISSUER fehlt OIDC_CLIENT_SECRET."),
                value("OIDC_NAME") ?: "Authentik", value("OIDC_ADMIN_GRUPPE"), Config.switch(env, "OIDC_NEUE_KONTEN", default = true),
            )
        }
    }
}

enum class Encryption(val port: Int) { STARTTLS(587), TLS(465), NONE(25) }

/** Zugang zum Mailserver. */
data class MailConfig(
    val host: String, val port: Int, val encryption: Encryption, /** Null ohne Anmeldung. */ val user: String?, val password: String?, val from: InternetAddress,
) {
    override fun toString() = "MailConfig($host:$port, $encryption)"

    companion object {
        fun fromEnvironment(env: Map<String, String>): MailConfig? {
            val host = env.value("SMTP_HOST") ?: return null
            val encryption = when (env.value("SMTP_VERSCHLUESSELUNG")?.lowercase()) {
                null, "starttls" -> Encryption.STARTTLS
                "tls" -> Encryption.TLS
                "aus" -> Encryption.NONE
                else -> throw ConfigException("SMTP_VERSCHLUESSELUNG muss „starttls“, „tls“ oder „aus“ sein.")
            }
            val port = (env.value("SMTP_PORT") ?: "${encryption.port}").toIntOrNull()?.takeIf { it in 1..65535 } ?: throw ConfigException("SMTP_PORT ist keine gültige Zahl.")
            val user = env.value("SMTP_USER")
            val password = env.secret("SMTP_PASSWORD")
            if ((user == null) != (password == null)) throw ConfigException("SMTP_USER und SMTP_PASSWORD gehören zusammen.")
            if (user != null && encryption == Encryption.NONE) throw ConfigException("Ohne Verschlüsselung ginge SMTP_PASSWORD offen durchs Netz. Bitte SMTP_VERSCHLUESSELUNG ändern.")
            val from = env.value("SMTP_FROM") ?: user ?: throw ConfigException("Zu SMTP_HOST fehlt SMTP_FROM, etwa lauftakt@example.de.")
            val address = try {
                InternetAddress(from, true).also { Mailer.address(it.address) }
            } catch (e: Exception) {
                throw ConfigException("SMTP_FROM ist keine gültige Adresse. Richtig ist etwa lauftakt@example.de oder Lauftakt <lauftakt@example.de>.")
            }
            if (address.personal == null) address.setPersonal("Lauftakt", "UTF-8")
            return MailConfig(host, port, encryption, user, password, address)
        }
    }
}

private fun Map<String, String>.value(name: String) = get(name)?.trim()?.ifEmpty { null }

/** Direkt oder aus der Datei, die NAME_FILE nennt. */
private fun Map<String, String>.secret(name: String) = value(name) ?: value("${name}_FILE")?.let { file ->
    try { Files.readString(Path.of(file)).trim().ifEmpty { null } } catch (e: IOException) { throw ConfigException("${name}_FILE lässt sich nicht lesen: $file") }
}

/** Sprachmodell mit einer Schnittstelle wie bei OpenAI. */
class AiConfig(val url: String, val key: String) {
    companion object {
        fun fromEnvironment(env: Map<String, String>): AiConfig? {
            val url = env.value("LAUFTAKT_KI_URL") ?: return null
            val uri = try { URI(url) } catch (e: URISyntaxException) { null }
            // Auch ohne HTTPS, denn das Modell läuft oft im selben Netz wie dieser Server.
            if (uri?.scheme?.lowercase() !in setOf("http", "https") || uri?.host == null || uri.userInfo != null || uri.query != null || uri.fragment != null) {
                throw ConfigException("LAUFTAKT_KI_URL ist keine gültige Adresse. Richtig ist etwa https://ki.example.de/v1.")
            }
            return AiConfig("${uri.scheme}://${uri.authority}${uri.path.trimEnd('/').ifEmpty { "/v1" }}", env.secret("LAUFTAKT_KI_KEY").orEmpty())
        }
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
    /** Null, wenn es nur Passwörter gibt. */
    val oidc: OidcConfig? = null,
    /** Null, wenn der Server keine Mails verschicken kann. */
    val mail: MailConfig? = null,
    /** Jeder, der die Seite erreicht, darf ein Konto anlegen. */
    val registration: Boolean = false,
    /** CARTO-Schlüssel für die App; sie bekommt ihn beim Abgleich. */
    val appMapKey: String? = null,
    /** Wetter bei Open-Meteo und Orte bei Nominatim abrufen. */
    val weather: Boolean = false,
    val places: Boolean = false,
    /** Null, wenn der Server keine Berichte erstellen kann. */
    val ai: AiConfig? = null,
    /** Schlüssel für GitHub, mit dem sich die App aktualisiert. Jede verbundene App bekommt ihn. */
    val updateKey: String? = null,
    /** Eigener CARTO-Schlüssel für geteilte Läufe. Jeder mit einem Link kann ihn sehen, deshalb nie [appMapKey]. */
    val sharedMapKey: String? = null,
) {
    /** Karte für geteilte Läufe; null, wenn die Karte ausgeschaltet ist. */
    val sharedMap: MapSource? get() = map?.let { sharedMapKey?.let(MapSource::carto) ?: MapSource.openStreetMap() }

    /** Ohne HTTPS nur auf dem eigenen Rechner, siehe [parseOrigin]. */
    val secure: Boolean get() = origin.startsWith("https://")

    companion object {
        internal val LOCAL = setOf("localhost", "127.0.0.1")

        fun fromEnvironment(env: Map<String, String> = System.getenv()) = Config(
            parseOrigin(env["LAUFTAKT_URL"].orEmpty()),
            dataFolder(env),
            env["LAUFTAKT_WEB"]?.let(Path::of),
            (env["LAUFTAKT_PORT"] ?: "8080").toIntOrNull() ?: throw ConfigException("LAUFTAKT_PORT ist keine Zahl."),
            if (!switch(env, "LAUFTAKT_KARTE", default = true)) null
            else env.value("LAUFTAKT_CARTO_KEY")?.let(MapSource::carto) ?: MapSource.openStreetMap(),
            OidcConfig.fromEnvironment(env),
            MailConfig.fromEnvironment(env),
            switch(env, "LAUFTAKT_REGISTRIERUNG", default = false),
            env.value("LAUFTAKT_CARTO_KEY"),
            switch(env, "LAUFTAKT_WETTER", default = true),
            switch(env, "LAUFTAKT_ORTE", default = true),
            AiConfig.fromEnvironment(env),
            env.secret("LAUFTAKT_UPDATE_KEY"),
            env.value("LAUFTAKT_CARTO_KEY_TEILEN"),
        )

        fun dataFolder(env: Map<String, String> = System.getenv()): Path = Path.of(env["LAUFTAKT_DATEN"] ?: "/daten")

        internal fun switch(env: Map<String, String>, name: String, default: Boolean) = when (env[name].orEmpty().trim().lowercase()) {
            "" -> default
            "an" -> true
            "aus" -> false
            else -> throw ConfigException("$name muss „an“ oder „aus“ sein.")
        }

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
