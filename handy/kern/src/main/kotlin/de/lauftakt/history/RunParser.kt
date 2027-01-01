package de.lauftakt.history

import de.lauftakt.tr
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Wertet die CSV-Datei eines Laufs aus. Gelesen wird über die Spaltennamen, damit ältere
 * Dateien und spätere Zusatzspalten funktionieren.
 */
object RunParser {
    /** Wie in der Regelung: So weit darf das Tempo abweichen. */
    const val TOLERANCE = 0.03f
    private const val MIN_SPEED = 0.5
    private const val HALF_WINDOW_MS = 10_000L
    private const val POINT_EVERY_MS = 5_000L
    private const val TIMER_ON = 3
    private const val START_WITHIN_MS = 30_000L
    private const val MIN_LAST_SPLIT_M = 100
    private const val STRETCH_M = 100
    /** 1, 5 und 10 km, Halbmarathon und Marathon */
    private val RECORD_DISTANCES = listOf(1000, 5000, 10_000, 21_098, 42_195)

    private class Row(
        val wall: Long, val time: Long, val speed: Double, val cadence: Int,
        val distance: Int, val target: Double?, val heartRate: Int?, val segment: Int,
        val timer: Long?, val altitude: Double?, val ascent: Int?, val descent: Int?,
        val latitude: Double?, val longitude: Double?, val calories: Int?, val power: Int?, val effect: Double?,
        val beat: Double?, val cue: String, val contact: Double?, val oscillation: Double?, val step: Double?,
    )

    /** Liefert null, wenn die Datei keinen Lauf enthält. */
    fun parse(lines: Sequence<String>): RunRecord? {
        val rows = readRows(lines)
        if (rows.size < 2) return null

        // Laufzeit und Strecke zählen nur, solange die Uhr läuft.
        val elapsed = LongArray(rows.size)
        val covered = IntArray(rows.size)
        // Mit der Laufzeit der Uhr zählen auch die Sekunden vor der ersten Nachricht mit.
        val fromStart = rows.first().timer?.let { it < START_WITHIN_MS } ?: false
        if (fromStart) {
            elapsed[0] = rows.first().timer!!
            covered[0] = rows.first().distance
        }
        for (i in 1 until rows.size) {
            val a = rows[i - 1]
            val b = rows[i]
            val connected = a.segment == b.segment
            val watchTime = if (a.timer != null && b.timer != null) (b.timer - a.timer).coerceAtLeast(0) else null
            elapsed[i] = elapsed[i - 1] + (watchTime ?: if (connected) b.time - a.time else 0)
            covered[i] = covered[i - 1] +
                if (connected || watchTime != null) (b.distance - a.distance).coerceAtLeast(0) else 0
        }
        if (covered.last() == 0) return null

        val points = points(rows, elapsed, covered)
        val rated = points.filter { it.pace != null && it.targetPace != null }
        fun share(test: (Float) -> Boolean) =
            if (rated.isEmpty()) null
            else rated.count { test(it.targetPace!! / it.pace!! - 1) } / rated.size.toFloat()
        val steps = rows.filter { it.cadence > 0 && it.speed > MIN_SPEED }.map { it.cadence }
        val pulse = rows.mapNotNull { it.heartRate }
        val power = rows.mapNotNull { row -> row.power?.takeIf { it > 0 } }
        /** Zählwerte der Uhr gelten ab Beginn des Laufs, die Aufzeichnung kann später begonnen haben. */
        fun total(value: (Row) -> Int?): Int? {
            val values = rows.mapNotNull(value)
            return values.lastOrNull()?.let { (it - if (fromStart) 0 else values.first()).coerceAtLeast(0) }
        }
        val half = covered.last() / 2.0
        val halfTime = timeAt(half, elapsed, covered)
        val gaps = rows.zipWithNext().filter { (a, b) -> a.segment != b.segment }.map { (a, b) -> b.time - a.time }
        return RunRecord(
            rows.first().wall, covered.last(), elapsed.last(),
            cadence = if (steps.isEmpty()) null else steps.average().roundToInt(),
            heartRate = if (pulse.isEmpty()) null else pulse.average().roundToInt(),
            maxHeartRate = pulse.maxOrNull(),
            ascentM = total { it.ascent },
            descentM = total { it.descent },
            calories = total { it.calories },
            powerW = if (power.isEmpty()) null else power.average().roundToInt(),
            trainingEffect = rows.mapNotNull { it.effect }.lastOrNull()?.toFloat(),
            targetPaceSeconds = rows.last().target?.let { (1000 / it).roundToInt() },
            onTarget = share { abs(it) <= TOLERANCE },
            tooFast = share { it > TOLERANCE },
            points = points,
            splits = splits(elapsed, covered),
            stretches = stretches(rows, elapsed, covered),
            firstHalfPace = (halfTime / half).roundToInt(),
            secondHalfPace = ((elapsed.last() - halfTime) / half).roundToInt(),
            pauses = gaps.size,
            pausedMs = gaps.sum(),
            bestTimes = bestTimes(rows, covered),
            contactMs = mean(rows) { it.contact }?.roundToInt(),
            oscillationCm = mean(rows) { it.oscillation }?.toFloat(),
            stepM = mean(rows) { it.step }?.toFloat(),
        )
    }

