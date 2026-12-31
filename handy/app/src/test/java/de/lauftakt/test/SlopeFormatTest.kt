package de.lauftakt.test

import de.lauftakt.test.ui.formatSlope
import org.junit.Assert.assertEquals
import org.junit.Test

class SlopeFormatTest {
    @Test fun signIsAlwaysShown() {
        assertEquals(listOf("+4 %", "−2 %", "0 %", "0 %"), listOf(4.2f, -1.8f, 0.3f, -0.4f).map(::formatSlope))
    }
}
