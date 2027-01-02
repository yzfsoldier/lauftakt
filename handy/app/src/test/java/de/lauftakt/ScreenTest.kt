package de.lauftakt

import androidx.compose.ui.graphics.asImageBitmap
import de.lauftakt.ui.TrashResult
import de.lauftakt.sync.TrashedRun
import org.junit.After
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.semantics.SemanticsProperties
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import de.lauftakt.shoes.ShoeBox
import de.lauftakt.shoes.Shoe
import de.lauftakt.history.GarminRun
import de.lauftakt.history.RouteLine
import de.lauftakt.history.RunParser
import de.lauftakt.history.RunRecord
import de.lauftakt.map.MapSource
import de.lauftakt.map.MapTile
import de.lauftakt.place.PlaceClient
import de.lauftakt.rating.Feeling
import de.lauftakt.rating.RunRating
import de.lauftakt.report.ReportRunner
import de.lauftakt.report.RunReport
import de.lauftakt.social.Audience
import de.lauftakt.social.Likes
import de.lauftakt.social.MailBlock
import de.lauftakt.social.Notice
import de.lauftakt.social.Notices
import de.lauftakt.social.Privacy
import de.lauftakt.sync.Feed
import de.lauftakt.sync.FeedEntry
import de.lauftakt.sync.FollowChange
import de.lauftakt.sync.People
import de.lauftakt.sync.Person
import de.lauftakt.sync.PersonRuns
import de.lauftakt.ui.AppActions
import de.lauftakt.ui.AppState
import de.lauftakt.ui.LauftaktApp
import de.lauftakt.ui.LauftaktTheme
import de.lauftakt.ui.Phase
import de.lauftakt.ui.RunState
import de.lauftakt.ui.ServerState
import de.lauftakt.ui.SettingsState
import de.lauftakt.ui.formatKm
import de.lauftakt.ui.ShareResult
import de.lauftakt.sync.RemoteProfile
import de.lauftakt.sync.SeenRow
import de.lauftakt.sync.SharedLink
import de.lauftakt.ui.Answer
import de.lauftakt.ui.SeenRun
import de.lauftakt.weather.Sky
import de.lauftakt.ui.StatsScreen
import de.lauftakt.ui.UpdateState
import de.lauftakt.ui.SyncPreview
import de.lauftakt.ui.WeatherIcon
import de.lauftakt.ui.formatPace
import de.lauftakt.weather.Weather
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** Bedient die Bildschirme und legt Bilder davon unter build/screens ab. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi", application = android.app.Application::class)
class ScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val calls = mutableListOf<String>()
    private val actions = object : AppActions {
        override fun startOrStop() { calls += "startOrStop" }
        override fun toggleMute() { calls += "toggleMute" }
        override fun changePace(steps: Int) { calls += "pace $steps" }
        override fun changeCadence(steps: Int) { calls += "cadence $steps" }
        override fun setVolume(value: Int) { calls += "volume" }
        override fun setLanguage(code: String) { calls += "language $code" }
        override fun setSpeech(on: Boolean) { calls += "speech $on" }
        override fun setAutoStart(on: Boolean) { calls += "autoStart $on" }
        override fun openBatterySettings() { calls += "battery" }
        override fun setWatchFetch(on: Boolean) { calls += "watchFetch $on" }
        override fun fetchFromWatch() { calls += "fetch" }
        override fun setLiveDirect(on: Boolean) { calls += "liveDirect $on" }
        override fun shareLiveProtocol() { calls += "protocol" }
        override fun setAutoUpdate(on: Boolean) { calls += "autoUpdate $on" }
        override fun checkForUpdate() { calls += "check" }
        override fun installUpdate() { calls += "install" }
        override fun loginToServer(address: String) { calls += "login $address" }
        override fun checkServer() { calls += "checkServer" }
        override fun confirmSync() { calls += "confirmSync" }
        override fun syncRuns() { calls += "upload" }
        override fun leaveServer() { calls += "leave" }
        override fun restoreBackup() { calls += "restore" }
        override fun watchValues(on: Boolean) { calls += "values $on" }
        override fun loadHistory() { calls += "history" }
        override fun importRuns() { calls += "import" }
        override fun exportRun(run: RunRecord) { calls += "export ${run.id}" }
        override fun exportAll() { calls += "exportAll" }
        override fun deleteRun(id: Long) { calls += "delete $id" }
        override fun createReport(run: RunRecord) { calls += "report ${run.id}" }
        override fun setPlaces(on: Boolean) { calls += "places $on" }
        override fun setWeather(on: Boolean) { calls += "weather $on" }
        override fun setDarkMap(on: Boolean) { calls += "darkMap $on" }
        override fun setMap(on: Boolean) { calls += "map $on" }
        override suspend fun mapTile(source: MapSource, tile: MapTile): ImageBitmap? {
            sources += source
            return tileImage(tile)
        }
        override suspend fun sharedLink(id: Long) = ShareResult(link)
        override suspend fun shareRun(id: Long, hideEnds: Boolean): ShareResult {
            calls += "share $hideEnds"
            if (shareError.isNotEmpty()) return ShareResult(null, shareError)
            link = SharedLink("https://lauf.example.de/shared/abc", hideEnds, 1_798_811_000_000, 48)
            return ShareResult(link)
        }
        override suspend fun unshareRun(id: Long): ShareResult { calls += "unshare"; link = SharedLink(hours = 48); return ShareResult(link) }
        override suspend fun saveName(firstName: String, lastName: String): String { calls += "name $firstName $lastName"; return shareError }
        override suspend fun saveTimezone(timezone: String): String { calls += "zone $timezone"; return shareError }
        override suspend fun savePrivacy(runs: Audience?, open: Boolean?, picture: Audience?, bio: Audience?): String { calls += "privacy $runs $open" + (if (picture != null) " $picture" else "") + if (bio != null) " bio $bio" else ""; return shareError }
        override suspend fun saveBio(bio: String): String { calls += "bio '$bio'"; return shareError }
        override suspend fun personPicture(person: Long): ImageBitmap? { calls += "picture $person"; return Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff3377aa.toInt()) }.asImageBitmap() }
        override suspend fun savePicture(picture: android.net.Uri) = ""
        override suspend fun removePicture(): String { calls += "remove picture"; return "" }
        override suspend fun profilePicture(version: Long): ImageBitmap? = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff3377aa.toInt()) }.asImageBitmap()
        override suspend fun saveFollowNotice(notice: Notice): String { calls += "notice $notice"; return shareError }
        override fun openNotificationSettings() { calls += "allow" }
        override suspend fun people() = Answer(people.takeIf { shareError.isEmpty() }, shareError)
        override suspend fun findPeople(text: String) = Answer(listOf(CARLA).filter { text in it.username })
        override suspend fun person(id: Long) = Answer(PersonRuns(BERT, seenRuns))
        override suspend fun changeFollow(id: Long, change: FollowChange): String { calls += "$change $id"; return "" }
        override suspend fun seenRun(person: Long, run: Long): Answer<SeenRun> {
            val record = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
            val photo = de.lauftakt.photo.Photo(record.id, "1-0123456789abcdef")
            return Answer(SeenRun(record, "Berts Runde", null, listOf(photo), mapOf(photo to "Oben angekommen"), seenLikes))
        }
        override suspend fun feed(before: Long?): Answer<Feed> { calls += "feed $before"; return if (shareError.isEmpty()) Answer(feedPage(before)) else Answer(null, shareError) }
        override suspend fun like(person: Long, run: Long, on: Boolean): Answer<Likes> { calls += "like $person $on"; return if (shareError.isEmpty()) Answer(Likes(if (on) 3 else 2, on)) else Answer(null, shareError) }
        override suspend fun seenPhoto(person: Long, photo: de.lauftakt.photo.Photo, side: Int): ImageBitmap? { calls += "theirs $person"; return Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff3377aa.toInt()) }.asImageBitmap() }
        override suspend fun trash(): TrashResult = TrashResult(trashed.takeIf { shareError.isEmpty() }, shareError)
        override suspend fun restoreRun(id: Long): TrashResult { calls += "restore run $id"; trashed = trashed.filter { it.id != id }; return trash() }
        override suspend fun purgeRun(id: Long): TrashResult { calls += "purge run $id"; trashed = trashed.filter { it.id != id }; return trash() }
        override fun sendLink(url: String) { calls += "send $url" }
        override fun saveShoe(shoe: Shoe, active: Boolean) { calls += "shoe ${shoe.label} ${shoe.startM} $active" }
        override fun deleteShoe(id: String) { calls += "delete shoe $id" }
        override fun chooseShoe(runId: Long, shoe: String?) { calls += "choose $shoe" }
        override fun addPhotos(runId: Long, pictures: List<android.net.Uri>) { calls += "photos ${pictures.size}" }
        override fun deletePhoto(photo: de.lauftakt.photo.Photo) { calls += "delete photo ${photo.id}" }
        override fun describePhoto(photo: de.lauftakt.photo.Photo, caption: String) { calls += "describe ${photo.id[0]} '$caption'" }
        override suspend fun photo(photo: de.lauftakt.photo.Photo, side: Int): ImageBitmap? =
            Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(if (photo.id[0] == '1') 0xff3377aa.toInt() else 0xffaa7733.toInt()) }.asImageBitmap()
        override fun renameRun(id: Long, name: String) { calls += "rename '$name'" }
        override fun saveRating(id: Long, rating: RunRating) { calls += "rate $rating" }
        override fun openRun(id: Long) { calls += "open $id" }
        override fun runOpened() { calls += "opened" }
        override fun saveGoal(goal: String) { calls += "goal $goal" }
    }
    /** Ersetzt den Abruf aus dem Internet. */
    private val sources = mutableSetOf<MapSource>()
    private var tileImage: (MapTile) -> ImageBitmap? = { null }
    private var link = SharedLink(hours = 48)
    private var shareError = ""
    private var people = People(requests = listOf(CARLA), following = listOf(BERT))
    private var seenRuns: List<SeenRow>? = listOf(SeenRow(1_798_638_120_000, "Berts Runde", 5210, 1_700_000, 326, likes = 2, route = RouteLine.encode(RouteLine.of(RunParser.parse(RunSamples.sensorRun().lineSequence())!!))))
    private var feedPage: (Long?) -> Feed = { Feed(emptyList()) }
    private var seenLikes: Likes? = Likes(2, false)
    private var trashed = listOf(TrashedRun(1_798_638_120_000, "Nachmittagslauf", 5210, 1_801_230_000_000), TrashedRun(1_798_400_000_000, "Morgenlauf", 10_030, 1_800_990_000_000))
    private val idle = AppState(
        Phase.STANDBY, "Bereit, wartet auf Lauf mit Forerunner 570 (verbunden)", 330,
        settings = SettingsState(autoStart = true, batteryRestricted = true), version = "Test",
    )
    private val running = idle.copy(
        phase = Phase.RUNNING, status = "Empfange Daten",
        run = RunState(
            318, 330f / 318 - 1, 160, cadence = 165, heartRate = 152, distanceM = 4210,
            lastCue = "Etwas langsamer. Folge dem Takt.",
        ),
        diagnostics = listOf("Empfangen" to "1840", "Verloren" to "0"),
    )

    private fun show(state: AppState, dark: Boolean = true) =
        compose.setContent { LauftaktTheme(dark) { LauftaktApp(state, actions) } }

    private fun save(name: String) {
        compose.waitForIdle()
        compose.runOnUiThread {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File("build/screens").mkdirs()
            File("build/screens/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun idleScreenStartsAndChangesPace() {
        show(idle)
        save("bereit-dunkel")
        compose.onNodeWithText("5:30").assertIsDisplayed()
        compose.onNodeWithContentDescription("Zieltempo erhöhen").performClick()
        compose.onNodeWithContentDescription("Zieltempo verringern").performClick()
        compose.onNodeWithText("Jetzt starten").performClick()
        assertEquals(listOf("pace 1", "pace -1", "startOrStop"), calls)
    }

    @After fun resetLanguage() { Lang.default = Language.GERMAN }

    @Test @Config(qualifiers = "w360dp-h4200dp-xhdpi") fun everythingIsShownInEnglish() {
        Lang.default = Language.ENGLISH
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        show(running.copy(status = "Receiving data", run = running.run!!.copy(lastCue = "On pace."), history = listOf(run), diagnostics = emptyList()), dark = false)
        compose.onNodeWithText("12 s per km too fast").assertIsDisplayed()
        compose.onNodeWithText("4.21").assertExists()
        save("english_run")
        fun noGerman() {
            val german = compose.onAllNodes(hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
                .flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() } }.map { it.text }
                .filter { text -> text != "Deutsch" && Regex("[äöüßÄÖÜ„]|\\b(der|die|das|und|nicht|Lauf|Läufe)\\b").containsMatchIn(text) }
            assertEquals(emptyList<String>(), german)
        }
        noGerman()
        for (page in listOf("History", "Statistics", "Settings")) {
            compose.onAllNodesWithText(page).onLast().performClick()
            save("english_${page.lowercase()}")
            noGerman()
        }
        compose.onNodeWithText("Open").performClick()
        compose.onNodeWithText("Add shoes").assertIsDisplayed()
        noGerman()
        compose.onNodeWithContentDescription("Back to the settings").performClick()
        compose.onNodeWithText("Same as the phone").assertIsSelected()
        compose.onNodeWithText("Deutsch").performClick()
        assertEquals("language de", calls.last())
        compose.onAllNodesWithText("History").onLast().performClick()
        compose.onNodeWithText("Afternoon run").performClick()
        save("english_run_page")
        noGerman()
    }

    @Test fun runningScreenShowsDeviationAndStops() {
        show(running)
        save("lauf-dunkel")
        compose.onNodeWithText("5:18").assertIsDisplayed()
        compose.onNodeWithText("12 s pro km zu schnell").assertIsDisplayed()
        compose.onNodeWithText("4,21").assertExists()
        compose.onNodeWithText("152").assertIsDisplayed()
        compose.onNodeWithText("Ton aus").performClick()
        compose.onNodeWithText("Stopp").performClick()
        assertEquals(listOf("toggleMute", "startOrStop"), calls)
    }

    @Test fun waitingForWatchShowsStatus() {
        show(idle.copy(phase = Phase.WAITING, status = "Keine Uhr in Garmin Connect gefunden", run = RunState(beat = 163, watchOutdated = true)))
        save("warten-dunkel")
        compose.onNodeWithText("Keine Uhr in Garmin Connect gefunden").assertIsDisplayed()
        compose.onNodeWithText("Für alle Messwerte braucht", substring = true).assertExists()
    }

    @Test fun onTargetInLightTheme() {
        show(running.copy(run = running.run!!.copy(paceSeconds = 334, deviation = 330f / 334 - 1)), dark = false)
        save("lauf-hell")
        compose.onNodeWithText("Tempo passt").assertIsDisplayed()
    }

    @Test fun settingsCanBeChanged() {
        show(running, dark = false)
        compose.onNodeWithText("Einstellungen").performClick()
        save("einstellungen-hell")
        compose.onNodeWithText("Mit dem Lauf starten").performClick()
        compose.onNodeWithText("App-Einstellungen öffnen").performClick()
        compose.onNodeWithText("Ansagen").performScrollTo().performClick()
        compose.onNodeWithText("Öffnen").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Schrittfrequenz erhöhen").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Zurück zu den Einstellungen").performClick()
        compose.onNodeWithText("Sichern").performScrollTo().performClick()
        compose.onNodeWithText("Importieren").performClick()
        save("einstellungen-unten")
        compose.onNodeWithText("Messwerte anzeigen").performScrollTo().performClick()
        compose.onNodeWithText("1840").performScrollTo().assertIsDisplayed()
        assertEquals(listOf("autoStart false", "battery", "speech false", "cadence 1", "exportAll", "import", "values true"), calls)
    }

    @Test fun historyOpensRunAndReturns() {
        // Drei Kilometer mit Ziel 5:30, der zweite schneller.
        val lines = sequenceOf(RunSamples.HEADER) + RunSamples.run(3000) { if (it in 1000..2000) 3.3 else 3.0 }
        val runs = listOf(RunParser.parse(lines)!!, RunParser.parse(RunSamples.file(100, 1_000_000).lineSequence())!!)
        show(idle.copy(history = runs))
        compose.onNodeWithText("Verlauf").performClick()
        save("verlauf-dunkel")
        compose.onNodeWithText("1 Aufzeichnung unter 200 m ausgeblendet").assertIsDisplayed()
        compose.onNodeWithText("3,00 km").performClick()
        compose.onNodeWithContentDescription("Diagramm Tempo über 3,00 km").performScrollTo().performTouchInput { click(center) }
        compose.onNodeWithText("Bei 1,", substring = true).assertExists()
        save("lauf-details-dunkel")
        compose.onNodeWithContentDescription("Diagramm Puls über 3,00 km").performScrollTo().performTouchInput { click(center) }
        compose.onNodeWithText("km: 150 Schläge/min", substring = true).assertExists()
        save("lauf-details-puls")
        compose.onNodeWithText("5:03 min/km").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Zurück zum Verlauf").performScrollTo().performClick()
        compose.onNodeWithText("3,00 km").assertIsDisplayed()
        assertEquals(listOf("history"), calls)
    }

    @Test @Config(qualifiers = "w360dp-h2600dp-xhdpi")
    fun sensorsAppearInDetails() {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        val weather = Weather(9.6, 6.0, 72, 0.4, 61, 16.5, 36.4, 230)
        show(idle.copy(history = listOf(run), weather = mapOf(run.id to weather)), dark = false)
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("10 °C").assertExists()
        compose.onNodeWithContentDescription("Leichter Regen").assertIsDisplayed()
        save("verlauf-wetter")
        compose.onNodeWithText("1,80 km").performClick()
        compose.onNodeWithContentDescription("Leichter Regen").assertExists()
        save("lauf-details-sensoren")
        compose.onNodeWithContentDescription("Diagramm Höhe über 1,80 km").assertExists()
        compose.onNodeWithText("Gestrichelt: Ø ${formatPace(run.paceSeconds)} min/km").assertExists()
        compose.onNodeWithText("Gestrichelt: Ø ${run.heartRate} Schläge/min").assertExists()
        compose.onNodeWithText("Gestrichelt: Ø 69 m").assertExists()
        // Tempo und Puls, nicht aber das Höhendiagramm selbst.
        assertEquals(2, compose.onAllNodesWithText("Grau: Höhenprofil, 5", substring = true).fetchSemanticsNodes().size)
        compose.onNodeWithContentDescription("Diagramm Puls über 1,80 km").performScrollTo().performTouchInput { click(centerLeft + androidx.compose.ui.geometry.Offset(width * 0.3f, 0f)) }
        compose.onNodeWithText("Grau: Höhenprofil, hier +4 % Steigung").assertExists()
        save("puls-mit-steigung")
        compose.onNodeWithContentDescription("Karte der Strecke").assertExists()
        compose.onNodeWithText("© OpenStreetMap-Mitwirkende").assertExists()
        compose.onNodeWithText("Die Karte ist unvollständig", substring = true).assertExists()
        compose.onNodeWithText("250 W").assertExists()
        compose.onNodeWithText("Leichter Regen").assertExists()
        compose.onNodeWithText("0,4 mm/h").assertExists()
        compose.onNodeWithText("aus Südwest").assertExists()
        compose.onNodeWithText("Gegenwind").assertExists()
        compose.onNodeWithText("Open-Meteo.com", substring = true).assertExists()
        compose.onNodeWithText("100 kcal").assertExists()
    }

    @Test @Config(qualifiers = "w360dp-h2600dp-xhdpi")
    fun mapLoadsVisibleTilesOnce() {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        val loaded = mutableListOf<MapTile>()
        tileImage = { loaded += it; ImageBitmap(256, 256) }
        show(idle.copy(history = listOf(run)))
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithContentDescription("Karte der Strecke", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("© OpenStreetMap-Mitwirkende", substring = true).assertExists()
        assertTrue("${loaded.size} Kacheln in der Liste", loaded.size in 1..12)
        assertEquals(loaded.distinct(), loaded)
        loaded.clear()
        compose.onNodeWithText("1,80 km").performClick()
        compose.waitForIdle()
        assertTrue("${loaded.size} Kacheln", loaded.size in 1..25)
        assertEquals(loaded.distinct(), loaded)
        assertEquals(setOf(MapSource.OPENSTREETMAP), sources)
        compose.onNodeWithText("Die Karte ist unvollständig", substring = true).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w360dp-h2600dp-xhdpi")
    fun outlineNeedsNoTilesWhenMapIsOff() {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        tileImage = { throw AssertionError("Kachel trotz abgeschalteter Karte") }
        show(idle.copy(history = listOf(run), settings = SettingsState(map = false)), dark = false)
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithContentDescription("Umriss der Strecke", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("1,80 km").performClick()
        compose.onNodeWithContentDescription("Umriss der Strecke").assertExists()
        compose.onNodeWithText("Ziel 5:30").assertExists()
        compose.onNodeWithText("5:00 schneller").assertExists()
        compose.onNodeWithText("© OpenStreetMap-Mitwirkende").assertDoesNotExist()
        save("strecke-ohne-karte")
        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("Strecken auf einer Karte zeigen").performScrollTo().performClick()
        assertEquals("map true", calls.last())
    }

    /** Kachel mit Rand, damit die Karte auf den Bildern zu erkennen ist. */
    private fun gridTile() = ImageBitmap(256, 256).also { image ->
        val canvas = androidx.compose.ui.graphics.Canvas(image)
        val paint = androidx.compose.ui.graphics.Paint()
        paint.color = androidx.compose.ui.graphics.Color(0xFFD9E3D2)
        canvas.drawRect(0f, 0f, 256f, 256f, paint)
        paint.color = androidx.compose.ui.graphics.Color.White
        for (i in 0..3) {
            canvas.drawRect(i * 64f, 0f, i * 64f + 6, 256f, paint)
            canvas.drawRect(0f, i * 64f, 256f, i * 64f + 6, paint)
        }
    }

    @Test @Config(qualifiers = "w360dp-h2600dp-xhdpi")
    fun chartsInDarkTheme() {
        show(idle.copy(history = listOf(RunParser.parse(RunSamples.sensorRun().lineSequence())!!)))
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("1,80 km").performClick()
        compose.onNodeWithText("Grau: Höhenprofil, hier", substring = true).assertDoesNotExist()
        save("diagramme-dunkel")
    }

    @Test fun everySkyHasItsIcon() {
        compose.setContent {
            androidx.compose.foundation.layout.Column {
                for (dark in listOf(false, true)) LauftaktTheme(dark) {
                    androidx.compose.material3.Surface {
                        androidx.compose.foundation.layout.Column {
                            for (day in listOf(true, false)) androidx.compose.foundation.layout.Row {
                                Sky.entries.forEach { WeatherIcon(it, day, "$it $day $dark", 45.dp) }
                            }
                        }
                    }
                }
            }
        }
        save("wetter-symbole")
        compose.onNodeWithContentDescription("THUNDER true false").assertIsDisplayed()
    }

    private fun mapStaysBehind(dark: Boolean) {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        tileImage = { gridTile() }
        show(
            idle.copy(
                history = listOf(run), places = mapOf(PlaceClient.cell(run)!! to "Berlin"),
                weather = mapOf(run.id to Weather(9.6, 6.0, 72, 0.0, 2, 16.5, 36.4, 230)),
            ),
            dark,
        )
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("lauf in Berlin", substring = true).assertIsDisplayed()
        save("verlauf-namen")
        compose.onNodeWithText("1,80 km").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("lauf in Berlin", substring = true).assertIsDisplayed()
        val name = if (dark) "dunkel" else "hell"
        save("karte-hinten-$name")
        val map = compose.onNodeWithContentDescription("Karte der Strecke")
        val before = map.fetchSemanticsNode().boundsInRoot
        val label = compose.onNodeWithText("Distanz").fetchSemanticsNode().boundsInRoot.top
        assertTrue("Karte füllt die Breite bis oben: $before", before.top == 0f && before.left == 0f)
        compose.onRoot().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.45f) }
        compose.waitForIdle()
        save("karte-halb-$name")
        assertEquals("Karte bleibt stehen", before, map.fetchSemanticsNode().boundsInRoot)
        assertTrue(compose.onNodeWithText("Distanz").fetchSemanticsNode().boundsInRoot.top < label)
        compose.onNodeWithText("Kilometer").performScrollTo()
        compose.waitForIdle()
        save("karte-verdeckt-$name")
        compose.onNodeWithContentDescription("Weitere Optionen").performClick()
        compose.onNodeWithText("Als CSV exportieren").performClick()
        compose.onNodeWithContentDescription("Zurück zum Verlauf").performClick()
        compose.onNodeWithText("1,80 km").assertIsDisplayed()
    }

    @Test fun routeIsDrawnLikeTheRun() {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        tileImage = { gridTile() }
        show(idle.copy(history = listOf(run)), dark = false)
        compose.onNodeWithText("Verlauf").performClick()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("1,80 km").performClick()
        val drawn = ArrayList<Int>()
        fun step(name: String, ms: Long) {
            compose.mainClock.advanceTimeBy(ms)
            save("ablauf-$name")
            val image = android.graphics.BitmapFactory.decodeFile("build/screens/ablauf-$name.png")
            // Nur die Linie ist auf der Testkarte kräftig gefärbt.
            drawn += (0 until image.height / 2).sumOf { y ->
                (0 until image.width).count { x ->
                    val c = image.getPixel(x, y)
                    val parts = listOf(c shr 16 and 255, c shr 8 and 255, c and 255)
                    parts.max() - parts.min() > 80
                }
            }
        }
        step("1", 300)
        step("2", 600)
        step("3", 600)
        step("4", 3000)
        step("5", 3000)
        assertTrue("Linie wächst: $drawn", drawn.take(4).zipWithNext().all { (a, b) -> b > a })
        assertEquals("danach bleibt sie stehen", drawn[3], drawn[4])
        compose.mainClock.autoAdvance = true
    }

    @Test fun mapStaysBehindContentLight() = mapStaysBehind(dark = false)
    @Test fun mapStaysBehindContentDark() = mapStaysBehind(dark = true)

    private fun cartoSource(dark: Boolean, darkMap: Boolean = false) {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        tileImage = { ImageBitmap(512, 512) }
        show(idle.copy(history = listOf(run), settings = SettingsState(carto = true, darkMap = darkMap)), dark)
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("1,80 km").performClick()
        compose.onNodeWithText("© OpenStreetMap-Mitwirkende © CARTO").assertExists()
    }

    @Test fun cartoIsUsedWithKey() {
        cartoSource(dark = false)
        assertEquals(setOf(MapSource.CARTO_LIGHT), sources)
    }

    @Test fun mapStaysLightInDarkThemeByDefault() {
        cartoSource(dark = true)
        assertEquals(setOf(MapSource.CARTO_LIGHT), sources)
        fun lightBar() = androidx.core.view.WindowCompat
            .getInsetsController(compose.activity.window, compose.activity.window.decorView).isAppearanceLightStatusBars
        assertTrue("dunkle Symbole auf heller Karte", lightBar())
        compose.onNodeWithText("Kilometer").performScrollTo()
        compose.waitForIdle()
        assertEquals("helle Symbole auf dunkler Kopfzeile", false, lightBar())
        compose.onNodeWithContentDescription("Zurück zum Verlauf").performClick()
        compose.waitForIdle()
        assertEquals(false, lightBar())
    }

    @Test fun darkMapInTheDarkTheme() {
        cartoSource(dark = true, darkMap = true)
        assertEquals(setOf(MapSource.CARTO_DARK), sources)
    }

    @Test fun darkMapInTheLightTheme() {
        cartoSource(dark = false, darkMap = true)
        assertEquals(setOf(MapSource.CARTO_DARK), sources)
        fun lightBar() = androidx.core.view.WindowCompat
            .getInsetsController(compose.activity.window, compose.activity.window.decorView).isAppearanceLightStatusBars
        assertFalse("helle Symbole auf dunkler Karte", lightBar())
        compose.onNodeWithContentDescription("Zurück zum Verlauf").performClick()
        compose.waitForIdle()
        assertTrue(lightBar())
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun darkMapOnALightPage() {
        tileImage = { gridTile() }
        show(idle.copy(history = listOf(RunParser.parse(RunSamples.sensorRun().lineSequence())!!), settings = SettingsState(darkMap = true)), false)
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("1,80 km").performClick()
        compose.mainClock.advanceTimeBy(6000)
        save("karte_dunkel_im_hellen")
    }

    @Test @Config(qualifiers = "w360dp-h2600dp-xhdpi")
    fun mapKeyComesFromTheServer() {
        var state by mutableStateOf(idle)
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("Lädt Kartenausschnitte von OpenStreetMap", substring = true).assertExists()
        compose.onNodeWithText("CARTO-Schlüssel").assertDoesNotExist()
        state = idle.copy(settings = SettingsState(carto = true))
        compose.onNodeWithText("Lädt Kartenausschnitte von CARTO", substring = true).assertExists()
        compose.onNodeWithText("Den Schlüssel für CARTO liefert dein Server.").assertExists()
        compose.onNodeWithText("Dunkle Karte").performScrollTo().performClick()
        assertEquals("darkMap true", calls.last())
        save("einstellungen-karte")
    }

    private val reportRun = RunParser.parse(RunSamples.file(3000, RunSamples.START).lineSequence())!!
    private val withServer = idle.copy(
        history = listOf(reportRun), settings = SettingsState(serverReports = true),
    )

    private fun openRun(state: AppState, distance: String = "3,00 km") {
        show(state, dark = false)
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText(distance).performClick()
    }

    @Test fun reportIsHiddenWithoutServer() {
        openRun(withServer.copy(settings = SettingsState()))
        compose.onNodeWithText("KI-Bericht").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w360dp-h3600dp-xhdpi")
    fun serverCreatesReports() {
        show(withServer.copy(settings = SettingsState(serverReports = true, goal = "Alt")), dark = false)
        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("Serveradresse").assertDoesNotExist()
        compose.onNodeWithText("API-Schlüssel").assertDoesNotExist()
        save("einstellungen-serverberichte")
        compose.onNodeWithText("Öffnen").performClick()
        compose.onNodeWithText("Dein Ziel").performScrollTo().performTextReplacement("5 km in 25 Minuten ")
        compose.onNodeWithText("Übernehmen").performScrollTo().performClick()
        assertEquals("goal 5 km in 25 Minuten", calls.last())
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("3,00 km").performClick()
        compose.onNodeWithText("Bericht erstellen").performScrollTo().performClick()
        assertEquals("report ${reportRun.id}", calls.last())
    }

    @Test fun reportCanBeRequestedAndShowsError() {
        openRun(withServer.copy(reportJob = ReportRunner.Job(reportRun.id, "Server nicht erreichbar.")))
        compose.onNodeWithText("Server nicht erreichbar.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Bericht erstellen").performScrollTo().performClick()
        assertEquals("report ${reportRun.id}", calls.last())
    }

    @Test
    @Config(qualifiers = "w360dp-h900dp-xhdpi")
    fun watchFetchCanBeTurnedOnAndTriggered() {
        var state by mutableStateOf(idle)
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("Automatisch abrufen").performScrollTo().performClick()
        compose.onNodeWithText("Jetzt abrufen").assertDoesNotExist()
        state = idle.copy(settings = idle.settings.copy(watchFetch = true, watchFetchStatus = "Zuletzt um 14:58: 1 Lauf ergänzt"))
        compose.onNodeWithText("Jetzt abrufen").performScrollTo().performClick()
        save("uhr-abruf")
        state = idle.copy(settings = state.settings.copy(watchFetchBusy = true))
        compose.onNodeWithText("Jetzt abrufen").assertIsNotEnabled()
        assertEquals(listOf("watchFetch true", "fetch"), calls)
    }

    @Test
    @Config(qualifiers = "w360dp-h3200dp-xhdpi")
    fun measurementsAreShownWithoutRun() {
        var state by mutableStateOf(idle.copy(diagnostics = emptyList(), receiving = false))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("Messwerte anzeigen").performScrollTo().performClick()
        compose.onNodeWithText("Öffne auf der Uhr", substring = true).assertExists()
        state = state.copy(settings = state.settings.copy(autoStart = false))
        compose.onNodeWithText("Vor einem Lauf kommen", substring = true).assertExists()
        compose.onNodeWithText("Schalte dafür oben", substring = true).assertExists()
        assertEquals(listOf("values true"), calls)
        state = idle.copy(realtime = emptyList())
        compose.onNodeWithText("Warte auf die ersten Werte …").assertExists()
        state = idle.copy(
            diagnostics = listOf("Letzte Nachricht vor" to "0,4 s", "GPS-Empfang" to "4 von 4"), receiving = true,
            realtime = listOf("Letzter Wert vor" to "0,8 s", "Puls" to "64/min", "Ruhepuls" to "48/min", "Schritte heute" to "8.421 von 10.000", "Atemfrequenz" to "14/min"),
        )
        compose.onNodeWithText("64/min").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Öffne auf der Uhr", substring = true).assertDoesNotExist()
        save("messwerte-ohne-lauf")
        compose.onNodeWithText("Messwerte ausblenden").performClick()
        compose.waitForIdle()
        assertEquals(listOf("values true", "values false"), calls)
    }

    @Test
    @Config(qualifiers = "w360dp-h4200dp-xhdpi")
    fun updatesNeedAKeyAndCanBeInstalled() {
        var state by mutableStateOf(idle)
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("Nach Updates suchen").assertDoesNotExist()
        compose.onNodeWithText("Updates gibt es, wenn die App mit deinem Lauftakt-Server verbunden", substring = true).assertExists()
        compose.onNodeWithText("GitHub-Schlüssel").assertDoesNotExist()
        save("updates-ohne-schluessel")
        state = idle.copy(update = UpdateState(keySet = true, status = "Die App ist aktuell."))
        compose.onNodeWithText("Nach Updates suchen").performClick()
        compose.onNodeWithText("Automatisch aktualisieren").performClick()
        state = idle.copy(update = UpdateState(keySet = true, status = "Version 0.27 ist bereit.", version = "0.27", notes = "- Neues", ready = true))
        compose.onNodeWithText("Version 0.27 installieren").performScrollTo().performClick()
        save("updates")
        assertEquals(listOf("check", "autoUpdate false", "install"), calls)
        compose.onNodeWithText("Nach Updates suchen").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h1400dp-xhdpi")
    fun directLiveDataCanBeTurnedOn() {
        var state by mutableStateOf(idle)
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("Protokoll teilen").assertDoesNotExist()
        compose.onNodeWithText("Ohne Garmin Connect empfangen").performScrollTo().performClick()
        state = idle.copy(settings = idle.settings.copy(liveDirect = true, liveProblem = "Garmin Connect antwortet der Uhr ebenfalls"))
        compose.onNodeWithText("Bis zum nächsten Start", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Protokoll teilen").performScrollTo().performClick()
        save("live-direkt")
        assertEquals(listOf("liveDirect true", "protocol"), calls)
    }

    @Test
    @Config(qualifiers = "w360dp-h2600dp-xhdpi")
    fun runningFormIsShownWithCharts() {
        val run = RunParser.parse(GarminRun.read(FitSamples.fit(form = true)).toCsv().lineSequence())!!
        openRun(idle.copy(history = listOf(run)), "1,80 km")
        compose.onNodeWithText("Bodenkontaktzeit").performScrollTo().assertIsDisplayed()
        save("laufwerte")
        compose.onNodeWithText("Vertikal").performClick()
        compose.onNodeWithText("Auf und Ab in cm").assertExists()
        save("laufwerte-vertikal")
        compose.onNodeWithText("Schritt").performClick()
        compose.onNodeWithText("Meter je Schritt").assertExists()
    }

    @Test @Config(qualifiers = "w360dp-h4200dp-xhdpi")
    fun serverIsConnectedStepByStep() {
        var state by mutableStateOf(idle)
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("Im Browser anmelden").assertIsNotEnabled()
        compose.onNodeWithText("Adresse des Servers").performTextReplacement("lauf.example.de")
        compose.onNodeWithText("Im Browser anmelden").performClick()
        save("server_anmelden")
        state = idle.copy(server = ServerState("lauf.example.de", "anna", preview = SyncPreview(12, 3, 1, 2, 1, 30, "bert auf lauf.example.de"), backup = true))
        compose.onNodeWithText("Achtung: Bisher war", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Abgleich starten").performClick()
        save("server_vorschau")
        state = idle.copy(server = ServerState("lauf.example.de", "anna", true, status = "Zuletzt um 14:58: 12 Läufe hochgeladen", backup = true))
        compose.onNodeWithText("Abgleich einrichten").performClick()
        save("server_nur_hochladen")
        state = state.copy(server = state.server.copy(twoWay = true, status = "Zuletzt um 14:58: 12 Läufe hochgeladen, 3 Läufe geholt"))
        compose.onNodeWithText("Abgleich einrichten").assertDoesNotExist()
        compose.onNodeWithText("Jetzt abgleichen").performClick()
        compose.onNodeWithText("Sicherung von der Einrichtung einlesen").performClick()
        compose.onNodeWithText("Abmelden").performClick()
        save("server_verbunden")
        state = state.copy(server = state.server.copy(busy = true))
        compose.onNodeWithText("Abmelden").assertIsNotEnabled()
        assertEquals(listOf("login lauf.example.de", "confirmSync", "checkServer", "upload", "restore", "leave"), calls.filterNot { it == "history" })
    }

    @Test fun missingWeatherIsExplainedOnlyWithPosition() {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        show(idle.copy(history = listOf(run)))
        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("Wetter zu Läufen abrufen").performScrollTo().performClick()
        assertEquals("weather false", calls.last())
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("1,80 km").performClick()
        compose.onNodeWithText("Noch nicht abgerufen.", substring = true).assertExists()
    }

    @Test fun runsWithoutPositionShowNoWeather() {
        openRun(withServer)
        compose.onNodeWithText("Wetter").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w360dp-h1000dp-xhdpi") fun historyCanBeSearchedAndFiltered() {
        val runs = RunSamples.runs()
        show(idle.copy(history = runs, ratings = mapOf(runs[1].id to RunRating(5, Feeling.GOOD, "Gegenwind am Kanal"))), dark = false)
        compose.onNodeWithText("Verlauf").performClick()
        fun count(text: String) = compose.onNodeWithText(text, substring = true).assertIsDisplayed()
        count("5 Läufe, zusammen")
        compose.onNodeWithText("Zurücksetzen").assertDoesNotExist()
        compose.onNodeWithText("Suche").performTextReplacement("kanal dezember")
        count("1 Lauf von 5, zusammen")
        save("verlauf-suche")
        // Bleibt, wenn man einen Lauf öffnet und zurückkehrt.
        compose.onNodeWithText("6,00 km").performClick()
        compose.onNodeWithContentDescription("Zurück zum Verlauf").performClick()
        count("1 Lauf von 5, zusammen")
        compose.onNodeWithText("kanal dezember").performTextReplacement("xyz")
        compose.onNodeWithText("Kein Lauf passt zu dieser Auswahl.").assertIsDisplayed()
        compose.onNodeWithText("Zurücksetzen").performClick()
        compose.onNodeWithText("Länge ▾").performClick()
        compose.onNodeWithText("unter 5 km").performClick()
        count("1 Lauf von 5, zusammen")
        compose.onNodeWithText("unter 5 km ▾").performClick()
        compose.onNodeWithText("Alle").performClick()
        compose.onNodeWithText("Jahr ▾").performClick()
        compose.onNodeWithText("2026").performClick()
        count("5 Läufe von 5, zusammen")
    }

    @Test @Config(qualifiers = "w360dp-h900dp-xhdpi") fun profileCanBeEdited() {
        var state by mutableStateOf(idle.copy(server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true)))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Einstellungen").performClick()
        fun show(profile: RemoteProfile) { state = state.copy(server = state.server.copy(profile = profile)) }
        show(RemoteProfile("anna"))
        compose.onNodeWithText("Öffnen").performClick()
        compose.onNodeWithText("Schuhe").assertExists()
        compose.onNodeWithText("Entfernen").assertDoesNotExist()
        compose.onNodeWithText("Namen speichern").assertIsNotEnabled()
        compose.onNodeWithText("Vorname (freiwillig)").performTextInput("Anna")
        compose.onNodeWithText("Nachname (freiwillig)").performTextInput("Berg")
        shareError = "Der Server ist gerade nicht erreichbar."
        compose.onNodeWithText("Namen speichern").performClick()
        compose.onNodeWithText(shareError).assertIsDisplayed()
        compose.onNodeWithText("Berg").assertIsDisplayed()
        shareError = ""
        compose.onNodeWithText("Namen speichern").performClick()
        show(RemoteProfile("anna", "Anna", "Berg", 5))
        compose.onNodeWithText("Der Name ist gespeichert.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Dein Profilbild").assertIsDisplayed()
        save("profil")
        compose.onNodeWithText("Entfernen").performClick()
        compose.onNodeWithContentDescription("Zurück zu den Einstellungen").performClick()
        compose.onNodeWithText("Anna").assertIsDisplayed()
        save("profil_einstellungen")
        assertEquals(listOf("name Anna Berg", "name Anna Berg", "remove picture"), calls.filter { "name" in it || "picture" in it })
    }

    @Test @Config(qualifiers = "w360dp-h1000dp-xhdpi") fun peopleAreFoundFollowedAndSeen() {
        var state by mutableStateOf(idle.copy(server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true)))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        // Server vor 0.25
        compose.onNodeWithText("Freunde").assertDoesNotExist()
        state = state.copy(server = state.server.copy(requests = 1))
        compose.onNodeWithContentDescription("1 Anfrage", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Freunde").performClick()
        compose.onNodeWithText("Möchten dir folgen").assertIsDisplayed()
        compose.onNodeWithText("Noch keine.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Profilbild von Bert").assertIsDisplayed()
        compose.onNodeWithContentDescription("Profilbild von Carla").assertDoesNotExist()
        assertEquals(listOf("picture 2"), calls.filter { "picture" in it })
        save("leute")
        compose.onNodeWithText("Annehmen").performClick()
        compose.onNodeWithText("Ablehnen").performClick()
        people = People()
        compose.onNodeWithText("Vorname oder Benutzername").performTextInput("carl")
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("Folgen anfragen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("carl").performTextReplacement("xyz")
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("Niemanden gefunden.").assertIsDisplayed()
        compose.onNodeWithText("Noch niemandem.").assertIsDisplayed()
        assertEquals(listOf("ACCEPT 3", "REMOVE 3", "FOLLOW 3"), calls.filter { it.endsWith(" 3") })
    }

    @Test @Config(qualifiers = "w360dp-h1000dp-xhdpi") fun ownRunsShowWhoLikesThem() {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        show(idle.copy(server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true, likes = mapOf(run.id to listOf("Bert", "Carla", "Dora"))), history = listOf(run)), dark = false)
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("\u2665\uFE0E 3", substring = true).assertExists()
        save("likes_verlauf")
        compose.onNodeWithText("1,80 km").performClick()
        compose.onNodeWithText("Gefällt Bert, Carla und Dora").assertExists()
        compose.onNodeWithText("Gefällt mir").assertDoesNotExist()
        save("likes_lauf")
    }

    private fun lists(dark: Boolean, name: String, settings: SettingsState = SettingsState()) {
        tileImage = { gridTile() }
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        show(idle.copy(settings = settings, server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true, requests = 0), history = listOf(run, run.copy(startedAtMs = run.startedAtMs - 86_400_000, points = run.points.map { it.copy(latitude = null) }))), dark)
        compose.onNodeWithText("Verlauf").performClick()
        compose.onAllNodesWithContentDescription("Karte der Strecke", useUnmergedTree = true).assertCountEquals(1)
        save("liste_$name")
        compose.onNodeWithText("Freunde").performClick()
        compose.onNodeWithText("Bert").performClick()
        compose.onNodeWithContentDescription("Karte der Strecke", useUnmergedTree = true).assertExists()
        save("liste_freund_$name")
        compose.onNodeWithText("Berts Runde").performClick()
        compose.onNodeWithText("Gefällt mir").assertExists()
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun listsShowTheRouteOnAMap() = lists(dark = false, "hell")
    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun listsShowTheRouteOnADarkMap() = lists(dark = true, "dunkel", SettingsState(darkMap = true))
    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun listsShowADarkMapInTheLightTheme() = lists(dark = false, "dunkle_karte", SettingsState(darkMap = true))

    @Test @Config(qualifiers = "w360dp-h1900dp-xhdpi") fun feedShowsOwnRunsAndThoseOfFriends() {
        tileImage = { gridTile() }
        val theirs = seenRuns!!.single().copy(liked = false)
        feedPage = { before ->
            if (before == null) Feed(listOf(FeedEntry(BERT, theirs), FeedEntry(null, theirs.copy(id = 5, name = "Meine Runde", likes = 4, liked = false))), next = 5)
            else Feed(listOf(FeedEntry(BERT, theirs.copy(id = 3, name = "Ganz alt", route = ""))))
        }
        var state by mutableStateOf(idle.copy(server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true, requests = 1, feed = true, profile = RemoteProfile("anna", picture = 3))))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Freunde").performClick()
        compose.onNodeWithText("Berts Runde").assertIsDisplayed()
        compose.onNodeWithText("Du").assertExists()
        compose.onAllNodesWithText("Gefällt mir").assertCountEquals(1)
        compose.onNodeWithText("\u2665\uFE0E 4", substring = true).assertExists()
        save("feed")
        compose.onNodeWithText("Gefällt mir").performClick()
        compose.onNodeWithText("3 Likes").assertExists()
        compose.onNodeWithText("Gefällt mir").assertIsSelected()
        assertEquals("öffnet den Lauf nicht", listOf("like 2 true"), calls.filter { "like" in it })
        compose.onNodeWithText("Ältere Läufe").performClick()
        compose.onNodeWithText("Ganz alt").assertExists()
        compose.onNodeWithText("Ältere Läufe").assertDoesNotExist()
        compose.onNodeWithText("Berts Runde").performClick()
        compose.onNodeWithText("Pulsverlauf").assertExists()
        compose.onNodeWithContentDescription("Zurück").performClick()
        compose.onNodeWithText("Ganz alt").assertExists()
        assertEquals("nicht neu geladen", listOf("feed null", "feed 5"), calls.filter { "feed" in it })
        compose.onNodeWithText("Meine Runde").performClick()
        assertTrue("open 5" in calls)
        compose.onNodeWithText("Freunde (1)").performClick()
        compose.onNodeWithText("Möchten dir folgen").assertIsDisplayed()
        save("feed_freunde")
        compose.onNodeWithText("Feed").performClick()
        compose.onNodeWithText("Berts Runde").assertExists()
        // Tippen auf die Benachrichtigung
        state = state.copy(openFriends = 1)
        compose.onNodeWithText("Möchten dir folgen").assertIsDisplayed()
    }

    @Test fun feedSaysWhatIsWrong() {
        shareError = "Der Server ist gerade nicht erreichbar."
        show(idle.copy(server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true, requests = 0, feed = true)))
        compose.onNodeWithText("Freunde").performClick()
        compose.onNodeWithText(shareError).assertIsDisplayed()
        shareError = ""
        compose.onNodeWithText("Erneut versuchen").performClick()
        compose.onNodeWithText("Hier erscheinen deine Läufe", substring = true).assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w360dp-h3000dp-xhdpi") fun runsOfOthersAreReadOnly() {
        val own = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        show(idle.copy(server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true, sharing = true, requests = 0), history = listOf(own), ratings = mapOf(own.id to RunRating(7, note = "Meine Notiz"))), dark = false)
        compose.onNodeWithText("Freunde").performClick()
        compose.onNodeWithText("Bert").performClick()
        compose.onNodeWithText("@bert · folgt dir").assertIsDisplayed()
        compose.onNodeWithText("Am liebsten im Wald", substring = true).assertIsDisplayed()
        save("leute_person")
        compose.onNodeWithText("Berts Runde").performClick()
        compose.onNodeWithText("1,80").assertExists()
        compose.onNodeWithText("2 Likes").assertExists()
        compose.onNodeWithText("Gefällt mir").assertIsNotSelected().performClick()
        compose.onNodeWithText("3 Likes").assertExists()
        compose.onNodeWithText("Gefällt mir").assertIsSelected()
        shareError = "Der Server ist gerade nicht erreichbar."
        compose.onNodeWithText("Gefällt mir").performClick()
        compose.onNodeWithText(shareError).assertExists()
        compose.onNodeWithText("Gefällt mir").assertIsSelected()
        shareError = ""
        compose.onNodeWithText("Gefällt mir").performClick()
        compose.onNodeWithText("2 Likes").assertExists()
        compose.onNodeWithText("Gefällt mir").performClick()
        assertEquals(listOf("like 2 true", "like 2 false", "like 2 false", "like 2 true"), calls.filter { "like" in it })
        compose.onNodeWithText("Pulsverlauf").assertExists()
        compose.onNodeWithText("Oben angekommen").assertExists()
        for (own in listOf("Meine Notiz", "Deine Bewertung", "KI-Bericht", "Schuh", "Bilder hinzufügen")) compose.onNodeWithText(own, substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Weitere Optionen").assertDoesNotExist()
        save("leute_lauf")
        compose.onNodeWithContentDescription("Bild 1 von 1").performClick()
        compose.onNodeWithText("Schließen").assertExists()
        compose.onNodeWithText("Beschreiben").assertDoesNotExist()
        compose.onNodeWithText("Löschen").assertDoesNotExist()
        compose.onNodeWithText("Schließen").performClick()
        assertTrue("theirs 2" in calls)
        // Server vor 0.28
        compose.onNodeWithContentDescription("Zurück").performClick()
        seenLikes = null
        compose.onNodeWithText("Berts Runde").performClick()
        compose.onNodeWithText("Gefällt mir").assertDoesNotExist()
        seenRuns = null
        compose.onNodeWithContentDescription("Zurück").performClick()
        compose.onNodeWithText("Diese Läufe sind privat.").assertIsDisplayed()
        compose.onNodeWithText("Nicht mehr folgen").performClick()
        compose.onNodeWithContentDescription("Zurück zu den Freunden").performClick()
        compose.onNodeWithText("Du folgst").assertIsDisplayed()
        assertEquals("UNFOLLOW 2", calls.last { "FOLLOW" in it })
    }

    @Test @Config(qualifiers = "w360dp-h2300dp-xhdpi") fun privacyAppliesAtOnce() {
        var state by mutableStateOf(idle.copy(server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true, profile = RemoteProfile("anna"))))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("Öffnen").performClick()
        // Server vor 0.25
        compose.onNodeWithText("Privatsphäre").assertDoesNotExist()
        fun show(privacy: Privacy) { state = state.copy(server = state.server.copy(profile = RemoteProfile("anna", privacy = privacy))) }
        // Server 0.25
        show(Privacy(picture = null, bio = null))
        compose.onNodeWithText("Wer kann meine Bio lesen?").assertDoesNotExist()
        compose.onNodeWithText("Bio").assertDoesNotExist()
        compose.onNodeWithText("Nur du siehst es.", substring = true).assertExists()
        compose.onNodeWithText("Wer kann mein Profilbild sehen?").assertDoesNotExist()
        compose.onNodeWithText("Nur ich").assertIsSelected().performClick()
        compose.onNodeWithText("Privates Konto").assertIsSelected()
        compose.onNodeWithText("Follower").performClick()
        compose.onNodeWithText("Offenes Konto").performClick()
        shareError = "Der Server ist gerade nicht erreichbar."
        compose.onNodeWithText("Alle").performClick()
        compose.onNodeWithText(shareError).assertIsDisplayed()
        compose.onNodeWithText("Nur ich").assertIsSelected()
        compose.onNodeWithText("Dein Konto ist offen", substring = true).assertDoesNotExist()
        show(Privacy(Audience.FOLLOWERS, open = true, picture = Audience.ME))
        compose.onAllNodesWithText("Follower")[0].assertIsSelected()
        compose.onAllNodesWithText("Nur ich")[1].assertIsSelected()
        compose.onNodeWithText("Nur du siehst es.", substring = true).assertDoesNotExist()
        compose.onAllNodesWithText("Alle")[1].performClick()
        compose.onAllNodesWithText("Alle")[2].performClick()
        compose.onNodeWithText("Dein Konto ist offen", substring = true).assertIsDisplayed()
        save("privatsphaere")
        assertEquals(listOf("privacy FOLLOWERS null", "privacy null true", "privacy EVERYONE null", "privacy null null EVERYONE", "privacy null null bio EVERYONE"), calls.filter { "privacy" in it })
    }

    @Test @Config(qualifiers = "w360dp-h1900dp-xhdpi") fun bioIsWrittenInTheProfile() {
        var state by mutableStateOf(idle.copy(server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true, profile = RemoteProfile("anna", privacy = Privacy(), bio = "Läuft gern"))))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("Öffnen").performClick()
        compose.onNodeWithText("10 / 150").assertExists()
        compose.onNodeWithText("Bio speichern").assertIsNotEnabled()
        compose.onNodeWithText("Läuft gern").performTextReplacement("x".repeat(151))
        compose.onNodeWithText("10 / 150").assertExists()
        compose.onNodeWithText("Läuft gern").performTextReplacement("Läuft gern\nim Wald")
        shareError = "Der Server ist gerade nicht erreichbar."
        compose.onNodeWithText("Bio speichern").performClick()
        compose.onNodeWithText(shareError).assertExists()
        shareError = ""
        compose.onNodeWithText("Bio speichern").performClick()
        state = state.copy(server = state.server.copy(profile = state.server.profile!!.copy(bio = "Läuft gern\nim Wald")))
        compose.onNodeWithText("Die Bio ist gespeichert.").assertExists()
        compose.onNodeWithText("Wer kann meine Bio lesen?").assertExists()
        save("bio")
        assertEquals(List(2) { "bio 'Läuft gern\nim Wald'" }, calls.filter { it.startsWith("bio") })
    }

    @Test @Config(qualifiers = "w360dp-h1900dp-xhdpi") fun noticesAreChosenInTheProfile() {
        var state by mutableStateOf(idle.copy(server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true, requests = 1, profile = RemoteProfile("anna"))))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Einstellungen").performClick()
        assertEquals(0, calls.count { it == "upload" })
        compose.onNodeWithText("Öffnen").performClick()
        compose.waitForIdle()
        assertEquals("gleicht beim Öffnen einmal ab", 1, calls.count { it == "upload" })
        // Server vor 0.26
        compose.onNodeWithText("Benachrichtigungen").assertDoesNotExist()
        fun show(notices: Notices, silenced: Boolean = false) { state = state.copy(server = state.server.copy(notices = notices), settings = state.settings.copy(silenced = silenced)) }
        show(Notices(blocked = MailBlock.ADDRESS), silenced = true)
        compose.onNodeWithText("App-Benachrichtigung").assertIsSelected()
        compose.onNodeWithText("E-Mail").assertIsNotEnabled()
        compose.onNodeWithText("App und E-Mail").assertIsNotEnabled()
        assertEquals(2, compose.onAllNodesWithText("Hinterlege dafür", substring = true).fetchSemanticsNodes().size)
        compose.onNodeWithText("In Android erlauben").performClick()
        save("benachrichtigungen")
        show(Notices(address = "anna@example.de"))
        compose.onNodeWithText("In Android erlauben").assertDoesNotExist()
        compose.onNodeWithText("An anna@example.de").assertExists()
        compose.onNodeWithText("E-Mail").performClick()
        compose.onNodeWithText("App und E-Mail").performClick()
        compose.onNodeWithText("Aus").performClick()
        assertEquals(listOf("allow", "notice EMAIL", "notice BOTH", "notice OFF"), calls.filter { "notice" in it || it == "allow" })
        state = state.copy(openFriends = 1)
        compose.onNodeWithText("Freunde finden").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w360dp-h2200dp-xhdpi") fun timezoneOfTheAccountCanBeChanged() {
        var state by mutableStateOf(idle.copy(server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true, profile = RemoteProfile("anna"))))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("Öffnen").performClick()
        // Server vor 0.14
        compose.onNodeWithText("Zeitzone").assertDoesNotExist()
        state = state.copy(server = state.server.copy(profile = RemoteProfile("anna", timezone = "America/New_York")))
        compose.onNodeWithText("America/New York").assertIsDisplayed()
        compose.onNodeWithText("Zeitzone ändern").performClick()
        compose.onNodeWithText("(dieses Handy)", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Suchen, etwa Berlin").performTextInput("europe/")
        compose.onNodeWithText("weitere, bitte genauer suchen", substring = true).assertIsDisplayed()
        save("profil_zeitzone")
        compose.onNodeWithText("europe/").performTextReplacement("xyz")
        compose.onNodeWithText("Nichts gefunden", substring = true).assertIsDisplayed()
        compose.onNodeWithText("xyz").performTextReplacement("berlin")
        shareError = "Der Server ist gerade nicht erreichbar."
        compose.onNodeWithText("Europe/Berlin", substring = true).performClick()
        compose.onNodeWithText(shareError).assertIsDisplayed()
        shareError = ""
        compose.onNodeWithText("Europe/Berlin", substring = true).performClick()
        compose.onNodeWithText("Zeitzone ändern").assertIsDisplayed()
        assertEquals(listOf("zone Europe/Berlin", "zone Europe/Berlin"), calls.filter { "zone" in it })
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun trashRestoresAndDeletes() {
        var state by mutableStateOf(idle.copy(history = emptyList()))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("Papierkorb").assertDoesNotExist()
        state = state.copy(server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true, trash = true))
        shareError = "Der Server ist gerade nicht erreichbar."
        compose.onNodeWithText("Papierkorb").performClick()
        compose.onNodeWithText(shareError).assertIsDisplayed()
        shareError = ""
        compose.onNodeWithText("Erneut versuchen").performClick()
        compose.onNodeWithText("Morgenlauf").assertIsDisplayed()
        save("papierkorb")
        compose.onAllNodesWithText("Wiederherstellen")[0].performClick()
        compose.onNodeWithText("Nachmittagslauf").assertDoesNotExist()
        compose.onNodeWithText("Endgültig löschen").performClick()
        compose.onNodeWithText("Abbrechen").performClick()
        compose.onNodeWithText("Endgültig löschen").performClick()
        compose.onNodeWithText("Löschen").performClick()
        compose.onNodeWithText("Der Papierkorb ist leer.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Zurück zum Verlauf").performClick()
        compose.onNodeWithText("Noch keine Läufe").assertIsDisplayed()
        assertEquals(listOf("restore run 1798638120000", "purge run 1798400000000"), calls.filter { " run " in it })
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun runCanBeShared() {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        var state by mutableStateOf(idle.copy(history = listOf(run), settings = SettingsState(map = false)))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Verlauf").performClick()
        state = state.copy(openRun = run.id)
        compose.onNodeWithContentDescription("Weitere Optionen").performClick()
        compose.onNodeWithText("Link teilen").assertDoesNotExist()
        state = state.copy(server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true, sharing = true))
        compose.onNodeWithText("Link teilen").performClick()
        shareError = "Der Server ist gerade nicht erreichbar."
        compose.onNodeWithText("Link erstellen").performClick()
        compose.onNodeWithText(shareError).assertIsDisplayed()
        shareError = ""
        compose.onNodeWithText("Der Link gilt 48 Stunden.").assertIsDisplayed()
        compose.onNodeWithText("Start und Ziel verbergen").performClick()
        compose.onNodeWithText("Link erstellen").performClick()
        compose.waitForIdle()
        org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView.let { view ->
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            compose.runOnUiThread { view.draw(Canvas(picture)) }
            File("build/screens").apply { mkdirs() }.resolve("teilen.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        compose.onNodeWithText("Der Link gilt bis ", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Link senden").performClick()
        compose.onNodeWithText("Start und Ziel verbergen").performClick()
        compose.onNodeWithText("Nicht mehr teilen").performClick()
        compose.onNodeWithText("Link erstellen").assertIsDisplayed()
        val sent = "send https://lauf.example.de/shared/abc"
        assertEquals(listOf("share true", "share false", sent, sent, "share true", "unshare"), calls.filter { "sh" in it || "send" in it })
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun shoesAreManagedInTheProfile() {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        var state by mutableStateOf(idle.copy(history = listOf(run)))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Einstellungen").performClick()
        // Auch ohne Server.
        compose.onNodeWithText("Schuh hinzufügen").assertDoesNotExist()
        compose.onNodeWithText("Öffnen").performClick()
        compose.onNodeWithText("Dein Name").assertDoesNotExist()
        compose.onNodeWithText("Profilbild, Name und Privatsphäre kommen dazu", substring = true).assertExists()
        save("profil_ohne_server")
        compose.onNodeWithText("Schuh hinzufügen").performScrollTo().performClick()
        compose.onNodeWithText("Speichern").assertIsNotEnabled()
        compose.onNodeWithText("Modell").performTextInput("Pegasus 41")
        compose.onNodeWithText("Größe").performTextInput("43")
        compose.onNodeWithText("Schon gelaufene Kilometer").performTextInput("viel")
        compose.onNodeWithText("Speichern").assertIsNotEnabled()
        compose.onNodeWithText("Schon gelaufene Kilometer").performTextReplacement("412,5")
        compose.onNodeWithText("Speichern").performScrollTo().performClick()
        assertEquals("shoe Pegasus 41, Größe 43 412500 true", calls.last { "shoe" in it })
        state = state.copy(shoes = ShoeBox().save(Shoe("s", "Pegasus 41", "43", 412_500), true, 1).save(Shoe("n", "Novablast"), false, 2))
        compose.onNodeWithText("Größe 43 · ${formatKm(412_500 + run.distanceM)} km").performScrollTo().assertIsDisplayed()
        save("schuhe")
        compose.onNodeWithText("Pegasus 41").performClick()
        compose.onNodeWithText("412,50").assertExists()
        save("schuh_bearbeiten")
        compose.onNodeWithText("Löschen").performScrollTo().performClick()
        compose.onNodeWithText("Schuh löschen?").assertIsDisplayed()
        compose.onAllNodesWithText("Löschen")[1].performClick()
        assertEquals("delete shoe s", calls.last { "shoe" in it })
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun runShowsItsShoe() {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        var state by mutableStateOf(idle.copy(history = listOf(run), openRun = run.id, settings = SettingsState(map = false)))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Schuh ändern").assertDoesNotExist()
        state = state.copy(shoes = ShoeBox().save(Shoe("s", "Pegasus 41", "43"), true, 1).save(Shoe("n", "Novablast"), false, 2))
        compose.onNodeWithText("Pegasus 41, Größe 43").performScrollTo().assertIsDisplayed()
        save("lauf_schuh")
        compose.onNodeWithText("Schuh ändern").performClick()
        compose.onNodeWithText("Novablast").performClick()
        compose.onNodeWithText("Schuh ändern").performClick()
        compose.onNodeWithText("Ohne Schuh").performClick()
        assertEquals(listOf("choose n", "choose null"), calls.filter { "choose" in it })
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun runShowsItsPictures() {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        val (first, second) = listOf("1-0123456789abcdef", "2-0123456789abcdef").map { de.lauftakt.photo.Photo(run.id, it) }
        var state by mutableStateOf(idle.copy(history = listOf(run), openRun = run.id, settings = SettingsState(map = false)))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Bilder hinzufügen").performScrollTo().assertIsDisplayed()
        state = state.copy(photos = mapOf(run.id to listOf(first, second)), captions = mapOf(first to "Urkunde, Platz 3 beim Silvesterlauf"))
        compose.onNodeWithText("Urkunde, Platz 3", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Bild 1 von 2").performScrollTo().assertIsDisplayed()
        save("lauf_bilder")
        compose.onNodeWithContentDescription("Bild 2 von 2").performClick()
        compose.onNodeWithText("2 / 2").assertIsDisplayed()
        org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView.let { view ->
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            compose.runOnUiThread { view.draw(Canvas(picture)) }
            File("build/screens").apply { mkdirs() }.resolve("bild_gross.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        fun swipe() = compose.onNodeWithContentDescription("Bild 2 von 2, groß").performTouchInput { swipeRight() }
        fun doubleTap() = compose.onNodeWithContentDescription("Bild 2 von 2, groß").performTouchInput { doubleClick() }
        doubleTap()
        swipe()
        compose.onNodeWithText("2 / 2").assertIsDisplayed() // vergrößert verschiebt Wischen nur das Bild
        doubleTap()
        swipe()
        compose.onNodeWithText("1 / 2").assertIsDisplayed()
        compose.onNodeWithContentDescription("Bild 1 von 2, groß").performTouchInput { swipeLeft() }
        compose.onNodeWithText("Löschen").performClick()
        compose.onNodeWithText("Abbrechen").performClick()
        compose.onNodeWithText("Löschen").performClick()
        compose.onNodeWithText("Bild löschen").performClick()
        assertEquals(listOf("delete photo ${second.id}"), calls.filter { "photo" in it })
        state = state.copy(photos = mapOf(run.id to listOf(first)))
        compose.onNodeWithText("1 / 1").assertIsDisplayed()
        state = state.copy(photos = emptyMap())
        compose.onNodeWithText("1 / 1").assertDoesNotExist()
        // Kommt danach wieder eines dazu, öffnet es sich nicht von selbst.
        state = state.copy(photos = mapOf(run.id to listOf(first)))
        compose.onNodeWithText("1 / 1").assertDoesNotExist()
    }

    /** Ohne das Dialogfenster, denn mit einem Textfeld darin kommt Robolectric nie zur Ruhe. */
    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun picturesCanBeDescribed() {
        val photos = listOf("1-0123456789abcdef", "2-0123456789abcdef").map { de.lauftakt.photo.Photo(1, it) }
        var captions by mutableStateOf(emptyMap<de.lauftakt.photo.Photo, String>())
        compose.setContent { LauftaktTheme(false) { de.lauftakt.ui.PhotoViewer(photos, captions, 0, actions) { calls += "closed" } } }
        fun describe(text: String) {
            compose.onNodeWithText("Beschreiben").performClick()
            compose.onNodeWithText("Beschreibung").assertIsFocused().performTextReplacement(text)
            if (text.length == 200) save("bild_beschreiben")
            compose.onNodeWithText("Speichern").performClick()
            compose.onNodeWithText("Beschreibung").assertDoesNotExist()
        }
        describe("Am Kanal")
        captions = mapOf(photos[0] to "Am Kanal")
        compose.onNodeWithText("Am Kanal").assertIsDisplayed()
        save("bild_beschreibung")
        describe("Am Kanal")
        compose.onNodeWithContentDescription("Bild 1 von 2, groß").performTouchInput { swipeLeft() }
        compose.onNodeWithText("Am Kanal").assertDoesNotExist()
        describe("x".repeat(200))
        compose.onNodeWithText("Beschreiben").performClick()
        compose.onNodeWithText("Beschreibung").assertIsFocused()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("2 / 2").assertIsDisplayed()
        assertEquals(listOf("describe 1 'Am Kanal'", "describe 2 '${"x".repeat(200)}'"), calls)
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun runCanBeRenamed() {
        val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        var state by mutableStateOf(idle.copy(history = listOf(run), openRun = run.id, settings = SettingsState(map = false)))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        fun open() {
            compose.onNodeWithContentDescription("Weitere Optionen").performClick()
            compose.onNodeWithText("Umbenennen").performClick()
        }
        fun rename(text: String) {
            open()
            compose.onNodeWithText("Name des Laufs").assertIsFocused().performTextReplacement(text)
            compose.onNodeWithText("Speichern").performClick()
            compose.onNodeWithText("Name des Laufs").assertDoesNotExist()
        }
        open()
        compose.onNodeWithText("Leer lassen für", substring = true).assertIsDisplayed()
        save("lauf_umbenennen")
        compose.onNodeWithText("Name des Laufs").performTextInput("Neu")
        compose.onNodeWithText("Neu").assertIsFocused()
        compose.onNodeWithText("Abbrechen").performClick()
        rename("Mein Halbmarathon")
        state = state.copy(names = mapOf(run.id to "Mein Halbmarathon"))
        compose.onNodeWithText("Mein Halbmarathon").assertIsDisplayed()
        rename("Mein Halbmarathon")
        // Auch mit Karte, dort steht der Name unter ihr und in der Leiste.
        state = state.copy(settings = SettingsState(map = true))
        compose.waitForIdle()
        compose.onNodeWithText("Tempoverlauf").performScrollTo()
        rename("")
        assertEquals("unverändert ist keine Änderung", listOf("rename 'Mein Halbmarathon'", "rename ''"), calls.filter { "rename" in it })
    }

    @Test fun pullingTheHistoryDownSyncs() {
        val server = ServerState("lauf.example.de", "anna", confirmed = true, twoWay = true, status = "Zuletzt um 14:58: 1 Lauf geholt")
        var state by mutableStateOf(idle.copy(history = listOf(reportRun)))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        fun pull() = compose.onRoot().performTouchInput { swipeDown(startY = height * 0.3f, endY = height * 0.8f) }
        compose.onNodeWithText("Verlauf").performClick()
        pull()
        assertTrue("ohne Server", "upload" !in calls)
        state = state.copy(server = server)
        compose.onNodeWithText("Zuletzt um", substring = true).assertDoesNotExist()
        pull()
        compose.waitForIdle()
        assertEquals(1, calls.count { it == "upload" })
        compose.onNodeWithText("Zuletzt um 14:58: 1 Lauf geholt").assertIsDisplayed()
        // Der Kreis verschwindet erst nach einem Moment, so lange zählt Ziehen nicht.
        compose.mainClock.advanceTimeBy(1_000)
        pull()
        compose.waitForIdle()
        assertEquals("beliebig oft", 2, calls.count { it == "upload" })
        compose.mainClock.advanceTimeBy(1_000)
        // Während des Abgleichs zeigt sich der Kreis, ein weiteres Ziehen startet nichts Neues.
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        pull()
        compose.mainClock.advanceTimeBy(200)
        assertEquals(3, calls.count { it == "upload" })
        state = state.copy(server = server.copy(busy = true, status = "Gleiche ab …"))
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("Gleiche ab …").assertIsDisplayed()
        compose.runOnUiThread {
            val view = compose.activity.window.decorView
            val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(picture))
            File("build/screens").apply { mkdirs() }.resolve("verlauf-abgleich.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        pull()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(3, calls.count { it == "upload" })
        state = state.copy(server = server.copy(status = "Der Server ist gerade nicht erreichbar."))
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Der Server ist gerade nicht erreichbar.").assertIsDisplayed()
    }

    @Test fun shortRunsCanBeShownTemporarily() {
        val short = RunParser.parse(RunSamples.file(100, 1_000_000).lineSequence())!!
        show(idle.copy(history = listOf(reportRun, short)), dark = false)
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("0,10 km").assertDoesNotExist()
        compose.onNodeWithText("Anzeigen").performClick()
        save("verlauf-kurze")
        // Bleibt nach dem Ansehen eines Laufs eingeblendet, aber nicht nach dem Verlassen des Verlaufs.
        compose.onNodeWithText("0,10 km").performClick()
        compose.onNodeWithContentDescription("Zurück zum Verlauf").performClick()
        compose.onNodeWithText("0,10 km").assertIsDisplayed()
        compose.onNodeWithText("Ausblenden").performClick()
        compose.onNodeWithText("0,10 km").assertDoesNotExist()
        compose.onNodeWithText("Anzeigen").performClick()
        compose.onNodeWithText("Lauf").performClick()
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("0,10 km").assertDoesNotExist()
    }

    private fun showStats(dark: Boolean) = compose.setContent {
        LauftaktTheme(dark) {
            Surface(color = MaterialTheme.colorScheme.background) {
                StatsScreen(idle.copy(history = RunSamples.runs()), actions, today = LocalDate.of(2026, 12, 30))
            }
        }
    }

    @Test @Config(qualifiers = "w360dp-h1500dp-xhdpi")
    fun statisticsSwitchPeriodsAndOpenRecords() {
        showStats(dark = false)
        save("statistik-woche")
        compose.onNodeWithText("28. Dez. – 3. Jan.").assertExists()
        compose.onNodeWithText("Woche davor: 5,00 km").assertExists()
        compose.onNodeWithContentDescription("Späterer Zeitraum").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Diagramm Distanz").performScrollTo().performTouchInput { click(center) }
        compose.onNodeWithText("Do., 31. Dez.: kein Lauf").assertExists()
        compose.onNodeWithContentDescription("Früherer Zeitraum").performClick()
        compose.onNodeWithText("21. Dez. – 27. Dez.").assertExists()
        compose.onNodeWithText("Monat").performClick()
        compose.onAllNodesWithText("Dezember 2026").assertCountEquals(2)
        save("statistik-monat")
        compose.onNodeWithText("Jahr").performClick()
        save("statistik-jahr")
        compose.onNodeWithText("Gesamt").performClick()
        compose.onNodeWithText("Pro Woche").assertExists()
        compose.onNodeWithText("Schnellste 5 km").performScrollTo().performClick()
        assertTrue(calls.last().startsWith("open "))
    }

    @Test fun statisticsInDarkTheme() {
        showStats(dark = true)
        save("statistik-dunkel")
        compose.onNodeWithText("Rekorde").performScrollTo().assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun runShowsItsNewRecords() {
        val runs = RunSamples.runs()
        var state by mutableStateOf(idle.copy(history = runs, openRun = runs[1].id, settings = SettingsState(map = false)))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("3 neue Rekorde").assertIsDisplayed()
        compose.onNodeWithText("Vorher 5,00 km, inzwischen überboten").assertIsDisplayed()
        compose.onNodeWithText("Schnellster Kilometer").assertIsDisplayed()
        save("lauf_rekorde")
        state = state.copy(openRun = runs[0].id)
        compose.onNodeWithText("Neuer Rekord").assertIsDisplayed()
        state = state.copy(openRun = runs[2].id)
        compose.onNodeWithText("Rekord", substring = true).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun weeklyChartShowsTheWeeks() {
        val today = LocalDate.of(2026, 12, 30)
        val runs = (0L..40).filter { it % 7 != 3L }.map { RunSamples.on(today.minusWeeks(it), 3000 + (it * 37 % 11).toInt() * 900).copy(ascentM = 20 + (it * 13 % 9).toInt() * 15) }
        compose.setContent { LauftaktTheme(false) { Surface(color = MaterialTheme.colorScheme.background) { de.lauftakt.ui.StatsScreen(idle.copy(history = runs), actions, today = today) } } }
        val chart = compose.onNodeWithContentDescription("Diagramm Kilometer pro Woche")
        compose.onNodeWithText("Gestrichelt: Diese Woche läuft noch.", substring = true).performScrollTo()
        val place = chart.fetchSemanticsNode().positionInRoot
        chart.performTouchInput { click(centerRight) }
        compose.onNodeWithText("28. Dez. – 3. Jan.\n3,00 km · 17 min · 20 Höhenmeter").assertIsDisplayed()
        assertEquals("das Diagramm springt nicht", place, chart.fetchSemanticsNode().positionInRoot)
        save("wochen-12")
        chart.performTouchInput { swipe(center, center.copy(x = left + 300f)) }
        compose.onNodeWithText("28. Dez. – 3. Jan.\n", substring = true).assertDoesNotExist()
        compose.onNodeWithText("52 Wochen").performScrollTo().performClick()
        compose.onNodeWithText("Tippe auf das Diagramm für Details.", substring = true).assertExists()
        compose.onNodeWithText("Gestrichelt: Diese Woche läuft noch.", substring = true).performScrollTo()
        save("wochen-52")
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun calendarShowsActiveDays() {
        val runs = RunSamples.runs()
        val state = idle.copy(history = runs, names = mapOf(runs[1].id to "Kanalrunde"))
        compose.setContent { LauftaktTheme(false) { Surface(color = MaterialTheme.colorScheme.background) { de.lauftakt.ui.StatsScreen(state, actions, today = LocalDate.of(2026, 12, 29)) } } }
        compose.onNodeWithText("An 4 Tagen gelaufen").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Heute, Di., 29. Dez.: kein Lauf").assertExists()
        compose.onNodeWithContentDescription("Späterer Monat").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Mo., 28. Dez.: 1 Lauf").performClick()
        compose.onNodeWithText("Kanalrunde").performScrollTo().assertIsDisplayed()
        save("kalender")
        compose.onNodeWithText("Kanalrunde").performClick()
        assertEquals("open ${runs[1].id}", calls.last())
        compose.onNodeWithContentDescription("Früherer Monat").performClick()
        compose.onNodeWithText("November 2026").assertExists()
        compose.onNodeWithText("Kanalrunde").assertDoesNotExist()
        compose.onNodeWithContentDescription("Früherer Monat").assertIsNotEnabled()
    }

    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun streakIsShown() {
        val today = java.time.LocalDate.of(2026, 12, 30)
        var state by mutableStateOf(idle.copy(history = listOf(1L, 2, 3, 7).map { RunSamples.on(today.minusWeeks(it), 3000) }))
        compose.setContent { LauftaktTheme(false) { de.lauftakt.ui.StatsScreen(state, actions, today = today) } }
        compose.onNodeWithText("Wochen in Folge").assertIsDisplayed()
        compose.onNodeWithText("Lauf noch bis Sonntag, damit die Serie weitergeht.").assertIsDisplayed()
        compose.onNodeWithContentDescription("In 4 der letzten 12 Wochen gelaufen").assertIsDisplayed()
        save("serie")
        state = state.copy(history = state.history!! + RunSamples.on(today, 3000))
        compose.onNodeWithText("Diese Woche zählt schon. Länger war deine Serie noch nie.").assertIsDisplayed()
        compose.onNodeWithText("Längste Serie: 4 Wochen").assertIsDisplayed()
    }

    @Test fun widgetOpensTheStatisticsEachTime() {
        var state by mutableStateOf(idle.copy(history = emptyList()))
        compose.setContent { LauftaktTheme(false) { LauftaktApp(state, actions) } }
        compose.onNodeWithText("Noch keine Läufe").assertDoesNotExist()
        for (tap in 1..2) {
            state = state.copy(openStats = tap)
            compose.onNodeWithText("Nach deinem ersten Lauf findest du hier Statistiken und Rekorde.").assertIsDisplayed()
            compose.onNodeWithText("Einstellungen").performClick()
        }
    }

    @Test fun statisticsWithoutRuns() {
        show(idle.copy(history = emptyList()))
        compose.onNodeWithText("Statistik").performClick()
        save("statistik-leer")
        compose.onNodeWithText("Noch keine Läufe").assertIsDisplayed()
        compose.onNodeWithText("Rekorde").assertDoesNotExist()
        compose.onNodeWithText("in Folge", substring = true).assertDoesNotExist()
    }

    @Test fun runCanBeRated() {
        openRun(withServer)
        compose.onNodeWithText("Lauf bewerten").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Anstrengung").performSemanticsAction(SemanticsActions.SetProgress) { it(7f) }
        compose.onNodeWithText("7 von 10, anstrengend").assertExists()
        compose.onNodeWithContentDescription("Gut").performScrollTo().performClick()
        compose.onNodeWithText("Notizen").performTextReplacement(" Beine waren schwer. ")
        compose.onNodeWithText("Speichern").performScrollTo().performClick()
        assertEquals("rate ${RunRating(7, Feeling.GOOD, "Beine waren schwer.")}", calls.last())
        compose.onNodeWithText("Speichern").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w360dp-h1100dp-xhdpi")
    fun savedRatingIsShownAndCanBeCleared() {
        val rating = RunRating(7, Feeling.GOOD, "Beine waren anfangs schwer, nach zwei Kilometern lief es rund.")
        show(withServer.copy(ratings = mapOf(reportRun.id to rating)), dark = false)
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("· 🙂", substring = true).assertExists()
        compose.onNodeWithText("3,00 km").performClick()
        save("bewertung")
        compose.onNodeWithText("7 von 10, anstrengend").assertIsDisplayed()
        compose.onNodeWithText("Bearbeiten").performClick()
        save("bewertung-formular")
        compose.onNodeWithContentDescription("Anstrengung").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        compose.onNodeWithContentDescription("Gut").performScrollTo().performClick()
        compose.onNodeWithText("Notizen").performTextReplacement("")
        compose.onNodeWithText("Speichern").performScrollTo().performClick()
        assertEquals("rate ${RunRating()}", calls.last())
    }

    @Test fun notificationOpensRun() {
        show(withServer.copy(openRun = reportRun.id))
        compose.waitForIdle()
        compose.onNodeWithText("KI-Bericht").assertExists()
        assertTrue("opened" in calls)
    }

    @Test fun reportShowsProgress() {
        openRun(withServer.copy(reportJob = ReportRunner.Job(reportRun.id, null)))
        compose.onNodeWithText("Der Bericht wird erstellt.", substring = true).assertExists()
        compose.onNodeWithText("Bericht erstellen").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w360dp-h1100dp-xhdpi")
    fun savedReportIsShown() {
        val report = RunReport(
            "Sehr gleichmäßiger Lauf, nur am Ende etwas zu langsam.",
            listOf(
                RunReport.Point("Schlussphase", "Zwischen 4500 und 5000 m wurdest du mit bis zu **5:50 min/km** spürbar langsamer."),
                RunReport.Point("Vergleich", "Am 28. Dezember warst du noch 16 % der Zeit zu schnell, diesmal nur **1 %**."),
            ),
            listOf(
                RunReport.Suggestion("Bleib auf dem **letzten Kilometer** bewusst am Zieltempo.", "Kilometer 5 war mit 5:39 min/km dein langsamster."),
                RunReport.Suggestion("Starte wieder **so ruhig** wie diesmal.", "Kilometer 1 lag bei 5:38 min/km."),
            ),
            "qwen4-35b-a3b-balanced", listOf("39"),
        )
        openRun(withServer.copy(reports = mapOf(reportRun.id to report)))
        save("ki-bericht")
        compose.onNodeWithText("Für den nächsten Lauf").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Bleib auf dem letzten Kilometer bewusst am Zieltempo.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Nicht in deinen Messwerten gefunden: 39").assertExists()
        compose.onNodeWithText("Kann Fehler enthalten.", substring = true).assertExists()
        compose.onNodeWithText("Neu erstellen").assertExists()
    }

    @Test @Config(qualifiers = "w360dp-h2900dp-xhdpi")
    fun goalWorksWithoutServer() {
        show(idle, dark = false)
        compose.onNodeWithText("Einstellungen").performClick()
        compose.onNodeWithText("KI-Berichte").assertDoesNotExist()
        compose.onNodeWithText("Öffnen").performClick()
        compose.onNodeWithText("Übernehmen").assertIsNotEnabled()
        compose.onNodeWithText("Dein Ziel").performTextReplacement("Gleichmäßig laufen")
        save("ki-einstellungen")
        compose.onNodeWithText("Übernehmen").performScrollTo().performClick()
        assertEquals("goal Gleichmäßig laufen", calls.last())
    }

    @Test fun runIsDeletedOnlyAfterConfirmation() {
        val run = RunParser.parse(RunSamples.file(3000, RunSamples.START).lineSequence())!!
        show(idle.copy(history = listOf(run)))
        compose.onNodeWithText("Verlauf").performClick()
        compose.onNodeWithText("3,00 km").performClick()
        compose.onNodeWithText("Als CSV exportieren").assertDoesNotExist()
        compose.onNodeWithContentDescription("Weitere Optionen").performClick()
        compose.onNodeWithText("Als CSV exportieren").performClick()
        compose.onNodeWithContentDescription("Weitere Optionen").performClick()
        compose.onNodeWithText("Lauf löschen").performClick()
        compose.onNodeWithText("Abbrechen").performClick()
        assertEquals(listOf("history", "export ${RunSamples.START}"), calls)
        compose.onNodeWithContentDescription("Weitere Optionen").performClick()
        compose.onNodeWithText("Lauf löschen").performClick()
        compose.onNodeWithText("Löschen").performClick()
        assertEquals("delete ${RunSamples.START}", calls.last())
        compose.onNodeWithText("1 Lauf, zusammen 3,00 km").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun largeFontKeepsStopReachable() {
        show(running)
        save("lauf-grosse-schrift")
        compose.onNodeWithText("Stopp").assertIsDisplayed()
    }

    private companion object {
        val BERT = Person(2, "Bert", "bert", following = true, followsMe = true, visible = true, picture = 7, bio = "Marathon 2027 🏃\nAm liebsten im Wald")
        val CARLA = Person(3, "Carla", "carla", asksMe = true)
    }
}
