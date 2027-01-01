package de.lauftakt

import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LanguageTest {
    private val settings get() = Settings(ApplicationProvider.getApplicationContext())

    @After fun reset() { Lang.default = Language.GERMAN }

    @Test fun appStartsInTheLanguageOfThePhone() = assertEquals(Language.GERMAN, Lang.current)

    @Test @Config(qualifiers = "en-rUS") fun englishPhoneGetsEnglish() = assertEquals(Language.ENGLISH, Lang.current)

    @Test @Config(qualifiers = "fr") fun otherPhonesGetEnglish() = assertEquals(Language.ENGLISH, Lang.current)

    @Test fun choiceWinsAndLasts() {
        settings.setLanguage("en")
        assertEquals(Language.ENGLISH, Lang.current)
        Lang.default = Language.GERMAN
        settings.applyLanguage()
        assertEquals("nach einem Neustart", Language.ENGLISH, Lang.current)
        settings.setLanguage("")
        assertEquals(Language.GERMAN, Lang.current)
        RuntimeEnvironment.setQualifiers("en")
        settings.applyLanguage()
        assertEquals(Language.ENGLISH, Lang.current)
    }
}