    private fun mean(rows: List<Row>, value: (Row) -> Double?): Double? =
        rows.mapNotNull(value).takeIf { it.isNotEmpty() }?.average()

    private fun readRows(lines: Sequence<String>): List<Row> {
        val rows = mutableListOf<Row>()
        var columns = emptyMap<String, Int>()
        var segment = 0
        var on = false
        for (line in lines) {
            val cells = line.split(',')
            if (columns.isEmpty()) {
                columns = cells.withIndex().associate { it.value to it.index }
                if ("timer_state" !in columns) return rows // keine Aufzeichnung dieser App
                continue
            }
            fun number(name: String) = columns[name]?.let(cells::getOrNull)?.toLongOrNull()
            fun decimal(name: String) = columns[name]?.let(cells::getOrNull)?.toDoubleOrNull()
            val state = number("timer_state")
            val wall = number("wall_ms")
            val time = number("arrival_ms")
            val speed = number("speed_mm_s")
            val distance = number("distance_m")
            // Beim Abbruch mitten im Schreiben kann die letzte Zeile unvollständig sein.
            if (state == null || wall == null || time == null || speed == null || distance == null) continue
            val running = state.toInt() == TIMER_ON
            // Die erste Zeile nach dem Anhalten enthält noch die letzten Meter, aber kein Lauftempo mehr.
            if (distance < 0 || !running && !on) {
                on = false
                continue
            }
            if (!on) segment++
            on = running
            rows += Row(
                wall, time, if (running) speed / 1000.0 else rows.last().speed, number("cadence_raw")?.toInt() ?: -1, distance.toInt(),
                number("target_mm_s")?.takeIf { it > 0 }?.let { it / 1000.0 },
                number("heart_rate")?.toInt()?.takeIf { it > 0 }, segment,
                number("timer_ms"), decimal("altitude_m"), number("ascent_m")?.toInt(), number("descent_m")?.toInt(),
                decimal("latitude"), decimal("longitude"), number("calories")?.toInt(), number("power_w")?.toInt(),
                decimal("training_effect"),
                decimal("beat")?.takeIf { it > 0 && number("beat_on") == 1L }, columns["cue"]?.let(cells::getOrNull).orEmpty(),
                decimal("contact_ms"), decimal("oscillation_cm"), decimal("step_m"),
            )
        }
        return rows
    }

    /** Mittelt Tempo, Puls und Höhe über 20 s, ohne über Pausen hinweg zu mitteln. */
    private fun points(rows: List<Row>, elapsed: LongArray, covered: IntArray): List<RunPoint> {
        val points = mutableListOf<RunPoint>()
        var from = 0
        var to = 0
        var sum = 0.0
        var next = 0L
        for (i in rows.indices) {
            while (to < rows.size && rows[to].time <= rows[i].time + HALF_WINDOW_MS &&
                rows[to].segment <= rows[i].segment
            ) sum += rows[to++].speed
            while (rows[from].time < rows[i].time - HALF_WINDOW_MS || rows[from].segment < rows[i].segment) {
                sum -= rows[from++].speed
            }
            if (elapsed[i] < next && i != rows.lastIndex) continue
            next = elapsed[i] + POINT_EVERY_MS
            val speed = sum / (to - from)
            val window = rows.subList(from, to)
            val pulse = window.mapNotNull { it.heartRate }
            val altitude = window.mapNotNull { it.altitude }
            points += RunPoint(
                covered[i],
                if (speed > MIN_SPEED) (1000 / speed).toFloat() else null,
                rows[i].target?.let { (1000 / it).toFloat() },
                if (pulse.isEmpty()) null else pulse.average().toFloat(),
                if (altitude.isEmpty()) null else altitude.average().toFloat(),
                rows[i].latitude, rows[i].longitude, mean(window) { it.contact }?.toFloat(),
                mean(window) { it.oscillation }?.toFloat(), mean(window) { it.step }?.toFloat(),
            )
        }
        return points
    }

