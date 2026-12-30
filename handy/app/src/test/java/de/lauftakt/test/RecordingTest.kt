package de.lauftakt.test

import android.content.Intent
import de.lauftakt.test.history.RunRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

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
}
