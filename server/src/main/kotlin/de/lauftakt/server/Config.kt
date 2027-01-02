package de.lauftakt.server

import de.lauftakt.Language
import de.lauftakt.tr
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
data class MapSource(
    val url: String, val attribution: String, val attributionUrl: String,
    val dark: Boolean = false, /** Es gibt keine dunklen Kacheln, der Browser kehrt ihre Helligkeit um. */ val invert: Boolean = false,
) {
    /** Dieselbe Karte in Dunkel. */
    fun darkened() = if (LIGHT in url) copy(url = url.replace(LIGHT, "/dark_all/"), dark = true) else copy(dark = true, invert = true)

    /** Für die Content-Security-Policy. */
    val host: String get() = url.split('/').take(3).joinToString("/")

    companion object {
        private const val LIGHT = "/rastertiles/voyager/"

        fun openStreetMap() = MapSource(
            "https://tile.openstreetmap.org/{z}/{x}/{y}.png", "© OpenStreetMap-Mitwirkende", "https://www.openstreetmap.org/copyright",
        )

        /** [key] ist im Browser sichtbar. Auf eine Adresse beschränkt gälte er in der App nicht. */
        fun carto(key: String) = MapSource(
            "https://basemaps.cartocdn.com$LIGHT{z}/{x}/{y}@2x.png?key=${URLEncoder.encode(key, Charsets.UTF_8)}",
            "© OpenStreetMap-Mitwirkende © CARTO", "https://carto.com/attribution/",
        )
    }
}

