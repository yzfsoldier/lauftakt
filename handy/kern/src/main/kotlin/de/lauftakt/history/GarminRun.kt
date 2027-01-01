package de.lauftakt.history

import de.lauftakt.tr
import java.io.IOException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Ein Lauf aus Garmin Connect, umgewandelt in das Dateiformat der App. */
class GarminRun private constructor(private val rows: List<Row>, private val totals: Map<String, String>) {
    private class Row(
        val wallMs: Long, val timerMs: Long, val running: Boolean, val distanceM: Double, val speed: Double,
        val cadence: Int?, val heartRate: Int?, val altitude: Double?, val latitude: Double?, val longitude: Double?, val power: Int?,
        val contactMs: Double?, val oscillationCm: Double?, val stepM: Double?,
    ) {
        /** Messwerte, die einer Aufzeichnung der App fehlen können. */
        fun extras(): Map<String, String?> = mapOf(
            "heart_rate" to heartRate?.toString(),
            "altitude_m" to altitude?.let { String.format(Locale.ROOT, "%.1f", it) },
            "latitude" to longitude?.let { latitude }?.let { String.format(Locale.ROOT, "%.6f", it) },
            "longitude" to latitude?.let { longitude }?.let { String.format(Locale.ROOT, "%.6f", it) },
            "power_w" to power?.toString(),
            "contact_ms" to contactMs?.let { String.format(Locale.ROOT, "%.1f", it) },
            "oscillation_cm" to oscillationCm?.let { String.format(Locale.ROOT, "%.2f", it) },
            "step_m" to stepM?.let { String.format(Locale.ROOT, "%.3f", it) },
        )
    }

    val startMs get() = rows.first().wallMs
    val endMs get() = rows.last().wallMs
    val distanceM get() = rows.last().distanceM
    val durationMs get() = rows.last().timerMs

    fun toCsv(): String {
        val lines = rows.mapIndexed { i, row ->
            val values = mapOf(
                "wall_ms" to row.wallMs, "arrival_ms" to row.wallMs, "seq" to i,
                "speed_mm_s" to (row.speed * 1000).roundToInt(), "cadence_raw" to (row.cadence ?: ""),
                "distance_m" to row.distanceM.roundToInt(), "timer_state" to if (row.running) 3 else 1, "timer_ms" to row.timerMs,
            ) + row.extras() + totalsAt(i == rows.lastIndex)
            COLUMNS.joinToString(",") { values[it]?.toString().orEmpty() }
        }
        return (listOf(COLUMNS.joinToString(",")) + lines).joinToString("\n", postfix = "\n")
    }

    /** Uhr und Handy starten nie auf die Sekunde gleich, deshalb zählt der gemeinsame Zeitraum. */
    fun isSame(record: RunRecord): Boolean {
        val end = record.startedAtMs + record.durationMs + record.pausedMs
        val shared = minOf(end, endMs) - maxOf(record.startedAtMs, startMs)
        return shared > minOf(end - record.startedAtMs, endMs - startMs) / 2
    }

    /**
     * Wie [complete], prüft aber, dass es derselbe Lauf bleibt und höchstens das fehlende Ende dazukommt.
     * [record] ist die Auswertung von [csv].
     */
    @Throws(IOException::class)
    fun completeSafely(csv: List<String>, record: RunRecord): String? {
        val completed = complete(csv) ?: return null
        val new = RunParser.parse(completed.lineSequence())
        fun plausible(new: Long, old: Long, garmin: Long) = new in old..maxOf(old, garmin + garmin / 50)
        if (new == null || new.id != record.id ||
            !plausible(new.distanceM.toLong(), record.distanceM.toLong(), distanceM.toLong()) ||
            !plausible(new.durationMs, record.durationMs, durationMs)
        ) {
            throw IOException(tr("Ergänzen würde den Lauf ${record.id} verändern", "Completing would change run ${record.id}"))
        }
        return completed
    }

    /**
     * Ergänzt in der Aufzeichnung [csv] desselben Laufs, was dort fehlt, und ändert nichts Vorhandenes:
     * ganze Spalten sowie Zeilen, die durch Verbindungsabbrüche mitten im Lauf oder am Ende fehlen.
     * Null, wenn es nichts zu ergänzen gibt.
     */
    fun complete(csv: List<String>): String? {
        val header = csv.firstOrNull()?.split(',') ?: return null
        val wall = header.indexOf("wall_ms")
        val state = header.indexOf("timer_state")
        if (wall < 0 || state < 0) return null
        val original = csv.drop(1).map { it.split(',').toMutableList() }
        // Vor den Nachträgen festhalten, welche Messwerte die Aufzeichnung selbst hat.
        val measured = header.filterIndexed { i, _ -> original.any { !it.getOrNull(i).isNullOrEmpty() && it[i] != "0" } }.toSet()
        val filled = fillGaps(header, original)
        val table = filled.first
        // Eine abgebrochene letzte Zeile bleibt, wie sie ist.
        val valid = table.filter { it.size > state && it[wall].toLongOrNull() != null }
        val last = valid.lastOrNull { it[state] == "3" } ?: return null
        val end = last[wall].toLong()
        val columns = header.toMutableList()
        var changed = filled.second
        fun fill(name: String, value: (Long) -> String?) {
            if (name in measured) return
            val known = columns.indexOf(name)
            val values = valid.map { value(it[wall].toLong()) }
            if (values.all { it == null }) return
            val column = if (known >= 0) known else columns.size.also { columns += name }
            valid.forEachIndexed { i, cells ->
                while (cells.size <= column) cells += ""
                cells[column] = values[i].orEmpty()
            }
            changed = true
        }
        for (name in rows.first().extras().keys) fill(name) { time -> at(time)?.extras()?.get(name) }
        for (name in totals.keys) fill(name) { time -> totalsAt(time >= end)[name] }
        if (!changed) return null
        return (listOf(columns) + table).joinToString("\n", postfix = "\n") { it.joinToString(",") }
    }

