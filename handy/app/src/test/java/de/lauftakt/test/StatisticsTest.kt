package de.lauftakt.test

import de.lauftakt.test.history.RunParser
import de.lauftakt.test.history.RunRecord
import de.lauftakt.test.stats.Period
import de.lauftakt.test.stats.Record
import de.lauftakt.test.stats.Statistics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class StatisticsTest {
    private val today = LocalDate.of(2026, 12, 30)
    private val runs = runs()

    @Test fun weekStartsOnMondayAndCrossesYear() {
        val span = Statistics.span(Period.WEEK, 0, today, runs)
        assertEquals(LocalDate.of(2026, 12, 28), span.start)
        assertEquals("28. Dez. – 3. Jan.", Statistics.title(Period.WEEK, span))
        assertEquals(2, Statistics.within(runs, span).size)
        assertEquals(1, Statistics.within(runs, Statistics.span(Period.WEEK, -1, today, runs)).size)
    }

    @Test fun summaryWeightsByDuration() {
        val summary = Statistics.summarize(runs.filter { it.distanceM >= 6000 })
        assertEquals(16_000, summary.distanceM)
        assertEquals(summary.durationMs / 16_000.0, summary.paceSeconds!!.toDouble(), 0.5)
        assertEquals(150, summary.heartRate)
        assertNull(summary.ascentM)
        val empty = Statistics.summarize(emptyList())
        assertNull(empty.paceSeconds)
        assertNull(empty.onTarget)
    }

    @Test fun bucketsCoverPeriodAndKeepDistance() {
        for ((period, size) in listOf(Period.WEEK to 7, Period.MONTH to 31, Period.YEAR to 12, Period.TOTAL to 2)) {
            val span = Statistics.span(period, 0, today, runs)
            val selected = Statistics.within(runs, span)
            val buckets = Statistics.buckets(period, span, selected)
            assertEquals("$period", size, buckets.size)
            assertEquals("$period", selected.sumOf { it.distanceM }, buckets.sumOf { it.summary.distanceM })
        }
        val old = runs + run(LocalDate.of(2023, 5, 1), 3000)
        val buckets = Statistics.buckets(Period.TOTAL, Statistics.span(Period.TOTAL, 0, today, old), old)
        assertEquals(listOf("2023", "2024", "2025", "2026"), buckets.map { it.label })
    }

    @Test fun recordsFindFastestLongestAndStreak() {
        val records = Statistics.records(runs).associateBy { it.kind }
        fun value(kind: Record.Kind) = records.getValue(kind).value
        assertEquals(1000 / 3.5, value(Record.BestTime(1000)).toDouble(), 1.5)
        assertEquals(LocalDate.of(2026, 12, 28), records.getValue(Record.BestTime(1000)).date)
        assertEquals(10_000, value(Record.Other.LONGEST_RUN))
        assertEquals(16_000, value(Record.Other.BEST_WEEK))
        assertEquals(3, value(Record.Other.WEEK_STREAK))
        assertTrue(Record.BestTime(10_000) in records)
        assertTrue(Record.BestTime(21_098) !in records)
        assertTrue(Statistics.records(emptyList()).isEmpty())
    }

    @Test fun bestTimeIsFoundInsideRunAndCountsPauses() {
        // Drei Kilometer, der mittlere schneller.
        val fast = RunParser.parse(sequenceOf(RunParserTest.HEADER) + RunParserTest.run(3000) { if (it in 1000..2000) 4.0 else 3.0 })!!
        assertEquals(250.0, fast.bestTimes.getValue(1000).toDouble(), 1.0)
        assertTrue(5000 !in fast.bestTimes)
        // 600 m, eine Minute Pause, 600 m: Jeder Kilometer enthält die Pause.
        val rows = listOf(RunParserTest.HEADER) + (0..200).map { RunParserTest.row(it, 3.0, it * 3) } +
            (201..260).map { RunParserTest.row(it, 0.0, 600, state = 1) } +
            (261..461).map { RunParserTest.row(it, 3.0, 600 + (it - 261) * 3) }
        val paused = RunParser.parse(rows.asSequence())!!
        assertEquals(333.0 + 60, paused.bestTimes.getValue(1000).toDouble(), 2.0)
    }

    companion object {
        fun run(date: LocalDate, meters: Int, speed: Double = 3.0): RunRecord {
            val start = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            return RunParser.parse(sequenceOf(RunParserTest.HEADER) + RunParserTest.run(meters, start) { speed })!!
        }

        /** Neueste zuerst, wie im Verlauf. */
        fun runs() = listOf(
            run(LocalDate.of(2026, 12, 30), 10_000), run(LocalDate.of(2026, 12, 28), 6000, 3.5),
            run(LocalDate.of(2026, 12, 22), 5000), run(LocalDate.of(2026, 12, 16), 5000),
            run(LocalDate.of(2026, 11, 12), 4000),
        )
    }
}
