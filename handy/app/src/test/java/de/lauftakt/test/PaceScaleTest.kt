package de.lauftakt.test

import de.lauftakt.test.history.RunPoint
import de.lauftakt.test.ui.PaceScale
import de.lauftakt.test.ui.RouteColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceScaleTest {
    private fun point(pace: Float?, target: Float? = null) = RunPoint(0, pace, target, null, null, 52.5, 13.4)

    @Test fun targetIsTheMiddle() {
        val scale = PaceScale.of(listOf(point(300f, 330f), point(400f, 330f)))!!
        assertTrue(scale.hasTarget)
        assertEquals(0f, scale.position(330f), 0f)
        assertEquals(1f, scale.position(200f), 0f)
        assertEquals(-1f, scale.position(600f), 0f)
        assertEquals(0.5f, scale.position(330f / 1.05f), 0.001f)
        assertEquals(listOf(367, 330, 300), listOf(scale.slowPace, scale.centerPace, scale.fastPace))
    }

    @Test fun withoutTargetTheUsualPaceIsTheMiddle() {
        val scale = PaceScale.of(listOf(point(null), point(300f), point(320f), point(900f)))!!
        assertFalse(scale.hasTarget)
        assertEquals(320, scale.centerPace)
        assertNull(PaceScale.of(listOf(point(null))))
    }

    @Test fun colorsRunFromSlowToFast() {
        for (colors in listOf(RouteColors.of(true), RouteColors.of(false))) {
            assertEquals(colors.all, listOf(-1f, 0f, 1f).map(colors::at))
        }
    }
}
