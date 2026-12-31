package de.lauftakt.ui

import de.lauftakt.history.RunRecord
import androidx.compose.ui.graphics.ImageBitmap
import de.lauftakt.map.MapSource
import de.lauftakt.map.MapTile
import de.lauftakt.rating.RunRating
import de.lauftakt.report.ReportRunner
import de.lauftakt.report.RunReport
import de.lauftakt.weather.Weather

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
    /** KI-Berichte nach Kennung des Laufs. */
    val reports: Map<Long, RunReport> = emptyMap(),
    val reportJob: ReportRunner.Job? = null,
    /** Wetter nach Kennung des Laufs. */
    val weather: Map<Long, Weather> = emptyMap(),
    /** Ortsnamen nach Gegend, siehe PlaceStore. */
    val places: Map<String, String> = emptyMap(),
    /** Eigene Bewertungen nach Kennung des Laufs. */
    val ratings: Map<Long, RunRating> = emptyMap(),
    val connectionTest: ConnectionTest? = null,
    /** Lauf, der im Verlauf erscheinen soll, etwa nach dem Tippen auf eine Benachrichtigung. */
    val openRun: Long? = null,
    val diagnostics: List<Pair<String, String>> = emptyList(),
    /** Das Datenfeld sendet gerade, auch ohne laufenden Lauf. */
    val receiving: Boolean = false,
    val update: UpdateState = UpdateState(),
    val server: ServerState = ServerState(),
    /** Echtzeit-Werte der Uhr selbst; leer = noch keine, null = keine direkte Verbindung. */
    val realtime: List<Pair<String, String>>? = null,
    val lastCrash: String = "",
    val version: String = "",
)

/** Ergebnis von „Verbindung testen“; ohne Text läuft der Test noch. */
data class ConnectionTest(val ok: Boolean = false, val message: String = "")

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
    /** Leer, solange kein Server für KI-Berichte eingetragen ist. */
    val reportServer: String = "",
    val reportKeySet: Boolean = false,
    val goal: String = "",
    /** Läufe direkt per Bluetooth von der Uhr holen. */
    val watchFetch: Boolean = false,
    val watchFetchStatus: String = "",
    val watchFetchBusy: Boolean = false,
    /** Live-Daten direkt von der Uhr statt über Garmin Connect. */
    val liveDirect: Boolean = false,
    /** Weshalb das gerade nicht geht; sonst leer. */
    val liveProblem: String = "",
    /** Wetter zu Läufen mit GPS abrufen. */
    val weather: Boolean = true,
    /** Ort für den Namen der Läufe abrufen. */
    val places: Boolean = true,
    /** Strecken auf einer Karte aus dem Internet zeigen. */
    val map: Boolean = true,
    /** Mit Schlüssel kommt die Karte von CARTO, sonst von OpenStreetMap. */
    val mapKeySet: Boolean = false,
    /** Im dunklen Design auch die Karte abdunkeln. */
    val darkMap: Boolean = false,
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
    fun setWatchFetch(on: Boolean)
    fun fetchFromWatch()
    fun setLiveDirect(on: Boolean)
    fun shareLiveProtocol()
    fun setAutoUpdate(on: Boolean)
    fun saveUpdateKey(key: String)
    fun checkForUpdate()
    fun installUpdate()
    /** Prüft die Adresse und öffnet die Anmeldung im Browser. */
    fun loginToServer(address: String)
    fun checkServer()
    fun confirmUpload()
    fun uploadRuns()
    fun leaveServer()
    fun restoreBackup()
    /** Die Messwerte sind gerade zu sehen; nur dann sendet die Uhr Echtzeit-Werte. */
    fun watchValues(on: Boolean)
    fun setWeather(on: Boolean)
    fun setPlaces(on: Boolean)
    fun setMap(on: Boolean)
    fun setDarkMap(on: Boolean)
    /** Null, wenn die Kachel nicht verfügbar ist. */
    suspend fun mapTile(source: MapSource, tile: MapTile): ImageBitmap?
    /** Ein leerer Schlüssel entfernt den gespeicherten. */
    fun saveMapKey(key: String)
    fun loadHistory()
    fun importRuns()
    fun exportRun(run: RunRecord)
    fun exportAll()
    fun deleteRun(id: Long)
    /** Eine leere Bewertung entfernt die vorhandene. */
    fun saveRating(id: Long, rating: RunRating)
    fun createReport(run: RunRecord)
    fun openRun(id: Long)
    fun runOpened()
    /** Ein leerer Schlüssel steht für den gespeicherten, sofern die Adresse gleich ist. */
    fun testReportServer(server: String, key: String)
    fun saveReportSettings(server: String, key: String, goal: String)
}
