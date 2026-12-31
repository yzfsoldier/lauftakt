package de.lauftakt

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import de.lauftakt.history.RunRecord
import de.lauftakt.history.RunRepository
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import de.lauftakt.map.MapSource
import de.lauftakt.map.MapTile
import de.lauftakt.map.TileClient
import de.lauftakt.place.PlaceStore
import de.lauftakt.rating.RatingStore
import de.lauftakt.rating.RunRating
import de.lauftakt.report.ReportClient
import de.lauftakt.report.ReportException
import de.lauftakt.report.ReportRunner
import de.lauftakt.report.ReportService
import de.lauftakt.ui.AppActions
import de.lauftakt.ui.AppState
import de.lauftakt.ui.ConnectionTest
import de.lauftakt.ui.LauftaktApp
import de.lauftakt.ui.LauftaktTheme
import de.lauftakt.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import de.lauftakt.weather.WeatherStore
import java.time.LocalDate

class MainActivity : ComponentActivity(), AppActions {
    private lateinit var settings: Settings
    private lateinit var reader: StateReader
    private val runs by lazy { RunRepository.shared(this) }
    private var history: List<RunRecord>? = null
    private val importPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) changeHistory(upload = true) { recording -> describe(runs.import(uris, recording)) }
    }
    /** Der Lauf, für den gerade ein Speicherort gewählt wird. */
    private var exportId = 0L
    private val csvTarget = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val id = exportId
        if (uri != null) changeHistory { recording ->
            runs.export(id, uri, recording)
            "Lauf exportiert"
        }
    }
    private val zipTarget = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) changeHistory { recording -> "Exportiert: ${count(runs.exportAll(uri, recording))}" }
    }
    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) afterPermission() else Toast.makeText(this, "Ohne „Geräte in der Nähe“ kommt die App nicht an die Uhr.", Toast.LENGTH_LONG).show()
    }
    private var afterPermission = {}
    private var watchingValues = false
    /** Stand von [WatchFetcher.changes], den der Verlauf schon zeigt. */
    private var seenChanges = WatchFetcher.changes
    private var state by mutableStateOf(AppState())
    private var openRun: Long? = null
    private var connectionTest: ConnectionTest? = null
    private var testJob: Job? = null
    private val idle = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exportId = savedInstanceState?.getLong(EXPORT_ID) ?: 0L
        if (savedInstanceState == null) {
            openRun = ReportService.runToOpen(intent)
            finishLogin(intent)
        }
        settings = Settings(this)
        reader = StateReader(this, settings)
        refresh()
        enableEdgeToEdge()
        setContent { LauftaktTheme { LauftaktApp(state, this) } }
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    refresh()
                    delay(500)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        finishLogin(intent)
        openRun = ReportService.runToOpen(intent) ?: return
        refresh()
    }

    private fun finishLogin(intent: Intent) {
        val link = intent.data?.takeIf { it.scheme == "lauftakt" && it.host == "anmeldung" } ?: return
        if (!ServerSync.finishLogin(this, link)) return
        Toast.makeText(this, "Weiter unter „Einstellungen“ → „Eigener Server“", Toast.LENGTH_LONG).show()
        if (::reader.isInitialized) refresh()
    }

    override fun loginToServer(address: String) {
        ServerSync.login(this, address) { page ->
            try {
                startActivity(Intent(Intent.ACTION_VIEW, page))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this, "Auf dem Handy fehlt ein Browser.", Toast.LENGTH_LONG).show()
            }
        }
        refresh()
    }

    override fun checkServer() {
        ServerSync.check(this)
        refresh()
    }

    override fun confirmUpload() {
        ServerSync.confirm(this)
        refresh()
    }

    override fun uploadRuns() {
        ServerSync.start(this)
        refresh()
    }

    override fun leaveServer() {
        ServerSync.logout(this)
        refresh()
    }

    override fun restoreBackup() = changeHistory(upload = true) { recording ->
        describe(runs.import(listOf(Uri.fromFile(ServerSync.backup(this))), recording))
    }

    override fun openRun(id: Long) {
        openRun = id
        refresh()
    }

    override fun runOpened() {
        openRun = null
        refresh()
    }

    override fun onResume() {
        super.onResume()
        // Nach einem Neustart des Handys genügt es, die App einmal zu öffnen.
        if (settings.autoStart() && !WatchService.alive()) {
            startService(WatchService.ACTION_STANDBY)
        }
        if (settings.watchFetch() && !WatchService.running && !WatchService.receiving() && WatchFetcher.due()) fetchFromWatch()
    }

    override fun onStart() {
        super.onStart()
        idle.removeCallbacks(installWhenIdle)
        ServerSync.opened(this)
        if (settings.autoUpdate()) Updater.checkIfDue(this, settings.updateKey(), System.currentTimeMillis())
    }

    override fun onStop() {
        super.onStop()
        // Etwas warten: Auch eine Dateiauswahl verdeckt die App, und ein Update würde sie beenden.
        if (!isChangingConfigurations) idle.postDelayed(installWhenIdle, INSTALL_AFTER_MS)
    }

    private val installWhenIdle: Runnable = Runnable {
        if (!settings.autoUpdate() || !Updater.canInstallSilently(this)) return@Runnable
        if (updateAllowed()) Updater.install(this) else idle.postDelayed(installWhenIdle, INSTALL_AFTER_MS)
    }

    /** Ein Update beendet die App, also nicht mitten in einer Aufgabe. */
    private fun updateAllowed() =
        !WatchService.running && !WatchService.receiving() && !WatchFetcher.busy && !ReportRunner.busy && !ServerSync.busy

    override fun setAutoUpdate(on: Boolean) {
        settings.setAutoUpdate(on)
        refresh()
    }

    override fun saveUpdateKey(key: String) {
        settings.setUpdateKey(key)
        if (key.isEmpty()) Updater.reset() else checkForUpdate()
        refresh()
    }

    override fun checkForUpdate() {
        Updater.check(this, settings.updateKey(), System.currentTimeMillis(), manual = true)
        refresh()
    }

    override fun installUpdate() {
        when {
            !updateAllowed() -> Toast.makeText(this, "Gerade läuft noch etwas. Bitte gleich noch einmal versuchen.", Toast.LENGTH_LONG).show()
            !packageManager.canRequestPackageInstalls() -> {
                Toast.makeText(this, "Bitte Lauftakt erlauben, Apps zu installieren, und danach erneut tippen.", Toast.LENGTH_LONG).show()
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null)))
            }
            else -> Updater.install(this)
        }
        refresh()
    }

    override fun startOrStop() {
        if (WatchService.running) WatchService.stopByUser() else startService(WatchService.ACTION_START)
        refresh()
    }

    override fun toggleMute() {
        WatchService.setMuted(!WatchService.muted)
        refresh()
    }

    override fun changePace(steps: Int) {
        settings.changePace(5 * steps)
        WatchService.applyPaceSettings()
        refresh()
    }

    override fun changeCadence(steps: Int) {
        settings.changeCadence(steps)
        WatchService.applyPaceSettings()
        refresh()
    }

    override fun setVolume(value: Int) {
        settings.setVolume(value)
        WatchService.applyVolume()
        refresh()
    }

    override fun setSpeech(on: Boolean) {
        settings.setSpeech(on)
        refresh()
    }

    override fun setAutoStart(on: Boolean) {
        settings.setAutoStart(on)
        if (on) startService(WatchService.ACTION_STANDBY) else WatchService.leaveStandby()
        refresh()
    }

    override fun setWatchFetch(on: Boolean) {
        if (on && !WatchFetcher.permitted(this)) return askForBluetooth { setWatchFetch(true) }
        settings.setWatchFetch(on, System.currentTimeMillis())
        if (on) fetchFromWatch() else WatchFetcher.cancel()
        refresh()
    }

    private fun askForBluetooth(then: () -> Unit) {
        afterPermission = then
        bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }

    override fun setLiveDirect(on: Boolean) {
        if (on && !WatchFetcher.permitted(this)) return askForBluetooth { setLiveDirect(true) }
        settings.setLiveDirect(on)
        WatchService.applyConnection()
        refresh()
    }

    override fun watchValues(on: Boolean) {
        watchingValues = on
        LiveLink.active?.watch(on)
    }

    override fun shareLiveProtocol() {
        val text = LiveLink.protocolText().ifEmpty { "Noch keine direkte Verbindung aufgebaut." }
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Protokoll teilen"))
    }

    override fun fetchFromWatch() {
        if (WatchService.running || WatchFetcher.busy) return
        WatchFetcher.start(this, settings.watchFetchSince()) {}
        refresh()
    }

    override fun setWeather(on: Boolean) {
        settings.setWeather(on)
        fetchMissing()
        refresh()
    }

    override fun setPlaces(on: Boolean) {
        settings.setPlaces(on)
        fetchMissing()
        refresh()
    }

    override fun setMap(on: Boolean) {
        settings.setMap(on)
        refresh()
    }

    override fun setDarkMap(on: Boolean) {
        settings.setDarkMap(on)
        refresh()
    }

    override suspend fun mapTile(source: MapSource, tile: MapTile): ImageBitmap? =
        TileClient.load(cacheDir, source, tile, settings.mapKey())?.asImageBitmap()

    override fun saveMapKey(key: String) {
        settings.setMapKey(key)
        lifecycleScope.launch(Dispatchers.IO) { TileClient.clearCache(cacheDir) }
        refresh()
    }

    /** Holt im Hintergrund nach, was zu den geladenen Läufen noch fehlt. */
    private fun fetchMissing() {
        val runs = history ?: return
        val directory = RunRepository.directory(this)
        if (settings.weather()) lifecycleScope.launch(Dispatchers.IO) { WeatherStore.update(directory, runs) }
        if (settings.places()) lifecycleScope.launch(Dispatchers.IO) { PlaceStore.update(directory, runs) }
    }

    override fun openBatterySettings() {
        startActivity(
            Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            ),
        )
    }

    private fun startService(action: String) {
        startForegroundService(Intent(this, WatchService::class.java).setAction(action))
    }

    private fun refresh() {
        // Die Verbindung kann erst nach dem Öffnen der Anzeige entstanden sein.
        LiveLink.active?.watch(watchingValues)
        if (seenChanges != WatchFetcher.changes) {
            seenChanges = WatchFetcher.changes
            loadHistory()
        }
        state = reader.read().copy(history = history, openRun = openRun, connectionTest = connectionTest)
    }

    override fun loadHistory() = changeHistory { null }

    // Je nach Herkunft melden Dateimanager für CSV sehr verschiedene Typen, daher alle zulassen.
    override fun importRuns() = importPicker.launch(arrayOf("*/*"))

    override fun exportRun(run: RunRecord) {
        exportId = run.id
        csvTarget.launch(RunRepository.exportName(run))
    }

    override fun exportAll() = zipTarget.launch("lauftakt_backup_${LocalDate.now()}.zip")

    override fun deleteRun(id: Long) = changeHistory { recording ->
        runs.delete(id, recording)
        ReportRunner.delete(applicationContext, RunRepository.directory(this), id)
        WeatherStore.delete(RunRepository.directory(this), id)
        RatingStore.delete(RunRepository.directory(this), id)
        "Lauf gelöscht"
    }

    override fun saveRating(id: Long, rating: RunRating) = changeHistory(upload = true) {
        RatingStore.save(RunRepository.directory(this), id, rating)
        null
    }

    override fun createReport(run: RunRecord) {
        val previous = history.orEmpty()
            .filter { it.startedAtMs < run.startedAtMs && it.distanceM >= MIN_COMPARED_M }.maxByOrNull { it.startedAtMs }
        ReportRunner.start(
            applicationContext, RunRepository.directory(this), run, previous, settings.goal(),
            ReportClient(settings.reportServer(), settings.reportKey()),
        )
        refresh()
    }

    override fun testReportServer(server: String, key: String) {
        testJob?.cancel()
        connectionTest = ConnectionTest()
        refresh()
        val client = ReportClient(server, settings.reportKeyFor(server, key))
        testJob = lifecycleScope.launch {
            connectionTest = withContext(Dispatchers.IO) {
                try {
                    ConnectionTest(true, "Verbindung klappt. Modell: ${client.test()}")
                } catch (e: ReportException) {
                    ConnectionTest(false, e.message.orEmpty())
                } catch (e: Exception) {
                    Log.e("Lauftakt", "Verbindungstest", e)
                    ConnectionTest(false, "Der Test ist fehlgeschlagen.")
                }
            }
            refresh()
        }
    }

    override fun saveReportSettings(server: String, key: String, goal: String) {
        settings.saveReport(server, key, goal)
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(EXPORT_ID, exportId)
    }

    /** Führt die Aktion im Hintergrund aus, meldet ihr Ergebnis und lädt den Verlauf neu. [upload]: Danach ist etwas für den Server da. */
    private fun changeHistory(upload: Boolean = false, action: (recording: String?) -> String?) {
        // Die laufende Aufzeichnung erscheint erst, wenn sie fertig ist.
        val recording = WatchService.recording.ifEmpty { null }
        lifecycleScope.launch {
            val (message, loaded) = withContext(Dispatchers.IO) {
                val message = try {
                    action(recording)
                } catch (e: Exception) {
                    Log.e("Lauftakt", "Aktion im Verlauf", e)
                    "Fehlgeschlagen: ${e.message}"
                }
                val loaded = runs.load(recording)
                ReportRunner.load(RunRepository.directory(this@MainActivity))
                WeatherStore.load(RunRepository.directory(this@MainActivity))
                PlaceStore.load(RunRepository.directory(this@MainActivity))
                PlaceStore.prune(RunRepository.directory(this@MainActivity), loaded)
                RatingStore.load(RunRepository.directory(this@MainActivity))
                message to loaded
            }
            history = loaded
            if (upload) ServerSync.request(this@MainActivity)
            refresh()
            fetchMissing()
            message?.let { Toast.makeText(this@MainActivity, it, Toast.LENGTH_LONG).show() }
        }
    }

    private fun count(runs: Int) = if (runs == 1) "1 Lauf" else "$runs Läufe"

    private fun describe(result: RunRepository.ImportResult) = listOfNotNull(
        "Importiert: ${count(result.added)}",
        "Ergänzt: ${count(result.completed)}".takeIf { result.completed > 0 },
        "${result.known} schon vorhanden".takeIf { result.known > 0 },
        "${result.unreadable} nicht lesbar".takeIf { result.unreadable > 0 },
        "${result.otherSports} kein Lauf".takeIf { result.otherSports > 0 },
    ).joinToString(", ")

    private companion object {
        const val EXPORT_ID = "exportId"
        const val INSTALL_AFTER_MS = 3 * 60_000L
        /** Kürzere Läufe taugen nicht zum Vergleich. */
        const val MIN_COMPARED_M = 1000
    }
}
