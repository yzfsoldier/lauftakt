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
import de.lauftakt.history.NameStore
import de.lauftakt.photo.Photo
import de.lauftakt.photo.PhotoStore
import de.lauftakt.shoes.ShoeStore
import de.lauftakt.shoes.ShoeBox
import de.lauftakt.shoes.Shoe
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
import de.lauftakt.report.ReportRunner
import de.lauftakt.report.ReportService
import de.lauftakt.social.Audience
import de.lauftakt.social.Notice
import de.lauftakt.sync.FollowChange
import de.lauftakt.ui.AppActions
import de.lauftakt.ui.AppState
import de.lauftakt.ui.LauftaktApp
import de.lauftakt.ui.LauftaktTheme
import de.lauftakt.update.Updater
import kotlinx.coroutines.Dispatchers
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
            tr("Lauf exportiert", "Run exported")
        }
    }
    private val zipTarget = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) changeHistory { recording -> tr("Exportiert: ${count(runs.exportAll(uri, recording))}", "Exported: ${count(runs.exportAll(uri, recording))}") }
    }
    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) afterPermission() else Toast.makeText(this, tr("Ohne „Geräte in der Nähe“ kommt die App nicht an die Uhr.", "Without “Nearby devices” the app cannot reach the watch."), Toast.LENGTH_LONG).show()
    }
    private var afterPermission = {}
    private var watchingValues = false
    /** Stand von [changes], den der Verlauf schon zeigt. */
    private var seenChanges = changes()
    private var state by mutableStateOf(AppState())
    private var openRun: Long? = null
    private var openStats = 0
    private var openFriends = 0
    private val idle = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exportId = savedInstanceState?.getLong(EXPORT_ID) ?: 0L
        if (savedInstanceState == null) {
            openRun = ReportService.runToOpen(intent)
            if (StreakWidget.wasTapped(intent)) openStats++
            if (FriendNotices.wasTapped(intent)) openFriends++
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
        when {
            StreakWidget.wasTapped(intent) -> openStats++
            FriendNotices.wasTapped(intent) -> openFriends++
            else -> openRun = ReportService.runToOpen(intent) ?: return
        }
        refresh()
    }

    private fun finishLogin(intent: Intent) {
        val link = intent.data?.takeIf { it.scheme == "lauftakt" && it.host == "anmeldung" } ?: return
        if (!ServerSync.finishLogin(this, link)) return
        Toast.makeText(this, tr("Weiter unter „Einstellungen“ → „Eigener Server“", "Continue under “Settings” → “Your own server”"), Toast.LENGTH_LONG).show()
        if (::reader.isInitialized) refresh()
    }

    override fun loginToServer(address: String) {
        ServerSync.login(this, address) { page ->
            try {
                startActivity(Intent(Intent.ACTION_VIEW, page))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this, tr("Auf dem Handy fehlt ein Browser.", "There is no browser on this phone."), Toast.LENGTH_LONG).show()
            }
        }
        refresh()
    }

    override fun checkServer() {
        ServerSync.check(this)
        refresh()
    }

    override fun confirmSync() {
        ServerSync.confirm(this)
        refresh()
    }

    override fun syncRuns() {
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
        if (settings.autoUpdate()) Updater.checkIfDue(this, ServerSync.updateKey(this), System.currentTimeMillis())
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

    override fun checkForUpdate() {
        Updater.check(this, ServerSync.updateKey(this), System.currentTimeMillis(), manual = true)
        refresh()
    }

    override fun installUpdate() {
        when {
            !updateAllowed() -> Toast.makeText(this, tr("Gerade läuft noch etwas. Bitte gleich noch einmal versuchen.", "Something is still running. Please try again in a moment."), Toast.LENGTH_LONG).show()
            !packageManager.canRequestPackageInstalls() -> {
                Toast.makeText(this, tr("Bitte Lauftakt erlauben, Apps zu installieren, und danach erneut tippen.", "Please allow Lauftakt to install apps, then tap again."), Toast.LENGTH_LONG).show()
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
        ServerSync.request(this, SETTINGS_DELAY_MS)
        WatchService.applyPaceSettings()
        refresh()
    }

    override fun changeCadence(steps: Int) {
        settings.changeCadence(steps)
        ServerSync.request(this, SETTINGS_DELAY_MS)
        WatchService.applyPaceSettings()
        refresh()
    }

    override fun setVolume(value: Int) {
        settings.setVolume(value)
        WatchService.applyVolume()
        refresh()
    }

    override fun setLanguage(code: String) {
        if (code == settings.language()) return
        settings.setLanguage(code)
        WatchService.languageChanged()
        StreakWidget.draw(this)
        // Baut alle Bildschirme neu auf, die Einstellungen bleiben dabei offen.
        recreate()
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

    override suspend fun sharedLink(id: Long) = ServerSync.sharedLink(this, id)
    override suspend fun shareRun(id: Long, hideEnds: Boolean) = ServerSync.share(this, id, hideEnds)
    override suspend fun unshareRun(id: Long) = ServerSync.unshare(this, id)
    override suspend fun saveName(firstName: String, lastName: String) = ServerSync.rename(this, firstName, lastName)
    override suspend fun saveTimezone(timezone: String) = ServerSync.changeTimezone(this, timezone)
    override suspend fun savePrivacy(runs: Audience?, open: Boolean?, picture: Audience?, bio: Audience?) = ServerSync.changePrivacy(this, runs, open, picture, bio)
    override suspend fun saveBio(bio: String) = ServerSync.changeBio(this, bio)
    override suspend fun savePicture(picture: Uri) = ServerSync.savePicture(this, picture)
    override suspend fun removePicture() = ServerSync.removePicture(this)
    override suspend fun profilePicture(version: Long): ImageBitmap? = ServerSync.picture(this, version)?.asImageBitmap()
    override suspend fun saveFollowNotice(notice: Notice) = ServerSync.changeFollowNotice(this, notice)
    override fun openNotificationSettings() =
        startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
    override suspend fun people() = ServerSync.people(this)
    override suspend fun findPeople(text: String) = ServerSync.findPeople(this, text)
    override suspend fun person(id: Long) = ServerSync.person(this, id)
    override suspend fun personPicture(person: Long): ImageBitmap? = ServerSync.personPicture(this, person)?.asImageBitmap()
    override suspend fun changeFollow(id: Long, change: FollowChange) = ServerSync.changeFollow(this, id, change)
    override suspend fun seenRun(person: Long, run: Long) = ServerSync.seenRun(this, person, run)
    override suspend fun feed(before: Long?) = ServerSync.feed(this, before)
    override suspend fun like(person: Long, run: Long, on: Boolean) = ServerSync.like(this, person, run, on)
    override suspend fun seenPhoto(person: Long, photo: Photo, side: Int): ImageBitmap? = ServerSync.seenPhoto(this, person, photo, side)?.asImageBitmap()
    override suspend fun trash() = ServerSync.trash(this)
    override suspend fun restoreRun(id: Long) = ServerSync.restore(this, id)
    override suspend fun purgeRun(id: Long) = ServerSync.purge(this, id)

    override fun sendLink(url: String) {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), tr("Lauf teilen", "Share run")))
    }

    override fun shareLiveProtocol() {
        val text = LiveLink.protocolText().ifEmpty { tr("Noch keine direkte Verbindung aufgebaut.", "No direct connection has been made yet.") }
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), tr("Protokoll teilen", "Share log")))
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
        ServerSync.request(this, SETTINGS_DELAY_MS)
        refresh()
    }

    override suspend fun mapTile(source: MapSource, tile: MapTile): ImageBitmap? =
        TileClient.load(cacheDir, source, tile, ServerSync.mapKey(this))?.asImageBitmap()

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
        if (seenChanges != changes()) {
            seenChanges = changes()
            loadHistory()
        }
        state = reader.read().copy(history = history, openRun = openRun, openStats = openStats, openFriends = openFriends)
    }

    override fun loadHistory() = changeHistory { null }

    // Je nach Herkunft melden Dateimanager für CSV sehr verschiedene Typen, daher alle zulassen.
    override fun importRuns() = importPicker.launch(arrayOf("*/*"))

    override fun exportRun(run: RunRecord) {
        exportId = run.id
        csvTarget.launch(RunRepository.exportName(run))
    }

    override fun exportAll() = zipTarget.launch("lauftakt_backup_${LocalDate.now()}.zip")

    override fun deleteRun(id: Long) = changeHistory(upload = true) { recording ->
        ServerSync.deleting(this, id)
        ServerSync.remove(this, id, recording)
        tr("Lauf gelöscht", "Run deleted")
    }

    override fun saveRating(id: Long, rating: RunRating) = changeHistory(upload = true) {
        RatingStore.save(RunRepository.directory(this), id, rating)
        null
    }

    override fun addPhotos(runId: Long, pictures: List<Uri>) = changeHistory(upload = true) {
        val folder = PhotoStore.folder(RunRepository.directory(this))
        var unreadable = 0
        for (picture in pictures) {
            val image = PhotoStore.prepare(this, picture)
            if (image == null) unreadable++ else folder.add(runId, image, System.currentTimeMillis())
        }
        when (unreadable) {
            0 -> null
            1 -> tr("1 Bild ist nicht lesbar.", "1 picture cannot be read.")
            else -> tr("$unreadable Bilder sind nicht lesbar.", "$unreadable pictures cannot be read.")
        }
    }

    override fun deletePhoto(photo: Photo) = changeHistory(upload = true) {
        PhotoStore.folder(RunRepository.directory(this)).delete(photo)
        null
    }

    override fun describePhoto(photo: Photo, caption: String) = changeHistory(upload = true) {
        PhotoStore.folder(RunRepository.directory(this)).describe(photo, caption, System.currentTimeMillis())
        null
    }

    override suspend fun photo(photo: Photo, side: Int): ImageBitmap? =
        withContext(Dispatchers.IO) { PhotoStore.bitmap(RunRepository.directory(this@MainActivity), photo, side)?.asImageBitmap() }

    override fun renameRun(id: Long, name: String) = changeHistory(upload = true) {
        NameStore.rename(RunRepository.directory(this), id, name)
        null
    }

    override fun saveShoe(shoe: Shoe, active: Boolean) = changeShoes { box, now -> box.save(shoe, active, now) }
    override fun deleteShoe(id: String) = changeShoes { box, now -> box.delete(id, now) }
    override fun chooseShoe(runId: Long, shoe: String?) = changeShoes { box, now -> box.assign(runId, shoe, now) }

    private fun changeShoes(change: (ShoeBox, Long) -> ShoeBox) = changeHistory(upload = true) {
        ShoeStore.change(RunRepository.directory(this), change)
        null
    }

    override fun createReport(run: RunRecord) {
        ReportRunner.start(applicationContext, RunRepository.directory(this), run.id, ServerSync.reporter(this, run.id))
        refresh()
    }

    override fun saveGoal(goal: String) {
        settings.saveGoal(goal)
        ServerSync.request(this)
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
                    tr("Fehlgeschlagen: ${e.message}", "Failed: ${e.message}")
                }
                val loaded = runs.load(recording)
                ReportRunner.load(RunRepository.directory(this@MainActivity))
                WeatherStore.load(RunRepository.directory(this@MainActivity))
                PlaceStore.load(RunRepository.directory(this@MainActivity))
                PlaceStore.prune(RunRepository.directory(this@MainActivity), loaded)
                RatingStore.load(RunRepository.directory(this@MainActivity))
                NameStore.load(RunRepository.directory(this@MainActivity))
                PhotoStore.load(RunRepository.directory(this@MainActivity))
                ShoeStore.load(RunRepository.directory(this@MainActivity))
                message to loaded
            }
            history = loaded
            StreakWidget.update(this@MainActivity, loaded)
            if (upload) ServerSync.request(this@MainActivity)
            refresh()
            fetchMissing()
            message?.let { Toast.makeText(this@MainActivity, it, Toast.LENGTH_LONG).show() }
        }
    }

    /** Steigt, wenn die Uhr oder der Server den Verlauf geändert hat. */
    private fun changes() = WatchFetcher.changes + ServerSync.changes

    private fun count(runs: Int) = if (runs == 1) tr("1 Lauf", "1 run") else tr("$runs Läufe", "$runs runs")

    private fun describe(result: RunRepository.ImportResult) = listOfNotNull(
        tr("Importiert: ${count(result.added)}", "Imported: ${count(result.added)}"),
        tr("Ergänzt: ${count(result.completed)}", "Completed: ${count(result.completed)}").takeIf { result.completed > 0 },
        tr("${result.known} schon vorhanden", "${result.known} already there").takeIf { result.known > 0 },
        tr("${result.unreadable} nicht lesbar", "${result.unreadable} not readable").takeIf { result.unreadable > 0 },
        tr("${result.otherSports} kein Lauf", "${result.otherSports} not a run").takeIf { result.otherSports > 0 },
    ).joinToString(", ")

    private companion object {
        const val EXPORT_ID = "exportId"
        const val INSTALL_AFTER_MS = 3 * 60_000L
        /** Auf „+“ und „−“ tippt man meist mehrmals. */
        const val SETTINGS_DELAY_MS = 20_000L
    }
}
