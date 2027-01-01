package de.lauftakt

import de.lauftakt.history.RunParser
import de.lauftakt.stats.Period
import de.lauftakt.stats.Record
import de.lauftakt.stats.Statistics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class StatisticsTest {
    private val today = LocalDate.of(2026, 12, 30)
    private val runs = RunSamples.runs()
    private val statistics = Statistics(ZoneId.systemDefault())

    @Test fun weekStartsOnMondayAndCrossesYear() {
        val span = statistics.span(Period.WEEK, 0, today, runs)
        assertEquals(LocalDate.of(2026, 12, 28), span.start)
        assertEquals("28. Dez. – 3. Jan.", statistics.title(Period.WEEK, span))
        assertEquals(2, statistics.within(runs, span).size)
        assertEquals(1, statistics.within(runs, statistics.span(Period.WEEK, -1, today, runs)).size)
    }

    @Test fun summaryWeightsByDuration() {
        val summary = statistics.summarize(runs.filter { it.distanceM >= 6000 })
        assertEquals(16_000, summary.distanceM)
        assertEquals(summary.durationMs / 16_000.0, summary.paceSeconds!!.toDouble(), 0.5)
        assertEquals(150, summary.heartRate)
        assertNull(summary.ascentM)
        val empty = statistics.summarize(emptyList())
        assertNull(empty.paceSeconds)
        assertNull(empty.onTarget)
    }

    @Test fun bucketsCoverPeriodAndKeepDistance() {
        for ((period, size) in listOf(Period.WEEK to 7, Period.MONTH to 31, Period.YEAR to 12, Period.TOTAL to 2)) {
            val span = statistics.span(period, 0, today, runs)
            val selected = statistics.within(runs, span)
            val buckets = statistics.buckets(period, span, selected)
            assertEquals("$period", size, buckets.size)
            assertEquals("$period", selected.sumOf { it.distanceM }, buckets.sumOf { it.summary.distanceM })
        }
        val old = runs + RunSamples.on(LocalDate.of(2023, 5, 1), 3000)
        val buckets = statistics.buckets(Period.TOTAL, statistics.span(Period.TOTAL, 0, today, old), old)
        assertEquals(listOf("2023", "2024", "2025", "2026"), buckets.map { it.label })
    }

    @Test fun streakSurvivesAnOpenWeek() {
        val monday = LocalDate.of(2026, 12, 28)
        fun streak(vararg weeksAgo: Long, day: LocalDate = today) = statistics.streak(weeksAgo.map { RunSamples.on(monday.minusWeeks(it), 3000) }, day)
        val running = streak(0, 1, 2, 5, 6)
        assertEquals(3 to 3, running.weeks to running.longest)
        assertTrue(running.thisWeek)
        assertEquals(listOf(false, false, false, false, false, true, true, false, false, true, true, true), running.recent)
        // Ohne Lauf in dieser Woche zählt die Serie bis Sonntag weiter, erst danach ist sie vorbei.
        val open = streak(1, 2, 5, 6, 7)
        assertEquals(2 to 3, open.weeks to open.longest)
        assertEquals(2, streak(1, 2, day = LocalDate.of(2027, 1, 3)).weeks)
        assertEquals(0, streak(1, 2, day = LocalDate.of(2027, 1, 4)).weeks)
        assertEquals(1 to 1, streak(0).let { it.weeks to it.longest })
        assertEquals(0 to 0, streak().let { it.weeks to it.longest })
        // Zwei Läufe in einer Woche sind eine Woche, auch über den Jahreswechsel.
        assertEquals(1, statistics.streak(listOf(RunSamples.on(LocalDate.of(2026, 12, 31), 3000), RunSamples.on(LocalDate.of(2027, 1, 3), 3000)), LocalDate.of(2027, 1, 3)).weeks)
    }

    @Test fun runKnowsTheRecordsItSet() {
        val (last, fast, _, second, first) = runs
        fun kinds(run: de.lauftakt.history.RunRecord) = statistics.newRecords(run, runs).map { it.kind }
        assertEquals("nichts zu überbieten", emptyList<Any>(), kinds(first))
        assertEquals("gleich schnell ist kein Rekord", listOf<Any>(Record.Other.LONGEST_RUN), kinds(second))
        assertEquals(emptyList<Any>(), kinds(runs[2]))
        val records = statistics.newRecords(fast, runs).associateBy { it.kind }
        assertEquals(setOf(Record.Other.LONGEST_RUN, Record.BestTime(1000), Record.BestTime(5000)), records.keys)
        val longest = records.getValue(Record.Other.LONGEST_RUN)
        assertEquals(listOf(6000, 5000, true), listOf(longest.value, longest.previous, longest.beaten))
        val kilometre = records.getValue(Record.BestTime(1000))
        assertTrue(kilometre.value < kilometre.previous && !kilometre.beaten)
        // Die erste Zeit über 10 km hat keinen Vorgänger, der längste Lauf ist es trotzdem.
        assertEquals(listOf<Any>(Record.Other.LONGEST_RUN), kinds(last))
        assertEquals("Reihenfolge der Liste egal", statistics.newRecords(fast, runs), statistics.newRecords(fast, runs.reversed()))
    }

    @Test fun calendarMarksActiveDays() {
        val twice = runs + RunSamples.on(LocalDate.of(2026, 12, 28), 1000).let { it.copy(startedAtMs = it.startedAtMs - 3_600_000) }
        val december = statistics.calendar(0, today, twice)
        assertEquals(listOf("Dezember 2026", "An 4 Tagen gelaufen"), listOf(december.title, december.summary))
        assertEquals(listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So"), december.weekdays)
        assertEquals("der 1. ist ein Dienstag", 1, december.blanks)
        assertEquals(31, december.days.size)
        assertEquals(listOf(16, 22, 28, 30), december.days.filter { it.runs.isNotEmpty() }.map { it.date.dayOfMonth })
        assertEquals("Mo., 28. Dez.: 2 Läufe", december.days[27].name)
        assertEquals("frühester zuerst", listOf(1000, 6000), december.days[27].runs.map { it.distanceM })
        assertTrue(december.hasEarlier)
        val november = statistics.calendar(-1, today, twice)
        assertEquals(listOf("An 1 Tag gelaufen", 6, 30), listOf(november.summary, november.blanks, november.days.size))
        assertTrue(!november.hasEarlier)
        assertEquals("Februar im Schaltjahr", 29, statistics.calendar(0, LocalDate.of(2028, 2, 3), runs).days.size)
        assertEquals("Kein Lauf in diesem Monat", statistics.calendar(0, LocalDate.of(2027, 2, 3), runs).summary)
    }

    @Test fun weeklyDistanceEndsWithThisWeek() {
        val weekly = statistics.weekly(12, today, runs)
        assertEquals(listOf(0, 0, 0, 0, 4000, 0, 0, 0, 0, 5000, 5000, 16_000), weekly.weeks.map { it.distanceM })
        assertEquals("28. Dez. – 3. Jan.", weekly.weeks.last().name)
        assertEquals("28. Dez.", weekly.weeks.last().label)
        assertEquals("28. Dez. – 3. Jan. · 2 Läufe\n16,00 km · 1 h 24 min", weekly.weeks.last().text)
        assertEquals("21. Dez. – 27. Dez.\n5,00 km · 28 min", weekly.weeks[10].text)
        assertEquals("30. Nov. – 6. Dez.\nkein Lauf", weekly.weeks[7].text)
        val hilly = statistics.weekly(12, today, runs.map { it.copy(ascentM = 35) })
        assertEquals("28. Dez. – 3. Jan. · 2 Läufe\n16,00 km · 1 h 24 min · 70 Höhenmeter", hilly.weeks.last().text)
        assertEquals("2,00 km · 11 min · 15 Höhenmeter", hilly.average)
        // Seit dem ersten Lauf, ohne die laufende Woche: 14 km in 7 Wochen.
        assertEquals("2,00 km · 11 min", weekly.average)
        assertEquals("Im Schnitt pro Woche: 2,00 km · 11 min. Gestrichelt: Diese Woche läuft noch.", weekly.hint)
        assertEquals("mehr als 12 Wochen gibt es noch nicht", listOf(12), weekly.ranges)
        val old = runs + RunSamples.on(today.minusWeeks(29), 3000)
        assertEquals(listOf(12, 26, 52), statistics.weekly(12, today, old).ranges)
        assertEquals(26, statistics.weekly(26, today, old).weeks.size)
        assertEquals("beginnt mit dem ersten Lauf", listOf(30, 3000), statistics.weekly(52, today, old).weeks.let { listOf(it.size, it.first().distanceM) })
        assertEquals(12, statistics.weekly(12, today, emptyList()).weeks.size)
        assertNull(statistics.weekly(12, today, listOf(runs.first())).average)
    }

    @Test fun recordsFindFastestLongestAndStreak() {
        val records = statistics.records(runs).associateBy { it.kind }
        fun value(kind: Record.Kind) = records.getValue(kind).value
        assertEquals(1000 / 3.5, value(Record.BestTime(1000)).toDouble(), 1.5)
        assertEquals(LocalDate.of(2026, 12, 28), records.getValue(Record.BestTime(1000)).date)
        assertEquals(10_000, value(Record.Other.LONGEST_RUN))
        assertEquals(16_000, value(Record.Other.BEST_WEEK))
        assertEquals(3, value(Record.Other.WEEK_STREAK))
        assertTrue(Record.BestTime(10_000) in records)
        assertTrue(Record.BestTime(21_098) !in records)
        assertTrue(statistics.records(emptyList()).isEmpty())
    }

    @Test fun bestTimeIsFoundInsideRunAndCountsPauses() {
        // Drei Kilometer, der mittlere schneller.
        val fast = RunParser.parse(sequenceOf(RunSamples.HEADER) + RunSamples.run(3000) { if (it in 1000..2000) 4.0 else 3.0 })!!
        assertEquals(250.0, fast.bestTimes.getValue(1000).toDouble(), 1.0)
        assertTrue(5000 !in fast.bestTimes)
        // 600 m, eine Minute Pause, 600 m: Jeder Kilometer enthält die Pause.
        val rows = listOf(RunSamples.HEADER) + (0..200).map { RunSamples.row(it, 3.0, it * 3) } +
            (201..260).map { RunSamples.row(it, 0.0, 600, state = 1) } +
            (261..461).map { RunSamples.row(it, 3.0, 600 + (it - 261) * 3) }
        val paused = RunParser.parse(rows.asSequence())!!
        assertEquals(333.0 + 60, paused.bestTimes.getValue(1000).toDouble(), 2.0)
    }
}
