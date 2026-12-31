package de.lauftakt.test.stats

import de.lauftakt.test.history.RunRecord
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.roundToInt

enum class Period(val label: String, val previous: String) {
    WEEK("Woche", "Woche davor"),
    MONTH("Monat", "Monat davor"),
    YEAR("Jahr", "Jahr davor"),
    TOTAL("Gesamt", ""),
}

/** Zeitraum mit Ende ausschließlich. */
data class Span(val start: LocalDate, val end: LocalDate) {
    operator fun contains(date: LocalDate) = date >= start && date < end
}

data class Summary(
    val runs: Int, val distanceM: Int, val durationMs: Long,
    /** Die folgenden Werte sind nach Laufzeit gewichtet, null ohne Messwerte. */
    val onTarget: Float?, val heartRate: Int?,
    val ascentM: Int?,
) {
    val paceSeconds: Int? get() = if (distanceM == 0) null else (durationMs / distanceM.toDouble()).roundToInt()
}

/** Ein Balken des Diagramms; [label] ist leer, wenn darunter nichts stehen soll. */
data class Bucket(val label: String, val name: String, val summary: Summary)

data class Record(val kind: Kind, val value: Int, val date: LocalDate, /** null, wenn kein einzelner Lauf dahintersteht */ val runId: Long?) {
    sealed interface Kind
    data class BestTime(val meters: Int) : Kind
    enum class Other : Kind { LONGEST_RUN, MOST_ASCENT, BEST_ON_TARGET, BEST_WEEK, WEEK_STREAK }
}

/** Reine Berechnungen über den Verlauf. [zone] bestimmt, an welchem Tag ein Lauf begann. */
class Statistics(private val zone: ZoneId) {
    fun date(run: RunRecord): LocalDate =
        Instant.ofEpochMilli(run.startedAtMs).atZone(zone).toLocalDate()

    /** [offset] 0 ist der laufende Zeitraum, -1 der davor. */
    fun span(period: Period, offset: Int, today: LocalDate, runs: List<RunRecord>): Span = when (period) {
        Period.WEEK -> monday(today).plusWeeks(offset.toLong()).let { Span(it, it.plusWeeks(1)) }
        Period.MONTH -> today.withDayOfMonth(1).plusMonths(offset.toLong()).let { Span(it, it.plusMonths(1)) }
        Period.YEAR -> today.withDayOfYear(1).plusYears(offset.toLong()).let { Span(it, it.plusYears(1)) }
        Period.TOTAL -> {
            val dates = runs.map(::date)
            Span(dates.minOrNull() ?: today, maxOf(dates.maxOrNull() ?: today, today).plusDays(1))
        }
    }

    fun title(period: Period, span: Span): String = when (period) {
        Period.WEEK -> "${span.start.format(DAY)} – ${span.end.minusDays(1).format(DAY)}"
        Period.MONTH -> span.start.format(MONTH)
        Period.YEAR -> "${span.start.year}"
        Period.TOTAL -> "Alle Läufe"
    }

    fun within(runs: List<RunRecord>, span: Span) = runs.filter { date(it) in span }

    fun summarize(runs: List<RunRecord>): Summary {
        fun weighted(value: (RunRecord) -> Float?): Float? {
            val known = runs.filter { value(it) != null && it.durationMs > 0 }
            if (known.isEmpty()) return null
            return (known.sumOf { value(it)!!.toDouble() * it.durationMs } / known.sumOf { it.durationMs }).toFloat()
        }
        return Summary(
            runs.size, runs.sumOf { it.distanceM }, runs.sumOf { it.durationMs },
            weighted { it.onTarget }, weighted { it.heartRate?.toFloat() }?.roundToInt(),
            runs.mapNotNull { it.ascentM }.takeIf { it.isNotEmpty() }?.sum(),
        )
    }

