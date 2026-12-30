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
    /** Zuletzt eingestelltes Zieltempo; null bei Aufzeichnungen vor App 0.3. */
    val targetPaceSeconds: Int?,
    /** Anteile der Laufzeit, 0–1; null ohne Zieltempo. */
    val onTarget: Float?,
    val tooFast: Float?,
    val points: List<RunPoint>,
    val splits: List<Split>,
) {
    /** Zwei Läufe können nicht gleichzeitig beginnen. */
    val id: Long get() = startedAtMs
    val paceSeconds: Int get() = (durationMs / distanceM.coerceAtLeast(1).toDouble()).roundToInt()
}

/** Geglättete Werte an einer Stelle der Strecke; pace ist im Stand null. */
data class RunPoint(val distanceM: Int, val pace: Float?, val targetPace: Float?, val heartRate: Float?)

/** Ein voller Kilometer oder der Rest am Ende. */
data class Split(val label: String, val paceSeconds: Int)
