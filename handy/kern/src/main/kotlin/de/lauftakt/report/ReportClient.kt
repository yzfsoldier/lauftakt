package de.lauftakt.report

import de.lauftakt.tr
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.SSLException

/** Die Meldung ist für den Nutzer bestimmt. */
class ReportException(message: String) : Exception(message)

/** Spricht mit einem OpenAI-kompatiblen Server wie Strata. Blockiert bis zu mehrere Minuten. */
class ReportClient(private val server: String, private val key: String) {
    private class Answer(val status: Int, val body: String)

    /** [data] kommt aus [ReportRequest.data]. */
    fun create(data: String): RunReport {
        val model = model()
        val request = ReportRequest.build(model, data)
        // Auch mit Schema gelingt das Format nicht immer, ein zweiter Versuch hilft meist.
        repeat(ATTEMPTS) {
            val answer = call("/chat/completions", request, 600_000)
            if (answer.status == 502 && "structured_output_failed" in answer.body) return@repeat
            check(answer)
            RunReport.fromAnswer(content(answer.body), model, data)?.let { return it }
        }
        throw ReportException(tr("Das Modell hat zweimal keine brauchbare Antwort geliefert. Versuche es noch einmal.", "The model gave no usable answer twice. Please try again."))
    }

    private fun model(): String {
        val answer = call("/models", null, 60_000)
        check(answer)
        return try {
            JSONObject(answer.body).getJSONArray("data").getJSONObject(0).getString("id")
        } catch (e: JSONException) {
            throw ReportException(WRONG_ADDRESS)
        }
    }

    private fun content(body: String): String = try {
        JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
    } catch (e: JSONException) {
        throw ReportException(WRONG_ADDRESS)
    }

    private fun check(answer: Answer) {
        if (answer.status == 200) return
        throw ReportException(
            when (answer.status) {
                401, 403 -> tr("Das Sprachmodell lehnt den Zugriff ab. Der API-Schlüssel auf dem Server (LAUFTAKT_AI_KEY) stimmt nicht.", "The language model refuses access. The API key on the server (LAUFTAKT_AI_KEY) is wrong.")
                in 300..399, 404, 405 -> WRONG_ADDRESS
                408, 504, 524 -> tr("Der Reverse Proxy hat die Anfrage abgebrochen, bevor der Bericht fertig war. ", "The reverse proxy cut off the request before the report was finished. ") +
                    tr("Erhöhe dort das Zeitlimit auf 10 Minuten.", "Raise its timeout to 10 minutes.")
                502 -> tr("Der Reverse Proxy erreicht das Sprachmodell nicht (Fehler 502).", "The reverse proxy cannot reach the language model (error 502).")
                503 -> tr("Das Sprachmodell ist gerade nicht verfügbar. Versuche es später noch einmal.", "The language model is not available right now. Please try again later.")
                else -> tr("Das Sprachmodell meldet Fehler ${answer.status}.", "The language model reports error ${answer.status}.")
            },
        )
    }

    private fun call(path: String, body: String?, timeoutMs: Int): Answer {
        val connection = URL(server + path).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = timeoutMs
            // Der Schlüssel darf nicht an eine andere Adresse weitergereicht werden.
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            if (key.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $key")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            return Answer(status, stream?.use(::read) ?: "")
        } catch (e: SocketTimeoutException) {
            throw ReportException(tr("Das Sprachmodell antwortet nicht rechtzeitig.", "The language model does not answer in time."))
        } catch (e: SSLException) {
            throw ReportException(tr("Keine sichere Verbindung zum Sprachmodell. Prüfe das HTTPS-Zertifikat.", "No secure connection to the language model. Check its HTTPS certificate."))
        } catch (e: IOException) {
            throw ReportException(tr("Das Sprachmodell ist nicht erreichbar oder die Verbindung brach ab.", "The language model cannot be reached, or the connection broke off."))
        } finally {
            connection.disconnect()
        }
    }

    private fun read(stream: InputStream): String {
        val bytes = stream.readNBytesCompat(MAX_BYTES + 1)
        if (bytes.size > MAX_BYTES) throw ReportException(WRONG_ADDRESS)
        return String(bytes)
    }

    /** InputStream.readNBytes gibt es erst ab Android 13. */
    private fun InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        private const val ATTEMPTS = 2
        private const val MAX_BYTES = 1_000_000
        private val WRONG_ADDRESS get() =
            tr("Unter der Adresse des Sprachmodells antwortet kein passender Server. Prüfe LAUFTAKT_AI_URL.", "No suitable server answers at the address of the language model. Check LAUFTAKT_AI_URL.")
    }
}
