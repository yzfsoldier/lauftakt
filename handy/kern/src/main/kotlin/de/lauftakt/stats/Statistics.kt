package de.lauftakt.stats

import de.lauftakt.Lang
import de.lauftakt.tr
import de.lauftakt.history.RunRecord
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

enum class Period(private val de: String, private val en: String, private val previousDe: String, private val previousEn: String) {
    WEEK("Woche", "Week", "Woche davor", "Week before"),
    MONTH("Monat", "Month", "Monat davor", "Month before"),
    YEAR("Jahr", "Year", "Jahr davor", "Year before"),
    TOTAL("Gesamt", "Total", "", "");

    val label: String get() = tr(de, en)
    val previous: String get() = tr(previousDe, previousEn)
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

/** Rekord, den ein Lauf an seinem Tag aufgestellt hat. */
data class NewRecord(val kind: Record.Kind, val value: Int, /** Der Rekord davor. */ val previous: Int, /** Ein späterer Lauf war besser. */ val beaten: Boolean)

/** Kalenderwochen in Folge mit mindestens einem Lauf. */
data class Streak(
    /** Bis zu dieser oder, solange hier noch keiner war, bis zur letzten Woche. */ val weeks: Int, val longest: Int,
    /** Diese Woche gab es schon einen Lauf. */ val thisWeek: Boolean, /** Die letzten Wochen, diese zuletzt. */ val recent: List<Boolean>,
) {
    val unit: String get() = if (weeks == 1) tr("Woche in Folge", "week in a row") else tr("Wochen in Folge", "weeks in a row")
    val hint: String get() = when {
        thisWeek && weeks == longest && weeks > 1 -> tr("Diese Woche zählt schon. Länger war deine Serie noch nie.", "This week already counts. Your streak has never been longer.")
        thisWeek -> tr("Diese Woche zählt schon.", "This week already counts.")
        weeks > 0 -> tr("Lauf noch bis Sonntag, damit die Serie weitergeht.", "Run by Sunday to keep the streak going.")
        else -> tr("Mit dem nächsten Lauf beginnt eine neue Serie.", "Your next run starts a new streak.")
    }
    val record: String get() = tr("Längste Serie: $longest ${if (longest == 1) "Woche" else "Wochen"}", "Longest streak: $longest ${if (longest == 1) "week" else "weeks"}")
}

/** [name] mit Wochentag und der Zahl der Läufe, auch zum Vorlesen. */
data class CalendarDay(val date: LocalDate, val name: String, val runs: List<RunRecord>)

data class CalendarMonth(
    val title: String, val weekdays: List<String>, /** Leere Felder vor dem Ersten, die Woche beginnt am Montag. */ val blanks: Int,
    val days: List<CalendarDay>, val hasEarlier: Boolean,
) {
    val summary: String get() = when (val active = days.count { it.runs.isNotEmpty() }) {
        0 -> tr("Kein Lauf in diesem Monat", "No runs this month")
        1 -> tr("An 1 Tag gelaufen", "Ran on 1 day")
        else -> tr("An $active Tagen gelaufen", "Ran on $active days")
    }
}

/** [label] steht unter dem Diagramm, [name] beim Ablesen. */
data class WeekDistance(val label: String, val name: String, val summary: Summary) {
    val distanceM: Int get() = summary.distanceM
    /** Immer zwei Zeilen, damit das Diagramm darunter beim Ablesen nicht springt. */
    val text: String get() = name + (if (summary.runs > 1) tr(" · ${summary.runs} Läufe", " · ${summary.runs} runs") else "") + "\n" +
        if (summary.runs == 0) tr("kein Lauf", "no run") else values(summary.distanceM, summary.durationMs, summary.ascentM)

