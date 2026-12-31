package de.lauftakt.test

import de.lauftakt.test.RunSamples.HEADER
import de.lauftakt.test.RunSamples.row
import de.lauftakt.test.RunSamples.run
import de.lauftakt.test.RunSamples.sensorRun
import de.lauftakt.test.history.RunParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunParserTest {
    private fun parse(vararg parts: Sequence<String>) =
        RunParser.parse(sequenceOf(HEADER) + parts.asSequence().flatten())

    @Test fun summarisesRun() {
        val r = parse(run(2500) { 3.0 })!!
        assertEquals(2500, r.distanceM)
        assertEquals(334, r.paceSeconds) // 834 s auf 2,5 km
        assertEquals(165, r.cadence)
        assertEquals(330, r.targetPaceSeconds)
        assertEquals(1f, r.onTarget)
        assertEquals(listOf("1", "2", "letzte 500 m"), r.splits.map { it.label })
        r.splits.forEach { assertEquals(333.0, it.paceSeconds.toDouble(), 3.0) }
    }

    @Test fun pauseCountsNeitherTimeNorDistance() {
        val before = run(600) { 3.0 }.toList()
        val pause = (201..260).map { row(it, 0.0, 600, state = 1) }
        val after = (261..461).map { row(it, 3.0, 600 + (it - 261) * 3) }
        val r = parse((before + pause + after).asSequence())!!
        assertEquals(1200, r.distanceM)
        assertEquals(401_000L, r.durationMs)
        assertTrue(r.points.all { it.pace!! in 330f..336f })
    }

    @Test fun tooFastShareUsesTarget() {
        val r = parse(run(2000) { if (it < 1000) 3.3 else 3.0 })!!
        assertEquals(0.48f, r.tooFast!!, 0.03f)
    }

    @Test fun heartRateIgnoresGaps() {
        val rows = (0..300).map { row(it, 3.0, it * 3, pulse = if (it < 100) null else if (it == 200) 170 else 150) }
        val r = parse(rows.asSequence())!!
        assertEquals(150, r.heartRate)
        assertEquals(170, r.maxHeartRate)
        assertNull(r.points.first().heartRate)
        assertEquals(150f, r.points.last().heartRate)
    }

    @Test fun sensorValuesUseWatchTotals() {
        // Erste Nachricht nach 2 s, dann eine Pause: Die Uhr zählt in timer_ms nur die Laufzeit.
        val r = RunParser.parse(sensorRun().lineSequence())!!
        assertEquals(1800, r.distanceM)
        assertEquals(600_000L, r.durationMs)
        assertEquals(60, r.ascentM)
        assertEquals(100, r.calories)
        assertEquals(250, r.powerW)
        assertEquals(3.1f, r.trainingEffect)
        assertEquals(50.0, r.points.first().altitudeM!!.toDouble(), 2.0)
        assertEquals(52.5, r.points.first().latitude!!, 0.01)
    }

    @Test fun oldFilesWithoutTargetWork() {
        val cut = (sequenceOf(HEADER) + run(500) { 3.0 }).map { it.split(",").take(12).joinToString(",") }
        val r = RunParser.parse(cut)!!
        assertEquals(500, r.distanceM)
        assertNull(r.targetPaceSeconds)
        assertNull(r.onTarget)
        assertNull(r.heartRate)
        assertNull(r.ascentM)
        assertTrue(r.points.all { it.altitudeM == null && it.latitude == null })
    }

    @Test fun endedTimerAndBrokenLinesAreIgnored() {
        val r = parse(run(500) { 3.0 }, sequenceOf(row(200, 0.0, -1, state = 0), "17984,83", ""))!!
        assertEquals(500, r.distanceM)
        assertNull(RunParser.parse(emptySequence()))
        assertNull(parse())
        assertNull(parse((0..50).asSequence().map { row(it, 0.0, 0) }))
    }
}
