package de.lauftakt.test

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
    }
    private val idle = AppState(
        Phase.STANDBY, "Bereit, wartet auf Lauf mit Forerunner 570 (verbunden)", 330,
        settings = SettingsState(autoStart = true, batteryRestricted = true), version = "Test",
    )
    private val running = idle.copy(
        phase = Phase.RUNNING, status = "Empfange Daten",
        run = RunState(318, 330f / 318 - 1, 160, "", 165, 1.14, 4210, "Etwas langsamer. Folge dem Takt."),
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
        compose.onNodeWithText("Ton aus").performClick()
        compose.onNodeWithText("Stopp").performClick()
        assertEquals(listOf("toggleMute", "startOrStop"), calls)
    }

    @Test fun waitingForWatchShowsStatus() {
        show(idle.copy(phase = Phase.WAITING, status = "Keine Uhr in Garmin Connect gefunden", run = RunState(beat = 163)))
        save("warten-dunkel")
        compose.onNodeWithText("Keine Uhr in Garmin Connect gefunden").assertIsDisplayed()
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
        compose.onNodeWithText("Messwerte anzeigen").performScrollTo().performClick()
        compose.onNodeWithText("1840").performScrollTo().assertIsDisplayed()
        assertEquals(listOf("autoStart false", "battery", "speech false", "cadence 1"), calls)
    }

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun largeFontKeepsStopReachable() {
        show(running)
        save("lauf-grosse-schrift")
        compose.onNodeWithText("Stopp").assertIsDisplayed()
    }
}
