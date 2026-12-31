package de.lauftakt.test

import de.lauftakt.test.history.RunPoint
import de.lauftakt.test.history.Slope
import de.lauftakt.test.ui.formatSlope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SlopeTest {
    private fun point(meters: Int, altitude: Float?) = RunPoint(meters, 330f, null, 150f, altitude, null, null)

    /** 500 m mit 4 % bergauf, danach mit 2 % bergab. */
    private val hill = (0..1000 step 10).map { point(it, if (it <= 500) it * 0.04f else 20 - (it - 500) * 0.02f) }

    @Test fun slopeFollowsTheHill() {
        assertEquals(4f, Slope.at(hill, 250)!!, 0.01f)
        assertEquals(-2f, Slope.at(hill, 800)!!, 0.01f)
        assertEquals("am Start zählt nur der Weg danach", 4f, Slope.at(hill, 0)!!, 0.01f)
        assertEquals("über die Kuppe gemittelt", 1f, Slope.at(hill, 500)!!, 0.01f)
    }

    @Test fun missingHeightsGiveNoSlope() {
        assertNull(Slope.at(hill.map { it.copy(altitudeM = null) }, 250))
        assertNull(Slope.at(listOf(point(0, 10f), point(20, 12f)), 10))
        assertNull(Slope.at(emptyList(), 0))
    }

    @Test fun signIsAlwaysShown() {
        assertEquals(listOf("+4 %", "−2 %", "0 %", "0 %"), listOf(4.2f, -1.8f, 0.3f, -0.4f).map(::formatSlope))
    }
}
