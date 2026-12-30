package de.lauftakt.test

import android.app.Notification
import android.app.NotificationManager
import android.os.Looper
import de.lauftakt.test.history.RunParser
import de.lauftakt.test.report.ReportClient
import de.lauftakt.test.report.ReportException
import de.lauftakt.test.report.ReportRequest
import de.lauftakt.test.report.ReportRunner
import de.lauftakt.test.report.ReportService
import de.lauftakt.test.report.RunReport
import de.lauftakt.test.ui.emphasized
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Prüft Anfrage, Antwort und Fehlerfälle gegen einen kleinen lokalen Server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ReportTest {
    private val app = RuntimeEnvironment.getApplication()
    @get:Rule val folder = TemporaryFolder()
    private val socket = ServerSocket(0, 10, InetAddress.getLoopbackAddress())
    private val requests = CopyOnWriteArrayList<String>()
    private val run = RunParser.parse(RunParserTest.sensorRun().lineSequence())!!
    private val good = """{"fazit":"Guter Lauf.","punkte":[{"titel":"Strecke","text":"Du liefst 1,80 km, 99987 Punkte."}],"vorschlaege":[{"vorschlag":"Weiter so","begruendung":"5:33 min/km"}]}"""

    @After fun close() = socket.close()

    /** Beantwortet /models und danach der Reihe nach die Berichtsanfragen. */
    private fun client(vararg answers: Pair<Int, String>): ReportClient {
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
        return ReportClient("http://127.0.0.1:${socket.localPort}/v1", "geheim")
    }

    private fun answer(content: String) =
        200 to JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", content)))).toString()

    @Test fun dataHoldsSensorsButNoPosition() {
        val data = ReportRequest.data(run, run, "Ruhig laufen")
        val o = JSONObject(data)
        assertEquals("Ruhig laufen", o.getString("ziel_des_laeufers"))
        val current = o.getJSONObject("aktueller_lauf")
        assertTrue(current.getJSONArray("kilometer").getString(0).contains(Regex(", Puls 1[34]\\d$")))
        assertTrue(current.getString("hoehe").matches(Regex("zwischen 5\\d und 80 m")))
        assertEquals("bis_meter;tempo_min_pro_km;schritte_pro_min;takt_pro_min;puls_pro_min;hoehe_m;ansage", o.getJSONArray("verlauf").getString(0))
        assertEquals(19, o.getJSONArray("verlauf").length())
        assertEquals("60 m", o.getJSONObject("aktueller_lauf").getString("anstieg"))
        assertFalse(data.contains("52.5") || data.contains("52,5") || data.contains("13.4") || data.contains("latitude"))
    }

    @Test fun pausesAndCuesAreReported() {
        val rows = listOf(RunParserTest.HEADER) + (0..100).map { RunParserTest.row(it, 3.0, it * 3) } +
            (101..130).map { RunParserTest.row(it, 0.0, 300, state = 1) } +
            RunParserTest.row(131, 3.0, 303).replace(",1,,150", ",1,FASTER,150") +
            (132..231).map { RunParserTest.row(it, 3.0, 303 + (it - 131) * 3) }
        val o = JSONObject(ReportRequest.data(RunParser.parse(rows.asSequence())!!, null, ""))
        assertEquals("1, zusammen 30 s", o.getJSONObject("aktueller_lauf").getString("pausen"))
        assertTrue(o.getJSONArray("verlauf").getString(3).endsWith(";schneller"))
    }

    @Test fun runsWithoutTargetOrSensorsWork() {
        val plain = RunParser.parse(RunParserTest.file(1500, RunParserTest.START).replace(",3030,", ",,").lineSequence())!!
        val o = JSONObject(ReportRequest.data(plain, null, ""))
        assertFalse(o.getJSONObject("aktueller_lauf").has("zieltempo"))
        assertEquals(0, o.getJSONArray("fruehere_laeufe").length())
        assertEquals("Kilometer 1: 5:33 min/km, Puls 150", o.getJSONObject("aktueller_lauf").getJSONArray("kilometer").getString(0))
    }

    @Test fun badFormatIsRetriedOnce() {
        val report = client(answer("""{"fazit":"x","punkte":[{"titel":"a","text":"b"}],"vorschlaege":[{"vlag":"y"}]}"""), answer(good)).create(ReportRequest.data(run, null, ""))
        assertEquals("test-modell", report.model)
        assertEquals(listOf("99987"), report.unknownNumbers)
        assertEquals(3, requests.size)
        assertTrue(requests.all { "Authorization: Bearer geheim" in it })
        val sent = JSONObject(requests[1].substringAfter("\r\n\r\n"))
        assertEquals("medium", sent.getString("reasoning_effort"))
        assertEquals("json_schema", sent.getJSONObject("response_format").getString("type"))
    }

    @Test fun connectionTestAlsoChecksAccessToModel() {
        val client = client(answer("OK"), 401 to "")
        assertEquals("test-modell", client.test())
        // Die Modellliste klappt hier auch ohne gültigen Schlüssel.
        assertTrue(assertThrows(ReportException::class.java) { client.test() }.message!!.contains("API-Schlüssel"))
    }

    @Test fun failuresAreExplained() {
        val failed = 502 to """{"error":{"code":"structured_output_failed"}}"""
        val client = client(failed, failed, 504 to "", 401 to "", 302 to "")
        fun message() = assertThrows(ReportException::class.java) { client.create("{}") }.message!!
        assertTrue(message().contains("zweimal"))
        assertTrue(message().contains("Zeitlimit"))
        assertTrue(message().contains("API-Schlüssel"))
        assertTrue(message().contains("kein passender Server"))
        socket.close()
        assertTrue(message().contains("nicht erreichbar"))
    }

    @Test fun reportIsStoredAndDeletedWithRun() {
        ReportRunner.start(app, folder.root, run, null, "", client(answer(good)))
        assertEquals(ReportRunner.Job(run.id, null), ReportRunner.job)
        assertEquals(ReportService::class.java.name, shadowOf(app).nextStartedService.component!!.className)
        val service = Robolectric.buildService(ReportService::class.java).create().startCommand(0, 1)
        val notification = awaitResult()
        assertNull(ReportRunner.job)
        assertEquals("Dein Laufbericht ist fertig", notification.extras.getString("android.title"))
        assertEquals(run.id, ReportService.runToOpen(shadowOf(notification.contentIntent).savedIntent))
        val end = System.currentTimeMillis() + 5_000
        while (!shadowOf(service.get()).isStoppedBySelf && System.currentTimeMillis() < end) {
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
        val stored = ReportRunner.reports.getValue(run.id)
        ReportRunner.load(folder.root)
        assertEquals(stored, ReportRunner.reports[run.id])
        ReportRunner.delete(app, folder.root, run.id)
        assertEquals(0, folder.root.list()!!.size)
        assertTrue(ReportRunner.reports.isEmpty())
    }

    @Test fun failureIsNotified() {
        ReportRunner.start(app, folder.root, run, null, "", client(401 to ""))
        val notification = awaitResult()
        assertEquals("Bericht nicht erstellt", notification.extras.getString("android.title"))
        assertTrue(ReportRunner.job!!.error!!.contains("API-Schlüssel"))
        ReportRunner.delete(app, folder.root, run.id)
        assertNull(ReportRunner.job)
        assertEquals(0, folder.root.list()!!.size)
    }

    @Test fun lateServiceStartStopsItself() {
        val service = Robolectric.buildService(ReportService::class.java).create().startCommand(0, 1)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
    }

    @Test fun interruptedReportIsExplainedAfterRestart() {
        folder.newFile("bericht.offen").writeText("${run.id}")
        ReportRunner.load(folder.root)
        assertEquals(run.id, ReportRunner.job!!.runId)
        assertTrue(ReportRunner.job!!.error!!.contains("beendet"))
        assertEquals(0, folder.root.list()!!.size)
        ReportRunner.delete(app, folder.root, run.id)
    }

    /** Wartet auf die Benachrichtigung zum Ergebnis. */
    private fun awaitResult(): Notification {
        val manager = app.getSystemService(NotificationManager::class.java)
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) {
            manager.activeNotifications.firstOrNull { it.tag == "${run.id}" }?.let { return it.notification }
            Thread.sleep(20)
        }
        throw AssertionError("Keine Benachrichtigung")
    }

    @Test fun addressIsCompletedAndMustBeHttps() {
        assertEquals("https://llm.example/v1", ReportClient.normalizeAddress(" llm.example/ "))
        assertEquals("https://llm.example:8443/api/v1", ReportClient.normalizeAddress("https://llm.example:8443/api/v1/"))
        assertEquals("", ReportClient.normalizeAddress("  "))
        for (bad in listOf("http://llm.example", "https://", "https://a:b@llm.example", "zwei worte", "ftp://x.example")) {
            assertNull(bad, ReportClient.normalizeAddress(bad))
        }
    }

    @Test fun keyIsKeptOnlyForSameServer() {
        val settings = Settings(RuntimeEnvironment.getApplication())
        settings.saveReport("https://a.example/v1", "eins", "")
        settings.saveReport("https://a.example/v1", "", "Ziel")
        assertEquals("eins", settings.reportKey())
        settings.saveReport("https://b.example/v1", "", "Ziel")
        assertEquals("", settings.reportKey())
    }

    @Test fun structuredAnswerIsReadAndStored() {
        val report = RunReport.fromAnswer(
            """{"fazit":"**Guter** Lauf.","punkte":[{"titel":"**Ende:**","text":"Mit **5:50** langsamer."}],"vorschlaege":[]}""", "m", "5:50",
        )!!
        assertEquals("Guter Lauf.", report.summary)
        assertEquals(RunReport.Point("Ende", "Mit **5:50** langsamer."), report.points.single())
        assertEquals(emptyList<String>(), report.unknownNumbers)
        assertEquals(report, RunReport.fromJson(report.toJson()))
        assertNull(RunReport.fromAnswer("""{"bericht":"Altes Format","vorschlaege":[]}""", "m", ""))
        assertNull(RunReport.fromAnswer("""{"fazit":"Gut.","punkte":[],"vorschlaege":[]}""", "m", ""))
    }

    @Test fun reportsFromOlderVersionStayReadable() {
        val old = RunReport.fromJson("""{"bericht":"Alter Text.","vorschlaege":[],"modell":"m","unbekannte_zahlen":["39"]}""")!!
        assertEquals(listOf(RunReport.Point("", "Alter Text.")), old.points)
        assertEquals(listOf("39"), old.unknownNumbers)
    }

    @Test fun markedWordsBecomeBold() {
        val text = emphasized("Mit **5:50** und **offen")
        assertEquals("Mit 5:50 und offen", text.text)
        assertEquals(4 to 8, text.spanStyles.single().let { it.start to it.end })
    }

    @Test fun answerNumbersIgnoreDatesAndThousands() {
        val r = RunReport.fromAnswer("""{"fazit":"Gut.","punkte":[{"titel":"Ende","text":"Am 28.12. ab 4.500 m 5:40."}],"vorschlaege":[]}""", "m", "4500;5:40")!!
        assertEquals(emptyList<String>(), r.unknownNumbers)
    }
}