    /** Liefert die Zeilen samt Nachträgen und ob es welche gab. */
    private fun fillGaps(header: List<String>, table: List<MutableList<String>>): Pair<List<MutableList<String>>, Boolean> {
        val column = header.withIndex().associate { it.value to it.index }
        fun List<String>.number(name: String) = column[name]?.let(::getOrNull)?.toLongOrNull()
        val needed = listOf("wall_ms", "arrival_ms", "speed_mm_s", "distance_m", "timer_state")
        val result = mutableListOf<MutableList<String>>()
        var changed = false
        /** Nachträge schließen an [a] an und dürfen [b] nicht überholen; so bleiben Strecke und Zeit gleich. */
        fun add(a: List<String>, b: List<String>?, missing: List<Row>) {
            val anchor = at(a.number("wall_ms")!!) ?: return
            fun limit(value: Long, name: String): Long {
                val low = a.number(name)!!
                return value.coerceIn(low, maxOf(low, b?.number(name) ?: Long.MAX_VALUE))
            }
            for ((i, row) in missing.withIndex()) {
                val values = mapOf(
                    "wall_ms" to row.wallMs,
                    "arrival_ms" to limit(a.number("arrival_ms")!! + row.wallMs - a.number("wall_ms")!!, "arrival_ms"),
                    "speed_mm_s" to (row.speed * 1000).roundToInt(), "cadence_raw" to (row.cadence ?: ""),
                    "distance_m" to limit(a.number("distance_m")!! + (row.distanceM - anchor.distanceM).roundToInt(), "distance_m"),
                    "timer_state" to if (row.running) 3 else 1,
                    "timer_ms" to a.number("timer_ms")?.let { limit(it + row.timerMs - anchor.timerMs, "timer_ms") },
                    "target_mm_s" to a.number("target_mm_s"),
                ) + row.extras() + if (b == null && i == missing.lastIndex) totals else emptyMap()
                result += header.map { values[it]?.toString().orEmpty() }.toMutableList()
            }
            changed = changed || missing.isNotEmpty()
        }
        var last: List<String>? = null
        for (cells in table) {
            if (needed.any { cells.number(it) == null }) {
                result += cells
                continue
            }
            last?.let { a ->
                val from = a.number("wall_ms")!!
                val to = cells.number("wall_ms")!!
                if (to - from > GAP_MS && a.number("timer_state") == 3L) {
                    val missing = rows.filter { it.wallMs > from + 1000 && it.wallMs < to - 1000 }
                    // Eine Pause in der Lücke erkennt die Auswertung nur ohne Nachträge richtig.
                    if (missing.all { it.running }) add(a, cells, missing)
                }
            }
            result += cells
            last = cells
        }
        last?.let { a ->
            val from = a.number("wall_ms")!!
            if (endMs - from > END_GAP_MS) rows.filter { it.wallMs > from + 1000 }.takeIf { rest -> rest.any { it.running } }?.let { add(a, null, it) }
        }
        return result to changed
    }

    /** Die Summen kennt die Datei nur für den ganzen Lauf: vorher 0, am Ende der Endwert. */
    private fun totalsAt(end: Boolean) = if (end) totals else totals.mapValues { "0" }

    private fun at(time: Long): Row? {
        val i = rows.binarySearchBy(time) { it.wallMs }.let { if (it >= 0) it else -it - 1 }
        return listOfNotNull(rows.getOrNull(i - 1), rows.getOrNull(i)).minByOrNull { abs(it.wallMs - time) }
            ?.takeIf { abs(it.wallMs - time) <= MAX_GAP_MS }
    }

    class NotARun : IOException(tr("Kein Lauf", "Not a run"))