    fun buckets(period: Period, span: Span, runs: List<RunRecord>): List<Bucket> {
        val days = generateSequence(span.start) { it.plusDays(1) }.takeWhile { it < span.end }
        return when (period) {
            Period.WEEK -> group(runs, days.toList(), { it }) { day ->
                day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.GERMANY).trimEnd('.') to day.format(DAY_NAME)
            }
            Period.MONTH -> group(runs, days.toList(), { it }) { day ->
                (if (day.dayOfMonth % 7 == 1) "${day.dayOfMonth}" else "") to day.format(DAY_NAME)
            }
            Period.YEAR -> group(runs, months(span), YearMonth::from) { month ->
                month.month.getDisplayName(TextStyle.NARROW, Locale.GERMANY) to month.format(MONTH)
            }
            Period.TOTAL ->
                if (months(span).size <= MAX_MONTH_BARS) {
                    group(runs, months(span), YearMonth::from) { it.format(MONTH_SHORT) to it.format(MONTH) }
                } else {
                    group(runs, (span.start.year..span.end.minusDays(1).year).toList(), LocalDate::getYear) { "$it" to "$it" }
                }
        }
    }

    /** Angefangene Kalenderwochen, mindestens eine. */
    fun weeks(span: Span): Int =
        ChronoUnit.WEEKS.between(monday(span.start), monday(span.end.minusDays(1))).toInt() + 1

    /** Bei Gleichstand zählt der ältere Lauf. */
    fun records(all: List<RunRecord>): List<Record> {
        val runs = all.sortedBy { it.startedAtMs }
        if (runs.isEmpty()) return emptyList()
        val records = mutableListOf<Record>()
        fun add(kind: Record.Kind, value: Int, run: RunRecord) {
            records += Record(kind, value, date(run), run.id)
        }
        for (meters in runs.flatMap { it.bestTimes.keys }.distinct().sorted()) {
            val run = runs.filter { meters in it.bestTimes }.minBy { it.bestTimes.getValue(meters) }
            add(Record.BestTime(meters), run.bestTimes.getValue(meters), run)
        }
        runs.maxBy { it.distanceM }.let { add(Record.Other.LONGEST_RUN, it.distanceM, it) }
        val byWeek = runs.groupBy { monday(date(it)) }
        byWeek.maxBy { (_, week) -> week.sumOf { it.distanceM } }.let { (start, week) ->
            records += Record(Record.Other.BEST_WEEK, week.sumOf { it.distanceM }, start, null)
        }
        streak(byWeek.keys.sorted())?.let { (start, weeks) ->
            records += Record(Record.Other.WEEK_STREAK, weeks, start, null)
        }
        runs.filter { (it.ascentM ?: 0) > 0 }.maxByOrNull { it.ascentM!! }
            ?.let { add(Record.Other.MOST_ASCENT, it.ascentM!!, it) }
        runs.filter { it.onTarget != null && it.distanceM >= MIN_ON_TARGET_M }.maxByOrNull { it.onTarget!! }
            ?.let { add(Record.Other.BEST_ON_TARGET, (it.onTarget!! * 100).roundToInt(), it) }
        return records
    }

    /** Längste Folge von Wochen mit mindestens einem Lauf; erst ab zwei Wochen. */
    private fun streak(mondays: List<LocalDate>): Pair<LocalDate, Int>? {
        var best: Pair<LocalDate, Int>? = null
        var start = mondays.first()
        mondays.forEachIndexed { i, week ->
            if (i > 0 && mondays[i - 1].plusWeeks(1) != week) start = week
            val length = ChronoUnit.WEEKS.between(start, week).toInt() + 1
            if (length >= 2 && length > (best?.second ?: 0)) best = start to length
        }
        return best
    }

    private fun <K> group(
        runs: List<RunRecord>, keys: List<K>, keyOf: (LocalDate) -> K, name: (K) -> Pair<String, String>,
    ): List<Bucket> {
        val grouped = runs.groupBy { keyOf(date(it)) }
        return keys.map { key -> name(key).let { (short, long) -> Bucket(short, long, summarize(grouped[key].orEmpty())) } }
    }

    private fun months(span: Span): List<YearMonth> {
        val last = YearMonth.from(span.end.minusDays(1))
        return generateSequence(YearMonth.from(span.start)) { it.plusMonths(1) }.takeWhile { it <= last }.toList()
    }

    private fun monday(date: LocalDate) = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    private companion object {
        /** Kurze Läufe treffen das Zieltempo zu leicht. */
        private const val MIN_ON_TARGET_M = 3000
        private const val MAX_MONTH_BARS = 24L
        private val DAY = DateTimeFormatter.ofPattern("d. MMM", Locale.GERMANY)
        private val DAY_NAME = DateTimeFormatter.ofPattern("EE, d. MMM", Locale.GERMANY)
        private val MONTH = DateTimeFormatter.ofPattern("LLLL yyyy", Locale.GERMANY)
        private val MONTH_SHORT = DateTimeFormatter.ofPattern("LLL yy", Locale.GERMANY)
    }
}