/** Anmeldung über einen beliebigen Anbieter mit OpenID Connect, etwa Authentik, Keycloak oder Authelia. */
data class OidcConfig(
    /** Ohne / am Ende. */ val issuer: String,
    val clientId: String,
    val clientSecret: String,
    /** Name des Anbieters, wie ihn die Nutzer sehen. */ val label: String = DEFAULT_LABEL,
    /** Ist sie gesetzt, bestimmt diese Gruppe bei jeder Anmeldung, wer Admin ist. */ val adminGroup: String? = null,
    /** Legt bei der ersten Anmeldung ein Konto an. */ val createUsers: Boolean = true,
) {
    override fun toString() = "OidcConfig($issuer, $clientId)"

    companion object {
        /** Passt in „Mit … anmelden“ und „Sign in with …“. */
        const val DEFAULT_LABEL = "Single Sign-on"

        fun fromEnvironment(env: Map<String, String>): OidcConfig? {
            fun value(name: String) = env.value(name)
            val issuer = value("OIDC_ISSUER") ?: return null
            val uri = try { URI(issuer) } catch (e: URISyntaxException) { null }
            if (uri?.host == null || uri.scheme != "https" && !(uri.scheme == "http" && uri.host in Config.LOCAL)) {
                throw ConfigException(tr("OIDC_ISSUER muss mit https:// beginnen, etwa https://auth.example.de/.", "OIDC_ISSUER must start with https://, for example https://auth.example.de/."))
            }
            val secret = env.secret("OIDC_CLIENT_SECRET")
            return OidcConfig(
                issuer.removeSuffix("/.well-known/openid-configuration").trimEnd('/'),
                value("OIDC_CLIENT_ID") ?: throw ConfigException(tr("Zu OIDC_ISSUER fehlt OIDC_CLIENT_ID.", "OIDC_ISSUER is set, but OIDC_CLIENT_ID is missing.")),
                secret ?: throw ConfigException(tr("Zu OIDC_ISSUER fehlt OIDC_CLIENT_SECRET.", "OIDC_ISSUER is set, but OIDC_CLIENT_SECRET is missing.")),
                value("OIDC_NAME") ?: DEFAULT_LABEL, value("OIDC_ADMIN_GROUP"), Config.switch(env, "OIDC_NEW_ACCOUNTS", default = true),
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
            val encryption = when (env.value("SMTP_ENCRYPTION")?.lowercase()) {
                null, "starttls" -> Encryption.STARTTLS
                "tls" -> Encryption.TLS
                "off", "aus" -> Encryption.NONE
                else -> throw ConfigException(tr("SMTP_ENCRYPTION muss „starttls“, „tls“ oder „off“ sein.", "SMTP_ENCRYPTION must be “starttls”, “tls” or “off”."))
            }
            val port = (env.value("SMTP_PORT") ?: "${encryption.port}").toIntOrNull()?.takeIf { it in 1..65535 } ?: throw ConfigException(tr("SMTP_PORT ist keine gültige Zahl.", "SMTP_PORT is not a valid number."))
            val user = env.value("SMTP_USER")
            val password = env.secret("SMTP_PASSWORD")
            if ((user == null) != (password == null)) throw ConfigException(tr("SMTP_USER und SMTP_PASSWORD gehören zusammen.", "SMTP_USER and SMTP_PASSWORD belong together."))
            if (user != null && encryption == Encryption.NONE) throw ConfigException(tr("Ohne Verschlüsselung ginge SMTP_PASSWORD offen durchs Netz. Bitte SMTP_ENCRYPTION ändern.", "Without encryption, SMTP_PASSWORD would travel the network in the clear. Please change SMTP_ENCRYPTION."))
            val from = env.value("SMTP_FROM") ?: user ?: throw ConfigException(tr("Zu SMTP_HOST fehlt SMTP_FROM, etwa lauftakt@example.de.", "SMTP_HOST is set, but SMTP_FROM is missing, for example lauftakt@example.de."))
            val address = try {
                InternetAddress(from, true).also { Mailer.address(it.address) }
            } catch (e: Exception) {
                throw ConfigException(tr("SMTP_FROM ist keine gültige Adresse. Richtig ist etwa lauftakt@example.de oder Lauftakt <lauftakt@example.de>.", "SMTP_FROM is not a valid address. Correct would be lauftakt@example.de or Lauftakt <lauftakt@example.de>."))
            }
            if (address.personal == null) address.setPersonal("Lauftakt", "UTF-8")
            return MailConfig(host, port, encryption, user, password, address)
        }
    }
}

private fun Map<String, String>.value(name: String) = get(name)?.trim()?.ifEmpty { null }

/** Direkt oder aus der Datei, die NAME_FILE nennt. */
private fun Map<String, String>.secret(name: String) = value(name) ?: value("${name}_FILE")?.let { file ->
    try { Files.readString(Path.of(file)).trim().ifEmpty { null } } catch (e: IOException) { throw ConfigException(tr("${name}_FILE lässt sich nicht lesen: $file", "${name}_FILE cannot be read: $file")) }
}

/** Sprachmodell mit einer Schnittstelle wie bei OpenAI. */
class AiConfig(
    val url: String, val key: String,
    /** Null: das erste, das der Anbieter nennt. */
    val model: String? = null,
    /** Je Bericht eine zufällige Sitzungskennung mitschicken, wie CommandCode sie verlangt. */
    val session: Boolean = false,
    /** CommandCode soll nur Anbieter nehmen, die nichts speichern. */
    val zeroRetention: Boolean = false,
) {
    companion object {
        fun fromEnvironment(env: Map<String, String>): AiConfig? {
            val url = env.value("LAUFTAKT_AI_URL") ?: return null
            val uri = try { URI(url) } catch (e: URISyntaxException) { null }
            // Auch ohne HTTPS, denn das Modell läuft oft im selben Netz wie dieser Server.
            if (uri?.scheme?.lowercase() !in setOf("http", "https") || uri?.host == null || uri.userInfo != null || uri.query != null || uri.fragment != null) {
                throw ConfigException(tr("LAUFTAKT_AI_URL ist keine gültige Adresse. Richtig ist etwa https://ki.example.de/v1.", "LAUFTAKT_AI_URL is not a valid address. Correct would be https://ki.example.de/v1."))
            }
            return AiConfig("${uri.scheme}://${uri.authority}${uri.path.trimEnd('/').ifEmpty { "/v1" }}", env.secret("LAUFTAKT_AI_KEY").orEmpty(),
                env.value("LAUFTAKT_AI_MODEL"), Config.switch(env, "LAUFTAKT_AI_SESSION", false), Config.switch(env, "LAUFTAKT_AI_ZDR", false))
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
            (env["LAUFTAKT_PORT"] ?: "8080").toIntOrNull() ?: throw ConfigException(tr("LAUFTAKT_PORT ist keine Zahl.", "LAUFTAKT_PORT is not a number.")),
            if (!switch(env, "LAUFTAKT_MAP", default = true)) null
            else env.value("LAUFTAKT_CARTO_KEY")?.let(MapSource::carto) ?: MapSource.openStreetMap(),
            OidcConfig.fromEnvironment(env),
            MailConfig.fromEnvironment(env),
            switch(env, "LAUFTAKT_REGISTRATION", default = false),
            env.value("LAUFTAKT_CARTO_KEY"),
            switch(env, "LAUFTAKT_WEATHER", default = true),
            switch(env, "LAUFTAKT_PLACES", default = true),
            AiConfig.fromEnvironment(env),
            env.secret("LAUFTAKT_UPDATE_KEY"),
            env.value("LAUFTAKT_CARTO_KEY_SHARED"),
        )

        /** Für Konsole, Log und Anfragen ohne Angabe; Browser und App nennen ihre Sprache selbst. */
        fun language(env: Map<String, String>): Language = env.value("LAUFTAKT_LANGUAGE").let { wanted ->
            if (wanted == null) Language.GERMAN else Language.of(wanted) ?: throw ConfigException("LAUFTAKT_LANGUAGE muss „de“ oder „en“ sein. / LAUFTAKT_LANGUAGE must be “de” or “en”.")
        }

        fun dataFolder(env: Map<String, String> = System.getenv()): Path = Path.of(env["LAUFTAKT_DATA"] ?: "/data")

        internal fun switch(env: Map<String, String>, name: String, default: Boolean) = when (env[name].orEmpty().trim().lowercase()) {
            "" -> default
            "on", "an" -> true
            "off", "aus" -> false
            else -> throw ConfigException(tr("$name muss „on“ oder „off“ sein.", "$name must be “on” or “off”."))
        }

        fun parseOrigin(url: String): String {
            val uri = try { URI(url.trim()) } catch (e: URISyntaxException) { null }
            val host = uri?.host?.lowercase()
            val scheme = uri?.scheme?.lowercase()
            if (uri == null || host == null || uri.userInfo != null || uri.query != null || uri.path !in setOf("", "/") ||
                scheme != "https" && !(scheme == "http" && host in LOCAL)
            ) {
                throw ConfigException(tr("LAUFTAKT_URL muss die Adresse des Servers mit https:// und ohne Pfad enthalten, etwa https://lauf.example.de.", "LAUFTAKT_URL must be the address of the server with https:// and without a path, for example https://lauf.example.de."))
            }
            val port = uri.port.takeIf { it != -1 && it != if (scheme == "https") 443 else 80 }
            return "$scheme://$host${port?.let { ":$it" } ?: ""}"
        }
    }
}
