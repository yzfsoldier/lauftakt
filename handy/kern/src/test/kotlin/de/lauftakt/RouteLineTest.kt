package de.lauftakt

import de.lauftakt.history.RouteLine
import de.lauftakt.history.RunParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteLineTest {
    @Test fun matchesThePublishedExample() {
        val places = listOf(38.5 to -120.2, 40.7 to -120.95, 43.252 to -126.453)
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", RouteLine.encode(places))
        assertEquals(places, RouteLine.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@"))
    }

    @Test fun shortensTheRouteAndKeepsItsEnds() {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        val line = RouteLine.of(run)
        val known = run.points.filter { it.latitude != null }
        assertTrue(line.size in 2..100)
        assertEquals(known.first().latitude to known.first().longitude, line.first())
        assertEquals(known.last().latitude to known.last().longitude, line.last())
        val back = RouteLine.decode(RouteLine.encode(line))
        assertEquals(line.size, back.size)
        line.zip(back).forEach { (a, b) -> assertEquals(a.first, b.first, 1e-5); assertEquals(a.second, b.second, 1e-5) }
        assertEquals(emptyList<Any>(), RouteLine.of(run.copy(points = run.points.map { it.copy(latitude = null) })))
    }

    @Test fun refusesDamagedText() {
        for (text in listOf("", "_p~iF", "_p~iF~ps|", "ä", "~~~~~~~~~~~~", "??")) assertEquals(text, emptyList<Any>(), RouteLine.decode(text))
    }
}
