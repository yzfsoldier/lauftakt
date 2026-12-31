package de.lauftakt

import android.app.Notification
import android.app.NotificationManager
import android.os.Looper
import de.lauftakt.history.RunParser
import de.lauftakt.report.ReportClient
import de.lauftakt.report.ReportRequest
import de.lauftakt.report.ReportRunner
import de.lauftakt.report.ReportService
import de.lauftakt.ui.emphasized
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
import java.time.ZoneId

/** Prüft Ablage, Dienst und Benachrichtigungen der KI-Berichte. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ReportRunnerTest {
    private val app = RuntimeEnvironment.getApplication()
    @get:Rule val folder = TemporaryFolder()
    private val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
    private val server = FakeReportServer()

    @After fun close() = server.close()

    private fun start(client: ReportClient) =
        ReportRunner.start(app, folder.root, run.id) { client.create(ReportRequest.data(ZoneId.of("UTC"), run, null, "")) to 60_000 }

    @Test fun reportIsStoredAndDeletedWithRun() {
        start(server.client(server.answer(FakeReportServer.GOOD)))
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
        start(server.client(401 to ""))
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

    /** Adresse und Schlüssel gehören seit App 0.36 nur noch auf den Server. */
    @Test fun oldKeysAreRemoved() {
        val prefs = app.getSharedPreferences("einstellungen", 0)
        prefs.edit().putString("bericht_server", "https://a.example/v1").putString("bericht_schluessel", "eins").putString("ziel", "Durchhalten").commit()
        assertEquals("Durchhalten", Settings(app).goal())
        assertEquals(setOf("ziel"), prefs.all.keys)
    }

    @Test fun markedWordsBecomeBold() {
        val text = emphasized("Mit **5:50** und **offen")
        assertEquals("Mit 5:50 und offen", text.text)
        assertEquals(4 to 8, text.spanStyles.single().let { it.start to it.end })
    }
}
