package de.lauftakt.update

import de.lauftakt.tr
import de.lauftakt.BuildConfig
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Eine veröffentlichte Version mit ihrer App-Datei. */
data class Release(val code: Int, val name: String, val notes: String, val url: String, val size: Long, val sha256: String)

/** Die Meldung ist für die Anzeige gedacht. */
class UpdateException(message: String) : IOException(message)

/** Liest Veröffentlichungen aus dem privaten Repository. Der Schlüssel geht nur an GitHub selbst. */
class ReleaseClient(
    private val key: String,
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    fun latest(): Release {
        val connection = connect(URL("$API/releases/latest"), "application/vnd.github+json")
        try {
            return parse(connection.inputStream.use { it.readBytes() }.decodeToString())
        } finally {
            connection.disconnect()
        }
    }

    /** Lädt nach [target] und prüft Größe und Prüfsumme. */
    fun download(release: Release, target: File) {
        val connection = connect(URL(release.url), "application/octet-stream")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        size += n
                        if (size > release.size) break
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                }
            }
            val sum = digest.digest().joinToString("") { "%02x".format(it) }
            if (size != release.size || sum != release.sha256) throw UpdateException(tr("Die Datei kam beschädigt an.", "The file arrived damaged."))
        } catch (e: IOException) {
            target.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    /** GitHub leitet Dateien an einen anderen Server weiter; dorthin darf der Schlüssel nicht mit. */
    private fun connect(start: URL, accept: String): HttpURLConnection {
        var url = start
        repeat(4) {
            if (url.protocol != "https") throw UpdateException(tr("Unsichere Weiterleitung abgelehnt.", "Insecure redirect rejected."))
            val connection = open(url)
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "PrivateRunTracker/${BuildConfig.VERSION_NAME}")
            connection.setRequestProperty("Accept", accept)
            if (url.host == HOST) connection.setRequestProperty("Authorization", "Bearer $key")
            val status = connection.responseCode
            if (status == 200) return connection
            val location = connection.getHeaderField("Location")
            connection.disconnect()
            when (status) {
                301, 302, 303, 307, 308 -> url = URL(url, location ?: throw UpdateException(tr("GitHub antwortet unvollständig.", "GitHub sends an incomplete answer.")))
                401 -> throw UpdateException(tr("GitHub lehnt den Schlüssel ab. Vielleicht ist er abgelaufen.", "GitHub rejects the key. It may have expired."))
                404 -> throw UpdateException(tr("Keine Veröffentlichung gefunden, oder der Schlüssel darf das Repository nicht lesen.", "No release found, or the key may not read the repository."))
                403, 429 -> throw UpdateException(tr("GitHub verweigert den Zugriff ($status). Der Schlüssel braucht „Contents: Read-only“.", "GitHub denies access ($status). The key needs “Contents: Read-only”."))
                else -> throw UpdateException(tr("GitHub meldet Fehler $status.", "GitHub reports error $status."))
            }
        }
        throw UpdateException(tr("Zu viele Weiterleitungen.", "Too many redirects."))
    }

    companion object {
        private const val HOST = "api.github.com"
        private const val API = "https://$HOST/repos/yzfsoldier/lauftakt"
        /** Der Name der Datei trägt den versionCode, siehe veroeffentlichen.sh. */
        private val FILE = Regex("lauftakt-(\\d{1,9})\\.apk")
        private const val MAX_SIZE = 200_000_000L

        fun parse(json: String): Release = try {
            val o = JSONObject(json)
            val assets = o.getJSONArray("assets")
            (0 until assets.length()).map(assets::getJSONObject).firstNotNullOfOrNull { asset ->
                val code = FILE.matchEntire(asset.getString("name"))?.groupValues?.get(1)?.toInt() ?: return@firstNotNullOfOrNull null
                Release(
                    code, o.getString("tag_name").removePrefix("v"), o.optString("body").trim(), asset.getString("url"),
                    asset.getLong("size"), asset.optString("digest").removePrefix("sha256:").lowercase(),
                )
            }?.takeIf {
                it.url.startsWith("$API/releases/assets/") && it.size in 1..MAX_SIZE && it.sha256.matches(Regex("[0-9a-f]{64}"))
            } ?: throw UpdateException(tr("Die Veröffentlichung enthält keine passende App-Datei.", "The release contains no matching app file."))
        } catch (e: JSONException) {
            throw UpdateException(tr("GitHub antwortet unerwartet.", "GitHub sends an unexpected answer."))
        }
    }
}
