package de.lauftakt.test.history

import kotlin.math.roundToInt

/** Ein aufgezeichneter Lauf, ausgewertet aus seiner CSV-Datei. */
data class RunRecord(
    val startedAtMs: Long,
    val distanceM: Int,
    /** Laufzeit ohne Pausen. */
    val durationMs: Long,
    val cadence: Int?,
    /** Null bei Aufzeichnungen vor App 0.11 oder ohne Pulsmessung. */
    val heartRate: Int?,
    val maxHeartRate: Int?,
    /** Die folgenden Werte gibt es ab App 0.12, soweit die Uhr sie liefert. */
    val ascentM: Int?,
    val descentM: Int?,
    val calories: Int?,
    val powerW: Int?,
    val trainingEffect: Float?,
    /** Zuletzt eingestelltes Zieltempo; null bei Aufzeichnungen vor App 0.3. */
    val targetPaceSeconds: Int?,
    /** Anteile der Laufzeit, 0–1; null ohne Zieltempo. */
    val onTarget: Float?,
    val tooFast: Float?,
    val points: List<RunPoint>,
    val splits: List<Split>,
    /** Verlauf in Abschnitten von 100 m, der Rest am Ende fehlt. */
    val stretches: List<Stretch>,
    val firstHalfPace: Int,
    val secondHalfPace: Int,
    val pauses: Int,
    val pausedMs: Long,
    /** Schnellste Zeit in Sekunden je Rekordstrecke in Metern, soweit der Lauf lang genug war. */
    val bestTimes: Map<Int, Int>,
    /** Laufwerte stehen nur in Garmins FIT-Dateien. */
    val contactMs: Int? = null,
    val oscillationCm: Float? = null,
    val stepM: Float? = null,
) {
    /** Zwei Läufe können nicht gleichzeitig beginnen. */
    val id: Long get() = startedAtMs
    val paceSeconds: Int get() = (durationMs / distanceM.coerceAtLeast(1).toDouble()).roundToInt()
}

/** Geglättete Werte an einer Stelle der Strecke; pace ist im Stand null. */
data class RunPoint(
    val distanceM: Int, val pace: Float?, val targetPace: Float?, val heartRate: Float?,
    val altitudeM: Float?, val latitude: Double?, val longitude: Double?,
    val contactMs: Float? = null, val oscillationCm: Float? = null, val stepM: Float? = null,
)

data class Stretch(
    val untilM: Int, val paceSeconds: Int, val cadence: Int?, val beat: Int?,
    val heartRate: Int?, val altitudeM: Int?,
    /** Ansagen in diesem Abschnitt, benannt wie PaceController.Cue. */
    val cues: List<String>,
)

/** Ein voller Kilometer oder der Rest am Ende. */
data class Split(val label: String, val paceSeconds: Int)
