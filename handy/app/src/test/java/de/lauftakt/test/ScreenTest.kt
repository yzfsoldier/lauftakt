package de.lauftakt.test

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import de.lauftakt.test.history.RunParser
import de.lauftakt.test.history.RunRecord
import de.lauftakt.test.ui.AppActions
import de.lauftakt.test.ui.AppState
import de.lauftakt.test.ui.LauftaktApp
import de.lauftakt.test.ui.LauftaktTheme
import de.lauftakt.test.ui.Phase
import de.lauftakt.test.ui.RunState
import de.lauftakt.test.ui.SettingsState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Bedient die Bildschirme und legt Bilder davon unter build/screens ab. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi", application = android.app.Application::class)
class ScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val calls = mutableListOf<String>()
    private val actions = object : AppActions {
        override fun startOrStop() { calls += "startOrStop" }
        override fun toggleMute() { calls += "toggleMute" }
        override fun changePace(steps: Int) { calls += "pace $steps" }
        override fun changeCadence(steps: Int) { calls += "cadence $steps" }
        override fun setVolume(value: Int) { calls += "volume" }
        override fun setSpeech(on: Boolean) { calls += "speech $on" }
        override fun setAutoStart(on: Boolean) { calls += "autoStart $on" }
        override fun openBatterySettings() { calls += "battery" }
        override fun loadHistory() { calls += "history" }
        override fun importRuns() { calls += "import" }
        override fun exportRun(run: RunRecord) { calls += "export ${run.id}" }
        override fun exportAll() { calls += "exportAll" }
        override fun deleteRun(id: Long) { calls += "delete $id" }
    }
    private val idle = AppState(
        Phase.STANDBY, "Bereit, wartet auf Lauf mit Forerunner 570 (verbunden)", 330,
        settings = SettingsState(autoStart = true, batteryRestricted = true), version = "Test",
    )
    private val running = idle.copy(
        phase = Phase.RUNNING, status = "Empfange Daten",
        run = RunState(
            318, 330f / 318 - 1, 160, cadence = 165, heartRate = 152, distanceM = 4210,
            lastCue = "Etwas langsamer. Folge dem Takt.",
        ),
        diagnostics = listOf("Empfangen" to "1840", "Verloren" to "0"),
    )

    private fun show(state: AppState, dark: Boolean = true) =
        compose.setContent { LauftaktTheme(dark) { LauftaktApp(state, actions) } }

    private fun save(name: String) {
        compose.waitForIdle()
        compose.runOnUiThread {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File("build/screens").mkdirs()
            File("build/screens/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun idleScreenStartsAndChangesPace() {
        show(idle)
        save("bereit-dunkel")
        compose.onNodeWithText("5:30").assertIsDisplayed()
        compose.onNodeWithContentDescription("Zieltempo erhöhen").performClick()
        compose.onNodeWithContentDescription("Zieltempo verringern").performClick()
        compose.onNodeWithText("Jetzt starten").performClick()
        assertEquals(listOf("pace 1", "pace -1", "startOrStop"), calls)
    }

    @Test fun runningScreenShowsDeviationAndStops() {
        show(running)
        save("lauf-dunkel")
        compose.onNodeWithText("5:18").assertIsDisplayed()
        compose.onNodeWithText("12 s pro km zu schnell").assertIsDisplayed()
        compose.onNodeWithText("4,21").assertExists()
        compose.onNodeWithText("152").assertIsDisplayed()
        compose.onNodeWithText("Ton aus").performClick()
        compose.onNodeWithText("Stopp").performClick()
        assertEquals(listOf("toggleMute", "startOrStop"), calls)
    }

    @Test fun waitingForWatchShowsStatus() {
        show(idle.copy(phase = Phase.WAITING, status = "Keine Uhr in Garmin Connect gefunden", run = RunState(beat = 163, watchOutdated = true)))
        save("warten-dunkel")
        compose.onNodeWithText("Keine Uhr in Garmin Connect gefunden").assertIsDisplayed()
        compose.onNodeWithText("Für alle Messwerte braucht", substring = true).assertExists()
    }

    @Test fun onTargetInLightTheme() {
        show(running.copy(run = running.run!!.copy(paceSeconds = 334, deviation = 330f / 334 - 1)), dark = false)
        save("lauf-hell")
        compose.onNodeWithText("Tempo passt").assertIsDisplayed()
    }

    @Test fun settingsCanBeChanged() {
        show(running, dark = false)
        compose.onNodeWithText("Einstellungen").performClick()
        save("einstellungen-hell")
        compose.onNodeWithText("Mit dem Lauf starten").performClick()
        compose.onNodeWithText("App-Einstellungen öffnen").performClick()
        compose.onNodeWithText("Ansagen").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Schrittfrequenz erhöhen").performScrollTo().performClick()
        compose.onNodeWithText("Sichern").performScrollTo().performClick()
        compose.onNodeWithText("Importieren").performClick()
        save("einstellungen-unten")
        compose.onNodeWithText("Messwerte anzeigen").performScrollTo().performClick()
        compose.onNodeWithText("1840").performScrollTo().assertIsDisplayed()
        assertEquals(listOf("autoStart false", "battery", "speech false", "cadence 1", "exportAll", "import"), calls)
    }

    @Test fun historyOpensRunAndReturns() {
        // Drei Kilometer mit Ziel 5:30, der zweite schneller.
        val lines = sequenceOf(RunParserTest.HEADER) + RunParserTest.run(3000) { if (it in 1000..2000) 3.3 else 3.0 }
        val runs = listOf(RunParser.parse(lines)!!, RunParser.parse(RunParserTest.file(100, 1_000_000).lineSequence())!!)
        show(idle.copy(history = runs))
        compose.onNodeWithText("Verlauf").performClick()
        save("verlauf-dunkel")
        compose.onNodeWithText("1 Aufzeichnung unter 200 m ausgeblendet").assertIsDisplayed()
        compose.onNodeWithText("3,00 km").performClick()
        compose.onNodeWithContentDescription("Diagramm Tempo über 3,00 km").performScrollTo().performTouchInput { click(center) }
        compose.onNodeWithText("Bei 1,", substring = true).assertExists()
        save("lauf-details-dunkel")
        compose.onNodeWithContentDescription("Diagramm Puls über 3,00 km").performScrollTo().performTouchInput { click(center) }
        compose.onNodeWithText("150 Schläge/min", substring = true).assertExists()
        save("lauf-details-puls")
        compose.onNodeWithText("5:03 min/km").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Zurück zum Verlauf").performScrollTo().performClick()
        compose.onNodeWithText("3,00 km").assertIsDisplayed()
        assertEquals(listOf("history"), calls)
    }

    @Test @Config(qualifiers = "w360dp-h2300dp-xhdpi")
    fun sensorsAppearInDetails() {
        show(idle.copy(history = listOf(RunParser.parse(RunParserTest.sensorRun().lineSequence())!!)), dark = false)
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("1,80 km").performClick()
        save("lauf-details-sensoren")
        compose.onNodeWithContentDescription("Diagramm Höhe über 1,80 km").assertExists()
        compose.onNodeWithContentDescription("Umriss der Strecke").assertExists()
        compose.onNodeWithText("250 W").assertExists()
        compose.onNodeWithText("100 kcal").assertExists()
    }

    @Test fun runIsDeletedOnlyAfterConfirmation() {
        val run = RunParser.parse(RunParserTest.file(3000, RunParserTest.START).lineSequence())!!
        show(idle.copy(history = listOf(run)))
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("3,00 km").performClick()
        compose.onNodeWithText("Als CSV exportieren").assertDoesNotExist()
        compose.onNodeWithContentDescription("Weitere Optionen").performClick()
        compose.onNodeWithText("Als CSV exportieren").performClick()
        compose.onNodeWithContentDescription("Weitere Optionen").performClick()
        compose.onNodeWithText("Lauf löschen").performClick()
        compose.onNodeWithText("Abbrechen").performClick()
        assertEquals(listOf("history", "export ${RunParserTest.START}"), calls)
        compose.onNodeWithContentDescription("Weitere Optionen").performClick()
        compose.onNodeWithText("Lauf löschen").performClick()
        compose.onNodeWithText("Löschen").performClick()
        assertEquals("delete ${RunParserTest.START}", calls.last())
        compose.onNodeWithText("1 Lauf, zusammen 3,00 km").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun largeFontKeepsStopReachable() {
        show(running)
        save("lauf-grosse-schrift")
        compose.onNodeWithText("Stopp").assertIsDisplayed()
    }
}
