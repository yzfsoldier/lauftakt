package de.lauftakt.sync

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import javax.net.ssl.SSLException

/** Die Meldung ist für den Nutzer bestimmt. */
class ServerException(message: String, val problem: Problem) : IOException(message) {
    enum class Problem {
        /** Vorübergehend, ein späterer Versuch kann klappen. */ UNREACHABLE,
        /** Der Schlüssel gilt nicht mehr. */ LOGGED_OUT,
        /** Nur diese eine Aufzeichnung ist das Problem. */ REJECTED,
        /** Adresse, Version oder Einrichtung passen nicht. */ UNSUITABLE,
    }
}

/** Ein Lauf auf dem Server; [hash] ist die SHA-256-Prüfsumme seiner CSV-Datei. */
data class RemoteRun(val hash: String?, /** JSON von RunRating */ val rating: String?, /** Letzte Änderung der Bewertung, 0 bei unbekannt. */ val ratingAt: Long = 0)

class RemoteState(
    val user: String, val runs: Map<Long, RemoteRun>,
    /** Dort gelöschte Läufe; null bei Servern vor 0.5, die nur annehmen. */ val deleted: Set<Long>?,
)

/** Spricht mit dem eigenen Lauftakt-Server. Blockiert. [token] fehlt vor der Anmeldung. Offen nur für Tests. */
open class ServerClient(private val address: String, private val token: String? = null) {
    enum class Uploaded { ADDED, KNOWN, /** Liegt dort im Papierkorb oder ist endgültig gelöscht. */ DELETED }

    private class Answer(val status: Int, val bytes: ByteArray) {
        val body get() = bytes.decodeToString()
        val error get() = try { JSONObject(body).optString("error") } catch (e: JSONException) { "" }
    }

    /** Prüft vor der Anmeldung, ob dort ein passender Server antwortet. */
    open fun check() {
        val status = parse(call("GET", "/api/status"))
        // Vor Server 0.4 fehlt die Angabe.
        val protocol = status.optInt("app")
        if (!status.has("setupNeeded")) throw unsuitable(WRONG_ADDRESS)
        if (protocol < PROTOCOL) throw unsuitable("Der Server ist zu alt für diese App. Bitte aktualisiere ihn.")
        if (protocol > PROTOCOL) throw unsuitable("Die App ist zu alt für diesen Server. Bitte aktualisiere sie.")
        if (status.getBoolean("setupNeeded")) throw unsuitable("Der Server ist noch nicht eingerichtet. Lege dort zuerst ein Konto an.")
    }

    /** Tauscht den Code aus dem Browser gegen Schlüssel und Namen des Nutzers. */
    open fun login(code: String, verifier: String): Pair<String, String> {
        val answer = parse(call("POST", "/api/app/token", JSONObject().put("code", code).put("verifier", verifier).toString().toByteArray()))
        return answer.optString("token") to answer.optString("user")
    }

    open fun state(): RemoteState {
        val answer = parse(call("GET", "/api/sync"))
        try {
            val runs = answer.getJSONArray("runs")
            return RemoteState(answer.getString("user"), (0 until runs.length()).associate { i ->
                val run = runs.getJSONObject(i)
                run.getLong("id") to RemoteRun(run.text("hash"), run.text("rating"), run.optLong("ratingAt"))
            }, answer.optJSONArray("deleted")?.let { ids -> (0 until ids.length()).mapTo(mutableSetOf(), ids::getLong) })
        } catch (e: JSONException) {
            throw unsuitable(WRONG_ADDRESS)
        }
    }

    /** [restore] holt einen dort gelöschten Lauf zurück. */
    open fun upload(csv: ByteArray, restore: Boolean = false): Uploaded =
        when (parse(call("POST", "/api/sync/runs${if (restore) "?restore=1" else ""}", csv, "text/csv")).optString("result")) {
            "added" -> Uploaded.ADDED
            "deleted" -> Uploaded.DELETED
            else -> Uploaded.KNOWN
        }

    /** Die CSV-Datei des Laufs. */
    open fun download(id: Long): ByteArray = call("GET", "/api/sync/runs/$id").bytes

