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

    @Test fun withoutFetchServiceStopsAtOnce() {
        val service = finishedRun(autoStart = false, fetch = false)
        assertTrue(service.stopped())
        service.destroy()
    }
}
