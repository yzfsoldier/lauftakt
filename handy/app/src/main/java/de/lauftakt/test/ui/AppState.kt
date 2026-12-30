package de.lauftakt.test.ui

import de.lauftakt.test.history.RunRecord

/** Alles, was die Oberfläche anzeigt. Sie kennt weder den Dienst noch das Garmin-SDK. */
data class AppState(
    val phase: Phase = Phase.OFF,
    /** Ausführliche Meldung zur Verbindung, etwa von Garmin Connect. */
    val status: String = "",
    val targetPaceSeconds: Int = 360,
    /** null, solange keine Aufzeichnung läuft. */
    val run: RunState? = null,
    val settings: SettingsState = SettingsState(),
    /** Nicht leer, wenn der Lauf nicht gespeichert werden kann. */
    val storageError: String = "",
    /** Aufgezeichnete Läufe, neueste zuerst; null, solange sie noch nicht geladen sind. */
    val history: List<RunRecord>? = null,
    val diagnostics: List<Pair<String, String>> = emptyList(),
    val lastCrash: String = "",
    val version: String = "",
)

enum class Phase(val label: String) {
    OFF("Aus"),
    STANDBY("Bereit"),
    WAITING("Warte auf Uhr"),
    RUNNING("Läuft"),
    PAUSED("Pause"),
}

data class RunState(
    /** Geglättetes Tempo; null im Stand oder ohne Daten. */
    val paceSeconds: Int? = null,
    /** Abweichung vom Zieltempo als Anteil, positiv = zu schnell. */
    val deviation: Float? = null,
    val beat: Int = 0,
    val beatNote: String = "",
    val cadence: Int? = null,
    val heartRate: Int? = null,
    /** Das Datenfeld auf der Uhr sendet noch nicht alle Messwerte. */
    val watchOutdated: Boolean = false,
    val distanceM: Int? = null,
    val lastCue: String = "",
    val muted: Boolean = false,
    val speechMissing: Boolean = false,
)

data class SettingsState(
    val usualCadence: Int = 164,
    val volume: Int = 50,
    val speech: Boolean = true,
    val autoStart: Boolean = false,
    val batteryRestricted: Boolean = false,
)

/** Alles, was die Oberfläche auslösen kann. */
interface AppActions {
    fun startOrStop()
    fun toggleMute()
    fun changePace(steps: Int)
    fun changeCadence(steps: Int)
    fun setVolume(value: Int)
    fun setSpeech(on: Boolean)
    fun setAutoStart(on: Boolean)
    fun openBatterySettings()
    fun loadHistory()
    fun importRuns()
    fun exportRun(run: RunRecord)
    fun exportAll()
    fun deleteRun(id: Long)
}