    /** Legt den Lauf dort in den Papierkorb. */
    open fun delete(id: Long) {
        call("DELETE", "/api/sync/runs/$id")
    }

    /** [json] kommt aus RunRating.toJson; null entfernt die Bewertung. */
    open fun rate(id: Long, json: String?, changedAt: Long? = null) {
        val body = JSONObject().put("rating", json ?: JSONObject.NULL).putOpt("changedAt", changedAt)
        call("PUT", "/api/sync/runs/$id/rating", body.toString().toByteArray())
    }

    open fun logout() {
        call("POST", "/api/sync/logout", ByteArray(0))
    }

    private fun JSONObject.text(key: String) = if (isNull(key)) null else getString(key)

    private fun parse(answer: Answer) = try { JSONObject(answer.body) } catch (e: JSONException) { throw unsuitable(WRONG_ADDRESS) }

    private fun check(answer: Answer) {
        if (answer.status in 200..299) return
        val text = answer.error
        throw when (answer.status) {
            401 -> if (token != null && text.isNotEmpty()) ServerException("Der Server hat die App abgemeldet. Bitte melde dich neu an.", ServerException.Problem.LOGGED_OUT)
            else unsuitable(LOGIN_IN_FRONT)
            in 300..399 -> unsuitable(LOGIN_IN_FRONT)
            413 -> ServerException("Der Lauf ist zu groß. Vielleicht begrenzt dein Reverse Proxy die Größe von Uploads.", ServerException.Problem.REJECTED)
            // Ohne eigene Meldung stammt die Antwort nicht von Lauftakt.
            404, 422 -> if (text.isNotEmpty()) ServerException(text, ServerException.Problem.REJECTED) else unsuitable(WRONG_ADDRESS)
            403 -> unsuitable(text.ifEmpty { LOGIN_IN_FRONT })
            else -> ServerException(text.ifEmpty { "Der Server meldet Fehler ${answer.status}." }, ServerException.Problem.UNREACHABLE)
        }
    }

    private fun call(method: String, path: String, body: ByteArray? = null, type: String = "application/json"): Answer {
        val connection = URL(address + path).openConnection() as HttpURLConnection
        val answer = try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.useCaches = false
            // Der Schlüssel darf nicht an eine andere Adresse weitergereicht werden.
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", type)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            Answer(status, stream?.use { it.readBytes() } ?: ByteArray(0))
        } catch (e: SocketTimeoutException) {
            throw ServerException("Der Server antwortet nicht rechtzeitig.", ServerException.Problem.UNREACHABLE)
        } catch (e: SSLException) {
            throw ServerException("Keine sichere Verbindung zum Server. Prüfe sein HTTPS-Zertifikat.", ServerException.Problem.UNREACHABLE)
        } catch (e: IOException) {
            throw ServerException("Der Server ist gerade nicht erreichbar.", ServerException.Problem.UNREACHABLE)
        } finally {
            connection.disconnect()
        }
        check(answer)
        return answer
    }

    companion object {
        /** Gleich APP_PROTOCOL im Server. */
        const val PROTOCOL = 1
        private const val WRONG_ADDRESS = "Unter dieser Adresse antwortet kein Lauftakt-Server."
        private const val LOGIN_IN_FRONT =
            "Vor dem Server verlangt etwas anderes eine Anmeldung, vermutlich der Reverse Proxy. Für die App muss er /api direkt durchlassen."

        private fun unsuitable(text: String) = ServerException(text, ServerException.Problem.UNSUITABLE)

        /** Vervollständigt die Eingabe; null heißt ungültig. Nur HTTPS, sonst ließen sich Schlüssel und Läufe mitlesen. */
        fun normalizeAddress(input: String): String? {
            val text = input.trim()
            val uri = try { URI(if ("://" in text) text else "https://$text") } catch (e: URISyntaxException) { return null }
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.host == null || uri.userInfo != null) return null
            // Aus dem Browser kopiert hängt oft noch eine Seite daran.
            return "https://${uri.authority.lowercase()}"
        }
    }
}
