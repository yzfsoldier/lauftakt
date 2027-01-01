package de.lauftakt.ui

import android.net.Uri
import de.lauftakt.tr
import de.lauftakt.photo.Photo
import de.lauftakt.shoes.ShoeBox
import de.lauftakt.shoes.Shoe
import de.lauftakt.history.RunRecord
import androidx.compose.ui.graphics.ImageBitmap
import de.lauftakt.map.MapSource
import de.lauftakt.map.MapTile
import de.lauftakt.rating.RunRating
import de.lauftakt.report.ReportRunner
import de.lauftakt.report.RunReport
import de.lauftakt.social.Audience
import de.lauftakt.social.Likes
import de.lauftakt.social.Notice
import de.lauftakt.sync.Feed
import de.lauftakt.sync.FollowChange
import de.lauftakt.sync.People
import de.lauftakt.sync.Person
import de.lauftakt.sync.PersonRuns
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
    /** Eigene Namen nach Kennung des Laufs; die übrigen heißen automatisch. */
    val names: Map<Long, String> = emptyMap(),
    /** Bilder nach Kennung des Laufs. */
    val photos: Map<Long, List<Photo>> = emptyMap(),
    /** Beschreibungen der Bilder, die eine haben. */
    val captions: Map<Photo, String> = emptyMap(),
    val shoes: ShoeBox = ShoeBox(),
    /** Lauf, der im Verlauf erscheinen soll, etwa nach dem Tippen auf eine Benachrichtigung. */
    val openRun: Long? = null,
    /** Steigt, wenn die Statistik erscheinen soll. */
    val openStats: Int = 0,
    /** Steigt, wenn der Bereich „Freunde“ erscheinen soll. */
    val openFriends: Int = 0,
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

enum class Phase(private val de: String, private val en: String) {
    OFF("Aus", "Off"),
    STANDBY("Bereit", "Ready"),
    WAITING("Warte auf Uhr", "Waiting for watch"),
    RUNNING("Läuft", "Running"),
    PAUSED("Pause", "Paused");

    val label get() = tr(de, en)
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
    /** Kürzel der gewählten Sprache; leer heißt: wie das Handy. */
    val language: String = "",
    val usualCadence: Int = 164,
    val volume: Int = 50,
    val speech: Boolean = true,
    val autoStart: Boolean = false,
    val batteryRestricted: Boolean = false,
    /** Android zeigt von dieser App keine Benachrichtigungen. */
    val silenced: Boolean = false,
    val goal: String = "",
    /** Der eigene Lauftakt-Server erstellt KI-Berichte. Nur dann gibt es neue. */
    val serverReports: Boolean = false,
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
    /** Der eigene Server hat einen Schlüssel für CARTO geliefert; sonst kommt die Karte von OpenStreetMap. */
    val carto: Boolean = false,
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
    fun setLanguage(code: String)
    fun setAutoStart(on: Boolean)
    fun openBatterySettings()
    fun setWatchFetch(on: Boolean)
    fun fetchFromWatch()
    fun setLiveDirect(on: Boolean)
    fun shareLiveProtocol()
    fun setAutoUpdate(on: Boolean)
    fun checkForUpdate()
    fun installUpdate()
    /** Prüft die Adresse und öffnet die Anmeldung im Browser. */
    fun loginToServer(address: String)
    fun checkServer()
    fun confirmSync()
    fun syncRuns()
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
    fun loadHistory()
    fun importRuns()
    fun exportRun(run: RunRecord)
    fun exportAll()
    fun deleteRun(id: Long)
    /** Wie der Lauf gerade geteilt ist. */
    suspend fun sharedLink(id: Long): ShareResult
    /** Teilt ihn oder ändert die Freigabe. */
    suspend fun shareRun(id: Long, hideEnds: Boolean): ShareResult
    suspend fun unshareRun(id: Long): ShareResult
    /** Ändern das Profil auf dem Server. Leer, wenn es geklappt hat, sonst der Grund. */
    suspend fun saveName(firstName: String, lastName: String): String
    suspend fun saveTimezone(timezone: String): String
    /** Ändert nur, was nicht null ist. */
    suspend fun savePrivacy(runs: Audience? = null, open: Boolean? = null, picture: Audience? = null, bio: Audience? = null): String
    suspend fun saveBio(bio: String): String
    suspend fun saveFollowNotice(notice: Notice): String
    fun openNotificationSettings()
    suspend fun savePicture(picture: Uri): String
    suspend fun removePicture(): String
    /** Null, wenn das Bild gerade nicht zu bekommen ist. */
    suspend fun profilePicture(version: Long): ImageBitmap?
    suspend fun people(): Answer<People>
    suspend fun findPeople(text: String): Answer<List<Person>>
    suspend fun person(id: Long): Answer<PersonRuns>
    /** Null, wenn das Bild gerade nicht zu bekommen ist. */
    suspend fun personPicture(person: Long): ImageBitmap?
    /** Leer, wenn es geklappt hat, sonst der Grund. */
    suspend fun changeFollow(id: Long, change: FollowChange): String
    suspend fun seenRun(person: Long, run: Long): Answer<SeenRun>
    /** Ohne [before] die neuesten Läufe, sonst die davor. */
    suspend fun feed(before: Long?): Answer<Feed>
    suspend fun like(person: Long, run: Long, on: Boolean): Answer<Likes>
    /** Verkleinert wie [photo]. */
    suspend fun seenPhoto(person: Long, photo: Photo, side: Int): ImageBitmap?
    /** Papierkorb auf dem Server. Auch die beiden anderen liefern danach seinen neuen Inhalt. */
    suspend fun trash(): TrashResult
    suspend fun restoreRun(id: Long): TrashResult
    /** Löscht endgültig. */
    suspend fun purgeRun(id: Long): TrashResult
    /** Öffnet das Teilen-Menü von Android. */
    fun sendLink(url: String)
    fun addPhotos(runId: Long, pictures: List<Uri>)
    fun deletePhoto(photo: Photo)
    /** Eine leere Beschreibung entfernt die vorhandene. */
    fun describePhoto(photo: Photo, caption: String)
    /** Auf ungefähr [side] Pixel verkleinert; null, wenn unlesbar. */
    suspend fun photo(photo: Photo, side: Int): ImageBitmap?
    /** Ein leerer Name gibt dem Lauf wieder den automatischen. */
    fun renameRun(id: Long, name: String)
    /** Eine leere Bewertung entfernt die vorhandene. */
    fun saveRating(id: Long, rating: RunRating)
    /** Legt den Schuh an oder ändert ihn. [active]: Er gilt für neue Läufe. */
    fun saveShoe(shoe: Shoe, active: Boolean)
    fun deleteShoe(id: String)
    /** Ordnet den Lauf einem Schuh zu, null heißt ohne. */
    fun chooseShoe(runId: Long, shoe: String?)
    fun createReport(run: RunRecord)
    fun openRun(id: Long)
    fun runOpened()
    fun saveGoal(goal: String)
}
