package de.lauftakt

import de.lauftakt.report.ReportClient
import org.json.JSONObject
import kotlin.concurrent.thread
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/** Kleiner lokaler Server, der ein Sprachmodell vorgibt. */
class FakeReportServer : Closeable {
    private val socket = ServerSocket(0, 10, InetAddress.getLoopbackAddress())
    val requests = CopyOnWriteArrayList<String>()

    override fun close() = socket.close()

    /** Beantwortet /models und danach der Reihe nach die Berichtsanfragen. */
    fun client(
        vararg answers: Pair<Int, String>, model: String? = null,
        session: Boolean = false, zeroRetention: Boolean = false, agent: String? = null,
    ): ReportClient {
        val left = ArrayDeque(answers.toList())
        thread(isDaemon = true) {
            while (true) {
                val connection = try { socket.accept() } catch (e: java.io.IOException) { break }
                connection.use {
                    val input = it.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
                    val length = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                    val body = ByteArray(length).also { b -> java.io.DataInputStream(input).readFully(b) }
                    requests += "$head${String(body)}"
                    val (status, text) = if (head.startsWith("GET /v1/models")) 200 to """{"data":[{"id":"test-modell"}]}""" else left.removeFirst()
                    val bytes = text.toByteArray()
                    it.getOutputStream().write("HTTP/1.1 $status X\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray() + bytes)
                }
            }
        }
        return ReportClient("http://127.0.0.1:${socket.localPort}/v1", "geheim", model, session, zeroRetention, agent)
    }

    fun answer(content: String) =
        200 to JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", content)))).toString()

    companion object {
        const val GOOD = """{"fazit":"Guter Lauf.","punkte":[{"titel":"Strecke","text":"Du liefst 1,80 km, 99987 Punkte."}],"vorschlaege":[{"vorschlag":"Weiter so","begruendung":"5:33 min/km"}]}"""
    }
}
