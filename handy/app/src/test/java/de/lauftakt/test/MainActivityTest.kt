package de.lauftakt.test

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Startet die echte App mit Einstellungen und Dienstanbindung, nur ohne Uhr. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class MainActivityTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun changesAreSavedAndServiceIsStarted() {
        compose.onNodeWithText("6:00").assertIsDisplayed()
        compose.onNodeWithContentDescription("Zieltempo verringern").performClick()
        compose.onNodeWithText("5:55").assertIsDisplayed()
        assertEquals(355, Settings(compose.activity as Context).paceSeconds())

        compose.onNodeWithText("Start").performClick()
        val app = shadowOf(compose.activity.application)
        assertEquals(WatchService.ACTION_START, app.nextStartedService.action)

        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("Mit dem Lauf starten").performClick()
        assertEquals(WatchService.ACTION_STANDBY, app.nextStartedService.action)
        compose.onNodeWithText("Version ${BuildConfig.VERSION_NAME}").assertExists()
    }
}