    companion object {
        private val COLUMNS = listOf(
            "wall_ms", "arrival_ms", "seq", "speed_mm_s", "cadence_raw", "distance_m", "timer_state", "heart_rate", "timer_ms",
            "altitude_m", "ascent_m", "descent_m", "latitude", "longitude", "calories", "power_w", "training_effect",
            "contact_ms", "oscillation_cm", "step_m",
        )
        /** Garmin zählt die Zeit in Sekunden ab dem 31.12.1989. */
        private const val EPOCH_S = 631_065_600L
        private const val MAX_GAP_MS = 5_000L
        /** Die Uhr sendet jede Sekunde; ab hier gelten Zeilen als verloren. */
        private const val GAP_MS = 3_000L
        private const val END_GAP_MS = 10_000L
        private const val DEGREES = 180.0 / 2147483648.0

        private const val SESSION = 18
        private const val RECORD = 20
        private const val EVENT = 21
        private const val SPORT_RUNNING = 1L
        private const val EVENT_TIMER = 0L
        private const val START = 0L
        private val STOPS = setOf(1L, 4L, 8L, 9L)

        /** @throws NotARun bei anderen Sportarten und Dateien ohne Aktivität */
        @Throws(IOException::class)
        fun read(bytes: ByteArray): GarminRun {
            val messages = FitFile.read(bytes)
            val session = messages.lastOrNull { it.type == SESSION }
            if (session?.long(5) != SPORT_RUNNING) throw NotARun()
            val records = messages.filter { it.type == RECORD && it.long(FitFile.TIMESTAMP) != null }
                .sortedBy { it.long(FitFile.TIMESTAMP) }
            if (records.size < 2) throw NotARun()
            return GarminRun(
                rows(records, running(messages, records)),
                listOf(
                    "ascent_m" to session.long(22), "descent_m" to session.long(23), "calories" to session.long(11),
                    "training_effect" to session.scaled(24, 10.0),
                ).filter { it.second != null }.associate { (name, value) -> name to value.toString() },
            )
        }

        /** Zeiträume, in denen die Uhr lief, in Garmins Sekunden. */
        private fun running(messages: List<FitFile.Message>, records: List<FitFile.Message>): List<LongRange> {
            val first = records.first().long(FitFile.TIMESTAMP)!!
            val last = records.last().long(FitFile.TIMESTAMP)!!
            val spans = mutableListOf<LongRange>()
            var start: Long? = null
            var timed = false
            for (event in messages.filter { it.type == EVENT && it.long(0) == EVENT_TIMER }) {
                val time = event.long(FitFile.TIMESTAMP) ?: continue
                val kind = event.long(1)
                if (kind == START && start == null) start = time
                if (kind in STOPS) {
                    // Beginnt die Liste mit einem Stopp, lief die Uhr seit der ersten Messung.
                    val from = start ?: if (timed) continue else first
                    if (time >= from) spans += from..time
                    start = null
                }
                timed = true
            }
            if (!timed) return listOf(first..last)
            start?.let { if (last >= it) spans += it..last }
            return spans
        }

        /** Im Stand meldet die Uhr 0. */
        private fun FitFile.Message.positive(field: Int, scale: Double) = scaled(field, scale)?.takeIf { it > 0 }

        private fun rows(records: List<FitFile.Message>, spans: List<LongRange>): List<Row> {
            val rows = mutableListOf<Row>()
            var i = 0
            var timer = 0L
            var distance = 0.0
            var lastTime: Long? = null
            for (span in spans) {
                while (i < records.size && records[i].long(FitFile.TIMESTAMP)!! < span.first) i++
                while (i < records.size && records[i].long(FitFile.TIMESTAMP)!! <= span.last) {
                    val record = records[i++]
                    val time = record.long(FitFile.TIMESTAMP)!!
                    if (time == lastTime) continue
                    val covered = maxOf(record.scaled(5, 100.0) ?: distance, distance)
                    val speed = record.scaled(73, 1000.0) ?: record.scaled(6, 1000.0)
                        ?: lastTime?.let { (covered - distance) / (time - it) } ?: 0.0
                    // Garmin zählt Doppelschritte, die App einzelne Schritte.
                    val cadence = record.long(4)?.let { ((it + (record.scaled(53, 128.0) ?: 0.0)) * 2).roundToInt() }
                    fun row(at: Long, distanceM: Double) = Row(
                        (at + EPOCH_S) * 1000, timer + (at - span.first) * 1000, true, distanceM, speed,
                        cadence, record.long(3)?.toInt(), record.scaled(78, 5.0, 500.0) ?: record.scaled(2, 5.0, 500.0),
                        record.long(0)?.let { it * DEGREES }, record.long(1)?.let { it * DEGREES }, record.long(7)?.toInt(),
                        record.positive(41, 10.0), record.positive(39, 100.0), record.positive(85, 10_000.0),
                    )
                    // Die erste Messung kommt oft erst kurz nach dem Start oder dem Ende einer Pause.
                    if (rows.lastOrNull()?.running != true && time > span.first) rows += row(span.first, distance)
                    rows += row(time, covered)
                    distance = covered
                    lastTime = time
                }
                timer += (span.last - span.first) * 1000
                // Schließt den Abschnitt ab, damit die Pause als solche erkannt wird.
                rows.lastOrNull()?.takeIf { it.running }?.let {
                    rows += Row(
                        (span.last + EPOCH_S) * 1000, timer, false, distance, 0.0,
                        null, it.heartRate, it.altitude, it.latitude, it.longitude, null, null, null, null,
                    )
                }
            }
            if (rows.size < 2) throw NotARun()
            return rows
        }
    }
}
