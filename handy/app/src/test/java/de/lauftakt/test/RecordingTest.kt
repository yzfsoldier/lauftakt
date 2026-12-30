package de.lauftakt.test

import android.Manifest
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import de.lauftakt.test.history.RunRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RecordingTest {
    @Test fun serviceRecordsIntoAppStorage() {
        val context = RuntimeEnvironment.getApplication()
        val service = Robolectric.buildService(
            WatchService::class.java, Intent(context, WatchService::class.java).setAction(WatchService.ACTION_START),
        ).create().startCommand(0, 1)
        assertTrue(WatchService.running)
        val name = WatchService.recording
        WatchService.stopByUser()
        assertEquals("", WatchService.recording)
        val file = RunRepository.directory(context).resolve(name)
        assertEquals(RunParserTest.HEADER, file.readText().trim())
        service.destroy()
    }

    private val main get() = shadowOf(Looper.getMainLooper())

    /** Startet eine Aufzeichnung und beendet sie so, als wäre der Lauf auf der Uhr gespeichert worden. */
    private fun finishedRun(autoStart: Boolean, fetch: Boolean): ServiceController<WatchService> {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        Settings(context).run {
            setAutoStart(autoStart)
            setWatchFetch(fetch, 1000)
        }
        val service = Robolectric.buildService(
            WatchService::class.java, Intent(context, WatchService::class.java).setAction(WatchService.ACTION_START),
        ).create().startCommand(0, 1)
        val now = SystemClock.elapsedRealtime()
        WatchService.run.onSample(now, 3)
        WatchService.run.onSample(now + 1000, 0)
        assertTrue(WatchService.run.ended())
        main.idleFor(Duration.ofSeconds(8))
        assertFalse(WatchService.running)
        return service
    }

    private fun ServiceController<WatchService>.stopped() = shadowOf(get()).isStoppedBySelf

    @Test fun fetchIsRetriedAndThenServiceStops() {
        val service = finishedRun(autoStart = false, fetch = true)
        assertFalse("Wartet noch auf den Abruf", service.stopped())
        main.idleFor(Duration.ofSeconds(20))
        assertEquals("Bluetooth ist ausgeschaltet.", WatchFetcher.status)
        assertFalse(service.stopped())
        main.idleFor(Duration.ofMinutes(5))
        assertFalse(service.stopped())
        main.idleFor(Duration.ofMinutes(20))
        assertTrue(service.stopped())
        service.destroy()
    }

    @Test fun fetchWaitsWhileDataFieldIsSending() {
        val service = finishedRun(autoStart = true, fetch = true)
        val send = WatchService::class.java.getDeclaredMethod("onMessage", List::class.java, Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val before = WatchFetcher.status
        repeat(60) { i ->
            send.invoke(service.get(), listOf(3, i + 1, i * 1000, 0, 0, 0, 0, 0, 0, 0, 80), SystemClock.elapsedRealtime())
            main.idleFor(Duration.ofSeconds(1))
        }
        assertTrue(WatchService.receiving())
        assertFalse(WatchService.running)
        val shown = StateReader(service.get(), Settings(service.get())).read()
        assertTrue(shown.receiving)
        assertEquals("Werte ohne Lauf sichtbar", "80/min", shown.diagnostics.toMap()["Puls"])
        assertEquals("60", shown.diagnostics.toMap()["Empfangen"])
        assertEquals("Nichts aufgezeichnet", "", WatchService.recording)
        assertEquals("Noch kein Versuch", before, WatchFetcher.status)
        main.idleFor(Duration.ofMinutes(3))
        assertFalse(WatchService.receiving())
        assertEquals("Bluetooth ist ausgeschaltet.", WatchFetcher.status)
        service.destroy()
    }

    @Test fun standbyContinuesAfterFetch() {
        val service = finishedRun(autoStart = true, fetch = true)
        main.idleFor(Duration.ofMinutes(30))
        assertFalse(service.stopped())
        service.destroy()
    }

    @Test fun newRunEndsPlannedFetch() {
        val service = finishedRun(autoStart = false, fetch = true)
        service.startCommand(0, 2)
        assertTrue(WatchService.running)
        main.idleFor(Duration.ofMinutes(30))
        assertTrue(WatchService.running)
        assertFalse(service.stopped())
        service.destroy()
    }

    @Test fun directModeStartsWithoutGarminConnect() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        Settings(context).setLiveDirect(true)
        val service = Robolectric.buildService(
            WatchService::class.java, Intent(context, WatchService::class.java).setAction(WatchService.ACTION_START),
        ).create().startCommand(0, 1)
        main.idleFor(Duration.ofMinutes(5))
        assertTrue(WatchService.running)
        assertEquals("Bluetooth ist ausgeschaltet", WatchService.status.lines().first())
        assertEquals("", WatchService.directProblem)
        Settings(context).setLiveDirect(false)
        WatchService.applyConnection()
        assertTrue(WatchService.status, "Garmin Connect" in WatchService.status)
        assertTrue(WatchService.running)
        service.destroy()
    }

    @Test fun missingPermissionFallsBackToGarminConnect() {
        val context = RuntimeEnvironment.getApplication()
        Settings(context).setLiveDirect(true)
        val service = Robolectric.buildService(
            WatchService::class.java, Intent(context, WatchService::class.java).setAction(WatchService.ACTION_START),
        ).create().startCommand(0, 1)
        main.idleFor(Duration.ofSeconds(2))
        assertEquals("Es fehlt die Erlaubnis „Geräte in der Nähe“", WatchService.directProblem)
        assertTrue(WatchService.status, "Garmin Connect" in WatchService.status)
        service.destroy()
    }

    @Test fun withoutFetchServiceStopsAtOnce() {
        val service = finishedRun(autoStart = false, fetch = false)
        assertTrue(service.stopped())
        service.destroy()
    }
}
