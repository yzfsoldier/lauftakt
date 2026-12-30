package de.lauftakt.test

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class StateReaderTest {
    @After fun reset() { WatchService.latest = null }

    @Test fun measurementsListEveryLiveValue() {
        WatchService.latest = WatchSample.parse(
            listOf(3, 7, 5000, 2778, 167, 1200, 3, 140, 0, 2, 152, 431_000, 385, 34, 30, 52_520_008, 13_404_954, 4, 410, 250, 31),
        )
        val context = RuntimeEnvironment.getApplication()
        val shown = StateReader(context, Settings(context)).read().diagnostics.toMap()
        val expected = mapOf(
            "Puls" to "152/min", "Schrittlänge" to "1,00 m", "GPS-Empfang" to "4 von 4", "Position" to "vorhanden",
            "Höhe" to "39 m", "Anstieg / Abstieg" to "34 / 30 m", "Kalorien" to "410 kcal",
            "Leistung" to "250 W", "Training Effect" to "3,1",
        )
        assertEquals(expected, shown.filterKeys { it in expected })
    }
}
