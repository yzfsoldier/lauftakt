package de.lauftakt.test

import android.app.Notification
import android.app.NotificationManager
import android.os.Looper
import de.lauftakt.test.history.RunParser
import de.lauftakt.test.report.ReportRunner
import de.lauftakt.test.report.ReportService
import de.lauftakt.test.ui.emphasized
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

/** Prüft Ablage, Dienst und Benachrichtigungen der KI-Berichte. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ReportRunnerTest {
    private val app = RuntimeEnvironment.getApplication()
    @get:Rule val folder = TemporaryFolder()
    private val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
    private val server = FakeReportServer()

    @After fun close() = server.close()

    @Test fun reportIsStoredAndDeletedWithRun() {
        ReportRunner.start(app, folder.root, run, null, "", server.client(server.answer(FakeReportServer.GOOD)))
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
        ReportRunner.start(app, folder.root, run, null, "", server.client(401 to ""))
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

    @Test fun keyIsKeptOnlyForSameServer() {
        val settings = Settings(RuntimeEnvironment.getApplication())
        settings.saveReport("https://a.example/v1", "eins", "")
        settings.saveReport("https://a.example/v1", "", "Ziel")
        assertEquals("eins", settings.reportKey())
        settings.saveReport("https://b.example/v1", "", "Ziel")
        assertEquals("", settings.reportKey())
    }

    @Test fun markedWordsBecomeBold() {
        val text = emphasized("Mit **5:50** und **offen")
        assertEquals("Mit 5:50 und offen", text.text)
        assertEquals(4 to 8, text.spanStyles.single().let { it.start to it.end })
    }
}
