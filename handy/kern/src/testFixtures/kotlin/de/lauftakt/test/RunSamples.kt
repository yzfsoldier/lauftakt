package de.lauftakt.test

import de.lauftakt.test.history.RunParser
import de.lauftakt.test.history.RunRecord
import java.time.LocalDate
import java.time.ZoneId

/** Erfundene Aufzeichnungen für Tests. */
object RunSamples {
    const val START = 1_798_636_943_000

    /** Runde von 1,8 km mit Hügel, GPS und einer Pause nach 5 Minuten. */
    fun sensorRun() = (listOf(HEADER) + (2..600).map { s ->
        val part = s / 600.0
        val angle = part * 2 * Math.PI
        val extras = String.format(
            java.util.Locale.ROOT, "%d,%.1f,%d,%d,%.6f,%.6f,4,%d,250,3.1", s * 1000,
            50 + 30 * Math.sin(part * Math.PI), (part * 60).toInt(), (part * 40).toInt(),
            52.5 + 0.0025 * Math.sin(angle), 13.4 + 0.0045 * Math.cos(angle) * (1 + 0.3 * Math.sin(3 * angle)),
            (part * 100).toInt(),
        )
        row(if (s > 300) s + 60 else s, 3.0, s * 3, pulse = 130 + (part * 30).toInt(), extras = extras)
    }).joinToString("\n")

    /** Vollständige Datei eines gleichmäßigen Laufs. */
    fun file(meters: Int, start: Long) = (sequenceOf(HEADER) + run(meters, start) { 3.0 }).joinToString("\n")

    const val HEADER = "wall_ms,arrival_ms,seq,watch_timer_ms,speed_mm_s,cadence_raw,distance_m," +
        "timer_state,last_ack_ms,errors,skipped,extra_delay_ms,target_mm_s,smooth_mm_s,beat,beat_on,cue,heart_rate," +
        "timer_ms,altitude_m,ascent_m,descent_m,latitude,longitude,gps_quality,calories,power_w,training_effect"

    fun row(second: Int, speed: Double, distance: Int, state: Int = 3, start: Long = START, pulse: Int? = 150, extras: String = "") =
        "${start + second * 1000},${second * 1000},$second,${second * 1000},${(speed * 1000).toInt()}," +
            "165,$distance,$state,200,0,0,0,3030,,164.0,1,,${pulse ?: ""},$extras"

    /** Lauf über die Strecke, Geschwindigkeit in m/s je nach Position. */
    fun run(meters: Int, start: Long = START, speedAt: (Int) -> Double) = sequence {
        var position = 0.0
        var second = 0
        while (position < meters) {
            val v = speedAt(position.toInt())
            yield(row(second++, v, position.toInt(), start = start))
            position += v
        }
        yield(row(second, speedAt(meters), meters, start = start))
    }

    fun on(date: LocalDate, meters: Int, speed: Double = 3.0): RunRecord {
        val start = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return RunParser.parse(sequenceOf(HEADER) + run(meters, start) { speed })!!
    }

    /** Neueste zuerst, wie im Verlauf. */
    fun runs() = listOf(
        on(LocalDate.of(2026, 12, 30), 10_000), on(LocalDate.of(2026, 12, 28), 6000, 3.5),
        on(LocalDate.of(2026, 12, 22), 5000), on(LocalDate.of(2026, 12, 16), 5000),
        on(LocalDate.of(2026, 11, 12), 4000),
    )
}