    /** Laufzeit in ms bei einer Strecke, zwischen den Messungen interpoliert. */
    private fun timeAt(meters: Double, elapsed: LongArray, covered: IntArray): Double {
        if (meters <= 0) return 0.0
        val i = covered.indexOfFirst { it >= meters }
        if (i < 0) return elapsed.last().toDouble()
        val fromTime = if (i == 0) 0L else elapsed[i - 1]
        val fromMeters = if (i == 0) 0 else covered[i - 1]
        return fromTime + (meters - fromMeters) / (covered[i] - fromMeters) * (elapsed[i] - fromTime)
    }

    /**
     * Schnellste Abschnitte irgendwo im Lauf. Gemessen wird die Uhrzeit, Pausen zählen also mit;
     * sonst ließe sich ein Rekord in Etappen laufen.
     */
    private fun bestTimes(rows: List<Row>, covered: IntArray): Map<Int, Int> {
        // Vor der ersten Nachricht ist die Uhr schon ein kleines Stück gelaufen.
        val lead = if (covered[0] > 0) rows[0].timer else null
        val meters = if (lead != null) intArrayOf(0) + covered else covered
        val times = (if (lead != null) listOf(rows[0].time - lead) else emptyList()) + rows.map { it.time }
        return RECORD_DISTANCES.filter { it <= meters.last() }.associateWith { distance ->
            var best = Double.MAX_VALUE
            var j = 0
            for (i in meters.indices) {
                val from = meters[i] - distance
                if (from < 0) continue
                while (meters[j + 1] <= from) j++
                val part = (from - meters[j]).toDouble() / (meters[j + 1] - meters[j])
                best = minOf(best, times[i] - times[j] - part * (times[j + 1] - times[j]))
            }
            (best / 1000).roundToInt()
        }
    }

    private fun stretches(rows: List<Row>, elapsed: LongArray, covered: IntArray): List<Stretch> {
        val parts = rows.indices.groupBy { (covered[it] + STRETCH_M - 1) / STRETCH_M * STRETCH_M }
        fun mean(values: List<Number>) = if (values.isEmpty()) null else values.map { it.toDouble() }.average().roundToInt()
        return (STRETCH_M..covered.last() step STRETCH_M).map { end ->
            val part = parts[end].orEmpty().map(rows::get)
            val time = timeAt(end.toDouble(), elapsed, covered) - timeAt(end.toDouble() - STRETCH_M, elapsed, covered)
            Stretch(
                end, (time / STRETCH_M).roundToInt(),
                mean(part.map { it.cadence }.filter { it > 0 }), mean(part.mapNotNull { it.beat }),
                mean(part.mapNotNull { it.heartRate }), mean(part.mapNotNull { it.altitude }),
                part.map { it.cue }.filter { it.isNotEmpty() },
            )
        }
    }

    private fun splits(elapsed: LongArray, covered: IntArray): List<Split> {
        val splits = mutableListOf<Split>()
        var startTime = 0.0
        var startDistance = 0
        for (i in 1 until covered.size) {
            while (covered[i] >= startDistance + 1000) {
                val mark = startDistance + 1000
                val part = (mark - covered[i - 1]).toDouble() / (covered[i] - covered[i - 1])
                val time = elapsed[i - 1] + part * (elapsed[i] - elapsed[i - 1])
                splits += Split("${mark / 1000}", ((time - startTime) / 1000).roundToInt())
                startTime = time
                startDistance = mark
            }
        }
        val rest = covered.last() - startDistance
        if (rest >= MIN_LAST_SPLIT_M) {
            splits += Split(tr("letzte $rest m", "last $rest m"), ((elapsed.last() - startTime) / rest).roundToInt())
        }
        return splits
    }
}