    internal companion object {
        /** Distanz, Zeit und Höhenmeter; diese fehlen, wenn kein Lauf welche hat. */
        fun values(distanceM: Int, durationMs: Long, ascentM: Int?): String {
            val minutes = (durationMs + 30_000) / 60_000
            return listOfNotNull(
                "${"%.2f".format(Lang.current.locale, distanceM / 1000.0)} km", if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min",
                ascentM?.let { tr("$it Höhenmeter", "$it m ascent") },
            ).joinToString(" · ")
        }
    }
}

/** Kilometer je Kalenderwoche, die laufende Woche zuletzt. */
data class WeeklyDistance(
    val weeks: List<WeekDistance>, /** Schnitt der abgeschlossenen Wochen seit dem ersten Lauf, null ohne welche. */ val average: String?,
    /** Zeiträume in Wochen, die bei diesem Verlauf etwas Neues zeigen. */ val ranges: List<Int>,
) {
    val hint: String get() = (average?.let { tr("Im Schnitt pro Woche: $it. ", "Weekly average: $it. ") } ?: "") +
        tr("Gestrichelt: Diese Woche läuft noch.", "Dashed: this week is not over yet.")

    companion object { val RANGES = listOf(12, 26, 52) }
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

    /** [offset] 0 ist der laufende Monat, -1 der davor. */
    fun calendar(offset: Int, today: LocalDate, runs: List<RunRecord>): CalendarMonth {
        val span = span(Period.MONTH, offset, today, runs)
        val byDay = within(runs, span).sortedBy { it.startedAtMs }.groupBy(::date)
        return CalendarMonth(
            title(Period.MONTH, span), DayOfWeek.entries.map(::weekday), span.start.dayOfWeek.value - 1,
            generateSequence(span.start) { it.plusDays(1) }.takeWhile { it < span.end }.map { day ->
                val found = byDay[day].orEmpty()
                val count = when (found.size) {
                    0 -> tr("kein Lauf", "no run")
                    1 -> tr("1 Lauf", "1 run")
                    else -> tr("${found.size} Läufe", "${found.size} runs")
                }
                CalendarDay(day, "${day.format(dayName)}: $count", found)
            }.toList(),
            runs.any { date(it) < span.start },
        )
    }

    /** Die letzten [count] Wochen. Vor dem ersten Lauf beginnt das Diagramm nur, wenn es sonst zu kurz wäre. */
    fun weekly(count: Int, today: LocalDate, runs: List<RunRecord>): WeeklyDistance {
        val now = monday(today)
        val byWeek = runs.groupBy { monday(date(it)) }
        val first = byWeek.keys.minOrNull() ?: now
        val known = ChronoUnit.WEEKS.between(first, now).toInt() + 1
        val starts = (known.coerceIn(minOf(count, WeeklyDistance.RANGES.first()), count) - 1 downTo 0).map { now.minusWeeks(it.toLong()) }
        val complete = starts.filter { it >= first && it < now }
        val total = summarize(complete.flatMap { byWeek[it].orEmpty() })
        return WeeklyDistance(
            starts.map { WeekDistance(it.format(day), title(Period.WEEK, Span(it, it.plusWeeks(1))), summarize(byWeek[it].orEmpty())) },
            complete.size.takeIf { it > 0 }?.let { n -> WeekDistance.values((total.distanceM / n.toDouble()).roundToInt(), total.durationMs / n, total.ascentM?.let { (it / n.toDouble()).roundToInt() }) },
            WeeklyDistance.RANGES.filterIndexed { i, _ -> i == 0 || known > WeeklyDistance.RANGES[i - 1] },
        )
    }

    private fun weekday(day: DayOfWeek) = day.getDisplayName(TextStyle.SHORT, Lang.current.locale).trimEnd('.')

    fun title(period: Period, span: Span): String = when (period) {
        Period.WEEK -> tr("${span.start.format(day)} – ${span.end.minusDays(1).format(day)}", "${span.start.format(day)} – ${span.end.minusDays(1).format(day)}")
        Period.MONTH -> span.start.format(month)
        Period.YEAR -> "${span.start.year}"
        Period.TOTAL -> tr("Alle Läufe", "All runs")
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
                weekday(day.dayOfWeek) to day.format(dayName)
            }
            Period.MONTH -> group(runs, days.toList(), { it }) { day ->
                (if (day.dayOfMonth % 7 == 1) "${day.dayOfMonth}" else "") to day.format(dayName)
            }
            Period.YEAR -> group(runs, months(span), YearMonth::from) {
                it.month.getDisplayName(TextStyle.NARROW, Lang.current.locale) to it.format(month)
            }
            Period.TOTAL ->
                if (months(span).size <= MAX_MONTH_BARS) {
                    group(runs, months(span), YearMonth::from) { it.format(monthShort) to it.format(month) }
                } else {
                    group(runs, (span.start.year..span.end.minusDays(1).year).toList(), LocalDate::getYear) { "$it" to "$it" }
                }
        }
    }

    /** Angefangene Kalenderwochen, mindestens eine. */
    fun weeks(span: Span): Int =
        ChronoUnit.WEEKS.between(monday(span.start), monday(span.end.minusDays(1))).toInt() + 1

    /** Nur was frühere Läufe übertrifft: Der erste Lauf und die erste Zeit über eine Strecke haben nichts zu überbieten. */
    fun newRecords(run: RunRecord, all: List<RunRecord>): List<NewRecord> {
        val (earlier, later) = all.filter { it.id != run.id }.partition { it.startedAtMs < run.startedAtMs }
            .let { (before, after) -> before.map(::marks) to after.map(::marks) }
        return marks(run).mapNotNull { (kind, value) ->
            val lower = kind is Record.BestTime
            fun better(a: Int, b: Int) = if (lower) a < b else a > b
            val previous = earlier.mapNotNull { it[kind] }.let { if (lower) it.minOrNull() else it.maxOrNull() }
            if (previous == null || !better(value, previous)) null
            else NewRecord(kind, value, previous, later.any { marks -> marks[kind]?.let { better(it, value) } == true })
        }
    }

    /** Womit ein einzelner Lauf Rekorde aufstellen kann. */
    private fun marks(run: RunRecord): Map<Record.Kind, Int> = buildMap {
        put(Record.Other.LONGEST_RUN, run.distanceM)
        for ((meters, seconds) in run.bestTimes.toSortedMap()) put(Record.BestTime(meters), seconds)
        run.ascentM?.takeIf { it > 0 }?.let { put(Record.Other.MOST_ASCENT, it) }
        run.onTarget?.takeIf { run.distanceM >= MIN_ON_TARGET_M }?.let { put(Record.Other.BEST_ON_TARGET, (it * 100).roundToInt()) }
    }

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

    fun streak(runs: List<RunRecord>, today: LocalDate): Streak = streakOf(runs.map(::date), today)

    /** Dafür reichen die Tage der Läufe. */
    fun streakOf(days: List<LocalDate>, today: LocalDate): Streak {
        val now = monday(today)
        val weeks = days.mapTo(mutableSetOf(), ::monday)
        val last = if (now in weeks) now else now.minusWeeks(1)
        return Streak(
            generateSequence(last) { it.minusWeeks(1) }.takeWhile { it in weeks }.count(),
            if (weeks.isEmpty()) 0 else streak(weeks.sorted())?.second ?: 1,
            now in weeks, (RECENT_WEEKS - 1 downTo 0).map { now.minusWeeks(it.toLong()) in weeks },
        )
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
        private const val RECENT_WEEKS = 12
        private val day get() = Lang.date("d. MMM", "d MMM")
        private val dayName get() = Lang.date("EE, d. MMM", "EE, d MMM")
        private val month get() = Lang.date("LLLL yyyy", "LLLL yyyy")
        private val monthShort get() = Lang.date("LLL yy", "LLL yy")
    }
}
