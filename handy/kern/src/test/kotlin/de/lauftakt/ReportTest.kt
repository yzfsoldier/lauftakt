package de.lauftakt

import de.lauftakt.history.RunParser
import de.lauftakt.report.ReportException
import de.lauftakt.report.ReportRequest
import de.lauftakt.report.RunReport
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class ReportTest {
    private val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!

    private val server = FakeReportServer()

    @After fun close() = server.close()

    @Test fun dataHoldsSensorsButNoPosition() {
        val data = ReportRequest.data(ZoneId.systemDefault(), run, run, "Ruhig laufen")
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
        val rows = listOf(RunSamples.HEADER) + (0..100).map { RunSamples.row(it, 3.0, it * 3) } +
            (101..130).map { RunSamples.row(it, 0.0, 300, state = 1) } +
            RunSamples.row(131, 3.0, 303).replace(",1,,150", ",1,FASTER,150") +
            (132..231).map { RunSamples.row(it, 3.0, 303 + (it - 131) * 3) }
        val o = JSONObject(ReportRequest.data(ZoneId.systemDefault(), RunParser.parse(rows.asSequence())!!, null, ""))
        assertEquals("1, zusammen 30 s", o.getJSONObject("aktueller_lauf").getString("pausen"))
        assertTrue(o.getJSONArray("verlauf").getString(3).endsWith(";schneller"))
    }

    @Test fun runsWithoutTargetOrSensorsWork() {
        val plain = RunParser.parse(RunSamples.file(1500, RunSamples.START).replace(",3030,", ",,").lineSequence())!!
        val o = JSONObject(ReportRequest.data(ZoneId.systemDefault(), plain, null, ""))
        assertFalse(o.getJSONObject("aktueller_lauf").has("zieltempo"))
        assertEquals(0, o.getJSONArray("fruehere_laeufe").length())
        assertEquals("Kilometer 1: 5:33 min/km, Puls 150", o.getJSONObject("aktueller_lauf").getJSONArray("kilometer").getString(0))
    }

    @Test fun badFormatIsRetriedOnce() {
        val report = server.client(server.answer("""{"fazit":"x","punkte":[{"titel":"a","text":"b"}],"vorschlaege":[{"vlag":"y"}]}"""), server.answer(FakeReportServer.GOOD)).create(ReportRequest.data(ZoneId.systemDefault(), run, null, ""))
        assertEquals("test-modell", report.model)
        assertEquals(listOf("99987"), report.unknownNumbers)
        assertEquals(3, server.requests.size)
        assertTrue(server.requests.all { "Authorization: Bearer geheim" in it })
        val sent = JSONObject(server.requests[1].substringAfter("\r\n\r\n"))
        assertEquals("medium", sent.getString("reasoning_effort"))
        assertEquals("json_schema", sent.getJSONObject("response_format").getString("type"))
    }

    @Test fun failuresAreExplained() {
        val failed = 502 to """{"error":{"code":"structured_output_failed"}}"""
        val client = server.client(failed, failed, 504 to "", 401 to "", 302 to "")
        fun message() = assertThrows(ReportException::class.java) { client.create("{}") }.message!!
        assertTrue(message().contains("zweimal"))
        assertTrue(message().contains("Zeitlimit"))
        assertTrue(message().contains("API-Schlüssel"))
        assertTrue(message().contains("kein passender Server"))
        server.close()
        assertTrue(message().contains("nicht erreichbar"))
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

    @Test fun answerNumbersIgnoreDatesAndThousands() {
        val r = RunReport.fromAnswer("""{"fazit":"Gut.","punkte":[{"titel":"Ende","text":"Am 28.12. ab 4.500 m 5:40."}],"vorschlaege":[]}""", "m", "4500;5:40")!!
        assertEquals(emptyList<String>(), r.unknownNumbers)
    }

    private fun header(request: String, name: String) = Regex("(?im)^$name: (.+?)\\r?$").find(request)?.groupValues?.get(1)

    @Test fun sessionStaysTheSameWithinAReport() {
        val client = server.client(server.answer("unbrauchbar"), server.answer(FakeReportServer.GOOD), server.answer(FakeReportServer.GOOD), session = true, agent = "Lauftakt/1")
        client.create("{}"); client.create("{}")
        val ids = server.requests.map { header(it, "CommandCode-Session-Id")!! }
        assertEquals(5, ids.size)
        assertEquals(1, ids.take(3).toSet().size)
        assertEquals(1, ids.drop(3).toSet().size)
        assertEquals(2, ids.toSet().size)
        assertTrue(server.requests.all { header(it, "User-Agent") == "Lauftakt/1" })
    }

    @Test fun nothingExtraUnlessWanted() {
        assertEquals("test-modell", server.client(server.answer(FakeReportServer.GOOD)).create("{}").model)
        assertTrue(server.requests.none { header(it, "CommandCode-Session-Id") != null || header(it, "x-cmd-zdr") != null })
    }

    @Test fun chosenModelIsAskedDirectly() {
        assertEquals("anbieter/Modell", server.client(server.answer(FakeReportServer.GOOD), model = "anbieter/Modell", zeroRetention = true).create("{}").model)
        val request = server.requests.single()
        assertEquals("1", header(request, "x-cmd-zdr"))
        assertEquals("anbieter/Modell", org.json.JSONObject(request.substringAfter("\r\n\r\n")).getString("model"))
    }

    @Test fun formatIsDescribedWhenTheSchemaIsNotKnown() {
        val fenced = server.answer("Hier ist der Bericht:\n```json\n${FakeReportServer.GOOD}\n```")
        for (first in listOf(400 to """{"error":{"message":"response_format not supported"}}""", 422 to "", server.answer("Guter Lauf!"), server.answer(""))) FakeReportServer().use {
            assertEquals("Guter Lauf.", it.client(first, fenced, model = "m").create("{}").summary)
            val (strict, loose) = it.requests.map { request -> JSONObject(request.substringAfter("\r\n\r\n")) }
            assertTrue(strict.has("response_format") && !loose.has("response_format"))
            assertTrue("\"vorschlaege\"" in loose.getJSONArray("messages").getJSONObject(1).getString("content"))
            assertEquals(16_000, loose.getInt("max_tokens"))
        }
    }

    @Test fun providerMayExplainARefusal() {
        for ((status, body) in listOf(403 to """{"error":{"message":"Subscription required."}}""", 429 to """{"error":"Subscription required."}""", 400 to """{"error":{"message":"Subscription required."}}""")) FakeReportServer().use {
            val message = org.junit.Assert.assertThrows(de.lauftakt.report.ReportException::class.java) { it.client(status to body, status to body).create("{}") }.message!!
            assertTrue(message, message.endsWith("Meldung: Subscription required."))
        }
    }
}
