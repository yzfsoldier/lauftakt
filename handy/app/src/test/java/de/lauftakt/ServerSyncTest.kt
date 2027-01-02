package de.lauftakt

import android.app.NotificationManager
import android.app.job.JobScheduler
import android.net.Uri
import android.os.Looper
import de.lauftakt.history.NameStore
import de.lauftakt.photo.Photo
import de.lauftakt.photo.PhotoStore
import de.lauftakt.shoes.ShoeStore
import de.lauftakt.shoes.ShoeBox
import de.lauftakt.shoes.Shoe
import de.lauftakt.history.RunRepository
import de.lauftakt.rating.RatingStore
import de.lauftakt.rating.RunRating
import de.lauftakt.place.PlaceStore
import de.lauftakt.report.ReportException
import de.lauftakt.report.ReportRunner
import de.lauftakt.report.RunReport
import de.lauftakt.social.Audience
import de.lauftakt.social.Notice
import de.lauftakt.social.Notices
import de.lauftakt.social.Privacy
import de.lauftakt.sync.FollowChange
import de.lauftakt.sync.People
import de.lauftakt.sync.Person
import de.lauftakt.sync.RemoteProfile
import de.lauftakt.sync.RemoteReport
import de.lauftakt.sync.RemoteRun
import de.lauftakt.sync.SharedLink
import de.lauftakt.sync.TrashedRun
import de.lauftakt.sync.SharedSetting
import de.lauftakt.sync.RemoteState
import de.lauftakt.sync.ServerClient
import de.lauftakt.sync.ServerException
import de.lauftakt.sync.Syncer
import de.lauftakt.ui.SyncPreview
import de.lauftakt.weather.Weather
import de.lauftakt.weather.WeatherStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class ServerSyncTest {
    private val context = RuntimeEnvironment.getApplication()
    private val directory = RunRepository.directory(context)
    private val jobs = context.getSystemService(JobScheduler::class.java)
    private val state get() = ServerSync.state(context)

    /** Der Server. */
    private val remote = mutableMapOf<Long, RemoteRun>()
    private val files = mutableMapOf<Long, ByteArray>()
    private var deleted: MutableSet<Long>? = mutableSetOf()
    private val log = mutableListOf<String>()
    private var failure: ServerException.Problem? = null
    private var user = "anna"
    private var firstName = ""
    private var theirProfile: RemoteProfile? = null
    private var theirPicture = ByteArray(0)
    private var mapKey: String? = null
    private var places = emptyMap<String, String>()
    private var theirSettings: MutableMap<String, SharedSetting>? = mutableMapOf()
    private var theirShoes: MutableMap<String, SharedSetting>? = mutableMapOf()
    private var theirPhotos: MutableMap<Photo, ByteArray>? = mutableMapOf()
    private var theirCaptions: MutableMap<String, SharedSetting>? = mutableMapOf()
    private val theirDeletedPhotos = mutableSetOf<Photo>()
    private var reports = false
    private var theirRequests: Int? = null
    private var theirNotices: Notices? = null
    private var theirFeed = false
    private var theirDarkMap = true
    private var theirLikes = emptyMap<Long, List<String>>()
    private var updateKey: String? = null
    private val theirReports = mutableMapOf<Long, String>()
    /** Was der Server auf Nachfrage zu einem laufenden Bericht antwortet. */
    private val progress = ArrayDeque<RemoteReport>()
    /** Geschieht, während der Server antwortet. */
    private var meanwhile = {}

    private inner class Fake(address: String, private val token: String?) : ServerClient(address, token) {
        private fun ask() { failure?.let { throw ServerException("Störung", it) } }
        override fun check() = ask()
        override fun login(code: String, verifier: String) = "geheim-$code" to user
        override fun state(): RemoteState { ask(); assertEquals("geheim-c1", token); return RemoteState(user, remote.toMap(), deleted?.toSet(), mapKey, places, theirSettings?.toMap(), reports, updateKey, sharing = true, shoes = theirShoes?.toMap(), trash = true, firstName = firstName, profile = theirProfile, photos = theirPhotos?.keys?.toSet(), deletedPhotos = theirDeletedPhotos.toSet(), captions = theirCaptions?.toMap(), requests = theirRequests, notices = theirNotices, likes = theirLikes, feed = theirFeed, darkMap = theirDarkMap) }
        override fun changeFollowNotice(notice: Notice): Notices { ask(); return theirNotices!!.copy(follow = notice).also { theirNotices = it } }
        override fun people(): People { ask(); return People(requests = List(theirRequests!!) { Person(it + 2L, "P$it", "p$it") }) }
        override fun changeFollow(id: Long, change: FollowChange) { ask(); log += "$change $id"; theirRequests = theirRequests!! - 1 }
        override fun sendCaptions(captions: Map<String, SharedSetting>) { log += "beschreibungen ${captions.size}"; theirCaptions!! += captions }
        override fun photo(photo: Photo): ByteArray { log += "bild holen ${photo.id}"; return theirPhotos!![photo]!! }
        override fun sendPhoto(photo: Photo, jpeg: ByteArray) {
            log += "bild schicken ${photo.id}"
            if (jpeg.size > 5) throw ServerException("zu groß", ServerException.Problem.REJECTED)
            theirPhotos!![photo] = jpeg
        }
        override fun deletePhoto(photo: Photo) { log += "bild löschen ${photo.id}"; theirPhotos!! -= photo; theirDeletedPhotos += photo }
        override fun upload(csv: ByteArray, restore: Boolean): Uploaded {
            ask()
            val id = csv.decodeToString().lines()[1].substringBefore(',').toLong()
            log += if (restore) "zurück $id" else "lauf $id"
            if (id == REFUSED) throw ServerException("zu groß", ServerException.Problem.REJECTED)
            if (deleted?.contains(id) == true && !restore) return Uploaded.DELETED
            deleted?.remove(id)
            // Wie der Server: Die längere Fassung bleibt.
            if (id in remote && files[id]!!.size >= csv.size) return Uploaded.KNOWN
            return if (there(id, csv, remote[id]?.rating) == null) Uploaded.ADDED else Uploaded.KNOWN
        }
        override fun download(id: Long): ByteArray { log += "holen $id"; return files[id]!!.also { meanwhile() } }
        override fun delete(id: Long) { log += "löschen $id"; remote -= id; deleted!! += id }
        override fun rate(id: Long, json: String?, changedAt: Long?) { log += "bewertung $id"; remote[id] = remote[id]!!.copy(rating = json, ratingAt = changedAt ?: 0) }
        override fun nameRun(id: Long, title: SharedSetting) { log += "name $id"; remote[id] = remote[id]!!.copy(title = title) }
        override fun report(id: Long): RemoteReport { ask(); return progress.removeFirstOrNull() ?: RemoteReport(theirReports[id], remote[id]?.reportAt ?: 0, false, null) }
        override fun sendReport(id: Long, json: String, at: Long) { log += "bericht $id"; putReport(id, json, at) }
        override fun startReport(id: Long) { ask(); log += "erstellen $id"; progress += RemoteReport(null, 0, true, null) }
        override fun sendSettings(settings: Map<String, SharedSetting>) { log += "einstellungen ${settings.keys.sorted()}"; theirSettings!! += settings }
        override fun sendShoes(entries: Map<String, SharedSetting>) { log += "schuhe ${entries.size}"; theirShoes!! += entries }
        override fun sharedLink(id: Long): SharedLink { ask(); return SharedLink() }
        override fun share(id: Long, hideEnds: Boolean): SharedLink { ask(); assertTrue("vorher hochgeladen", id in remote); log += "teilen $id"; return SharedLink("$id", hideEnds) }
        override fun unshare(id: Long) { ask(); log += "beenden $id" }
        override fun rename(firstName: String, lastName: String): RemoteProfile { ask(); return theirProfile!!.copy(firstName = firstName.trim(), lastName = lastName).also { theirProfile = it } }
        override fun changePrivacy(runs: Audience?, open: Boolean?, picture: Audience?, bio: Audience?): RemoteProfile {
            ask()
            val old = theirProfile!!.privacy!!
            return theirProfile!!.copy(privacy = Privacy(runs ?: old.runs, open ?: old.open, picture ?: old.picture, bio ?: old.bio)).also { theirProfile = it }
        }
        override fun changeBio(bio: String): RemoteProfile { ask(); return theirProfile!!.copy(bio = bio.trim()).also { theirProfile = it } }
        override fun changeTimezone(timezone: String): RemoteProfile { ask(); return theirProfile!!.copy(timezone = timezone).also { theirProfile = it } }
        override fun picture(): ByteArray { ask(); log += "bild"; return theirPicture }
        override fun savePicture(image: ByteArray): RemoteProfile { ask(); theirPicture = image; return theirProfile!!.copy(picture = theirProfile!!.picture + 1).also { theirProfile = it } }
        override fun removePicture(): RemoteProfile { ask(); return theirProfile!!.copy(picture = 0).also { theirProfile = it } }
        override fun trash(): List<TrashedRun> { ask(); return deleted!!.sorted().map { TrashedRun(it, "Lauf", 900, it + 1) } }
        override fun restore(id: Long) { ask(); log += "zurückholen $id"; deleted!! -= id; there(id, files[id]!!) }
        override fun purge(id: Long) { ask(); log += "endgültig $id"; deleted!! -= id; files -= id }
        override fun logout() { log += "abmelden"; ask() }
    }

    private fun there(id: Long, csv: ByteArray, rating: String? = null, at: Long = 0): RemoteRun? {
        files[id] = csv
        return remote.put(id, RemoteRun(Syncer.sha256(csv), rating, at))
    }

    private fun putReport(id: Long, json: String, at: Long) { theirReports[id] = json; remote[id] = remote[id]!!.copy(reportAt = at) }
    private fun report(summary: String) = RunReport(summary, listOf(RunReport.Point("Puls", "gleich")), emptyList(), "test", emptyList())

    @Before fun setUp() {
        Robolectric.setupContentProvider(RunRepositoryTest.Downloads::class.java, "media")
        RunRepository.shared = null
        directory.mkdirs()
        ServerSync.vault = object : Vault {
            override fun encrypt(text: String) = text.reversed()
            override fun decrypt(text: String) = text.reversed()
        }
        ServerSync.client = ::Fake
    }

    /** Der Zustand hängt am Prozess, nicht am Test. */
    @After fun leave() {
        failure = null
        if (state.user != null) act { ServerSync.logout(context) }
    }

    private fun act(action: () -> Unit) {
        action()
        val until = System.currentTimeMillis() + 10_000
        while (ServerSync.busy && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(ServerSync.busy)
    }

    private fun run(id: Long, meters: Int = 900) = File(directory, "lauftakt_$id.csv").writeText(RunSamples.file(meters, id))

    private fun login() {
        var page: Uri? = null
        act { ServerSync.login(context, "lauf.example.de") { page = it } }
        assertEquals("https://lauf.example.de/app", page!!.buildUpon().clearQuery().build().toString())
        assertEquals(43, page!!.getQueryParameter("challenge")!!.length)
        act { ServerSync.finishLogin(context, Uri.parse("lauftakt://anmeldung?code=c1&state=${page!!.getQueryParameter("state")}")) }
    }

    @Test fun nothingIsSentBeforeConfirmation() {
        run(1000); run(2000); run(3000)
        there(3000, RunSamples.file(900, 3000).toByteArray())
        login()
        assertEquals("anna", state.user)
        assertEquals(SyncPreview(upload = 2, onServer = 1), state.preview)
        assertTrue(state.backup)
        ServerSync.request(context)
        act { ServerSync.start(context) }
        assertTrue(log.toString(), log.isEmpty() && jobs.allPendingJobs.isEmpty())
        act { ServerSync.confirm(context) }
        assertEquals(listOf("lauf 1000", "lauf 2000"), log)
        assertTrue(state.status, state.status.endsWith("2 Läufe hochgeladen"))
        act { ServerSync.start(context) }
        assertTrue(state.status, state.status.endsWith("alles auf dem gleichen Stand"))
        assertEquals(2, log.size)
        assertFalse("nicht im Klartext", "geheim-c1" in context.getSharedPreferences("server", 0).all.values)
    }

    private fun ids() = RunRepository.shared(context).load(null).map { it.id }.sorted()
    private fun deleteInApp(id: Long) { ServerSync.deleting(context, id); ServerSync.remove(context, id, null) }
    private fun connect() { login(); act { ServerSync.confirm(context) }; log.clear() }
    private fun sync() = act { ServerSync.start(context) }

    @Test fun bothSidesReceiveWhatTheyMiss() {
        run(1000)
        there(2000, RunSamples.file(1500, 2000).toByteArray(), RunRating(3).toJson(), 77_000)
        login()
        assertEquals(SyncPreview(upload = 1, download = 1, onServer = 1), state.preview)
        val changes = ServerSync.changes
        act { ServerSync.confirm(context) }
        assertEquals(listOf(1000L, 2000L), ids())
        assertEquals(setOf(1000L, 2000L), remote.keys)
        assertEquals(RunRating(3), RatingStore.ratings[2000])
        assertEquals(77_000, RatingStore.file(directory, 2000).lastModified())
        assertTrue(ServerSync.changes > changes)
        log.clear()
        sync()
        assertTrue(log.toString(), log.isEmpty())
    }

    @Test fun deletionsReachTheOtherSide() {
        run(1000); run(2000); run(3000)
        connect()
        deleteInApp(1000)
        remote -= 2000; deleted!! += 2000
        RatingStore.save(directory, 2000, RunRating(5))
        sync()
        assertEquals(listOf(3000L), ids())
        assertEquals(setOf(3000L), remote.keys)
        assertFalse(RatingStore.file(directory, 2000).exists())
        assertTrue(state.status, state.status.endsWith("2 Läufe gelöscht"))
        // Im Web wiederhergestellt
        deleted!! -= 1000L
        there(1000, files[1000]!!)
        sync()
        assertEquals(listOf(1000L, 3000L), ids())
        // Aus der Sicherung wieder eingelesen
        run(2000)
        log.clear()
        sync()
        assertEquals(listOf("zurück 2000"), log)
        assertEquals(listOf(1000L, 2000L, 3000L), ids())
        assertEquals(setOf(1000L, 2000L, 3000L), remote.keys)
    }

    @Test fun deletedWhileOfflineOrDuringTheDownload() {
        run(1000)
        connect()
        failure = ServerException.Problem.UNREACHABLE
        deleteInApp(1000)
        sync()
        failure = null
        sync()
        assertTrue(remote.isEmpty() && ids().isEmpty())
        // Der Server hat eine neuere Fassung, der Nutzer löscht den Lauf, während sie lädt.
        run(2000)
        sync()
        there(2000, RunSamples.file(1200, 2000).toByteArray())
        meanwhile = { deleteInApp(2000) }
        sync()
        assertTrue(ids().isEmpty())
        meanwhile = {}
        sync()
        assertEquals(mutableSetOf(1000L, 2000L), deleted)
        assertTrue(ids().isEmpty())
    }

    @Test fun completerRecordingWins() {
        run(1000); run(2000)
        connect()
        there(1000, RunSamples.file(1200, 1000).toByteArray())
        there(2000, RunSamples.file(1500, 2000).toByteArray())
        run(2000, 1100)
        sync()
        assertEquals(listOf("lauf 2000", "holen 1000", "holen 2000"), log)
        assertEquals(listOf(1200, 1500), RunRepository.shared(context).load(null).sortedBy { it.id }.map { it.distanceM })
    }

    @Test fun ratingsGoBothWays() {
        run(1000); run(2000)
        connect()
        RatingStore.save(directory, 1000, RunRating(5))
        remote[2000] = remote[2000]!!.copy(rating = RunRating(8).toJson(), ratingAt = 5000)
        sync()
        assertEquals(RunRating(5).toJson(), remote[1000]!!.rating)
        assertTrue(remote[1000]!!.ratingAt > 0)
        assertEquals(RunRating(8), RatingStore.ratings[2000])
        RatingStore.delete(directory, 1000)
        remote[2000] = remote[2000]!!.copy(rating = null)
        sync()
        assertNull(remote[1000]!!.rating)
        assertNull(RatingStore.ratings[2000])
    }

    /** Nach dem Update von App 0.34 darf ohne Zustimmung nichts auf dem Handy geschehen. */
    @Test fun uploadOnlyUntilConfirmed() {
        run(1000); run(2000)
        connect()
        context.getSharedPreferences("server", 0).edit().remove("beide_richtungen").commit()
        there(5500, RunSamples.file(900, 5500).toByteArray())
        remote -= 1000; deleted!! += 1000
        deleteInApp(2000)
        run(3000)
        sync()
        assertEquals(listOf("lauf 3000"), log)
        assertEquals(listOf(1000L, 3000L), ids())
        act { ServerSync.check(context) }
        assertEquals(SyncPreview(download = 1, deleteHere = 1, deleteThere = 1, onServer = 3), state.preview)
        act { ServerSync.confirm(context) }
        assertEquals(listOf(3000L, 5500L), ids())
        assertEquals(setOf(3000L, 5500L), remote.keys)
    }

    @Test fun mapKeyLastsAsLongAsTheConnection() {
        val old = context.getSharedPreferences("settings", 0)
        old.edit().putString("karte_schluessel", "eingetippt").commit()
        Settings(context)
        assertFalse(old.contains("karte_schluessel"))
        assertEquals("", ServerSync.mapKey(context))
        mapKey = "k1"
        connect()
        assertEquals("k1", ServerSync.mapKey(context))
        failure = ServerException.Problem.UNREACHABLE
        sync()
        assertEquals("ohne Internet bleibt er", "k1", ServerSync.mapKey(context))
        failure = null
        mapKey = null
        sync()
        assertEquals("", ServerSync.mapKey(context))
        mapKey = "k2"
        sync()
        failure = ServerException.Problem.LOGGED_OUT
        sync()
        assertEquals("", ServerSync.mapKey(context))
        assertFalse(context.getSharedPreferences("server", 0).contains("karte"))
    }

    @Test fun reportsWeatherAndPlacesAreShared() {
        run(1000); run(2000); run(3000)
        ReportRunner.take(directory, 1000, report("Vom Handy").toJson(), 50_000)
        connect()
        assertEquals("Vom Handy", RunReport.fromJson(theirReports.getValue(1000))!!.summary)
        assertEquals(50_000, remote.getValue(1000).reportAt)
        val weather = Weather(9.6, 6.0, 72, 0.4, 61, 16.5, 36.4, 230)
        putReport(2000, report("Vom Server").toJson(), 60_000)
        remote[2000] = remote.getValue(2000).copy(weather = weather.toJson())
        PlaceStore.take(directory, mapOf("1,1" to "Hier"))
        places = mapOf("1,1" to "Anders", "2,2" to "Dort")
        val changes = ServerSync.changes
        sync()
        assertTrue(state.status, state.status.endsWith("1 Bericht abgeglichen"))
        assertTrue(ServerSync.changes > changes)
        assertEquals("Vom Server", ReportRunner.reports.getValue(2000).summary)
        assertEquals(weather, WeatherStore.weather[2000])
        assertEquals(mapOf("1,1" to "Hier", "2,2" to "Dort"), PlaceStore.places)
        log.clear()
        sync()
        assertTrue(log.toString(), log.isEmpty() && state.status.endsWith("alles auf dem gleichen Stand"))
        putReport(1000, report("Neuer").toJson(), 70_000)
        sync()
        assertEquals("Neuer", ReportRunner.reports.getValue(1000).summary)
    }

    @Test fun laterSettingWins() {
        val settings = Settings(context)
        settings.changePace(-30)
        settings.saveGoal("Durchhalten")
        connect()
        assertEquals(setOf("goal", "pace"), theirSettings!!.keys)
        assertEquals("330", theirSettings!!["pace"]!!.value)
        sync()
        assertTrue(log.toString(), log.isEmpty())
        val later = System.currentTimeMillis() + 5_000
        theirSettings!!["pace"] = SharedSetting("300", later)
        theirSettings!!["cadence"] = SharedSetting("170", later)
        theirSettings!!["goal"] = SharedSetting("Alt", 5)
        sync()
        assertEquals(listOf(300, 170), listOf(settings.paceSeconds(), settings.usualCadence()))
        assertEquals("Durchhalten", theirSettings!!["goal"]!!.value)
        theirSettings!!["pace"] = SharedSetting("9999", later + 1)
        sync()
        assertEquals("Unsinn bleibt draußen", 300, settings.paceSeconds())
    }

    @Test fun darkMapIsTheSameEverywhere() {
        // Vor App 0.59 gespeichert, also ohne Zeitpunkt
        context.getSharedPreferences("settings", 0).edit().putBoolean("karte_dunkel", true).commit()
        theirDarkMap = false
        connect()
        assertEquals("Server vor 0.31", emptySet<String>(), theirSettings!!.keys)
        theirDarkMap = true
        sync()
        assertEquals("on", theirSettings!!["darkMap"]!!.value)
        theirSettings!!["darkMap"] = SharedSetting("off", System.currentTimeMillis())
        sync()
        assertFalse(Settings(context).darkMap())
        Thread.sleep(5)
        Settings(context).setDarkMap(true)
        sync()
        assertEquals("on", theirSettings!!["darkMap"]!!.value)
        theirSettings!!["darkMap"] = SharedSetting("vielleicht", System.currentTimeMillis() + 5_000)
        sync()
        assertTrue("Unsinn bleibt draußen", Settings(context).darkMap())
    }

    @Test fun uploadOnlyTakesNothing() {
        run(1000)
        connect()
        context.getSharedPreferences("server", 0).edit().putBoolean("beide_richtungen", false).commit()
        putReport(1000, report("Vom Server").toJson(), 60_000)
        theirSettings!!["pace"] = SharedSetting("300", System.currentTimeMillis())
        places = mapOf("3,3" to "Dort")
        sync()
        assertEquals(0, ReportRunner.createdAt(directory, 1000))
        assertEquals(360, Settings(context).paceSeconds())
        assertFalse("3,3" in PlaceStore.places)
    }

    @Test fun olderServersStillWork() {
        theirSettings = null
        run(1000)
        ReportRunner.take(directory, 1000, report("Vom Handy").toJson(), 50_000)
        Settings(context).changePace(-30)
        connect()
        assertEquals(setOf(1000L), remote.keys)
        assertTrue(theirReports.isEmpty())
    }

    @Test fun serverCreatesTheReport() {
        run(1000)
        login()
        reports = true
        assertFalse("noch nicht bestätigt", ServerSync.reports(context))
        act { ServerSync.confirm(context) }
        assertTrue(ServerSync.reports(context) && StateReader(context, Settings(context)).read().settings.serverReports)
        run(2000)
        log.clear()
        val syncer = ServerSync.reporter(context, 2000)
        progress += RemoteReport(null, 0, false, null)
        meanwhile = {}
        val made = CompletableFuture.supplyAsync {
            try { syncer().first.summary } catch (e: ReportException) { e.message }
        }
        // Erst der Lauf, dann der Bericht.
        val end = System.currentTimeMillis() + 5_000
        while ("erstellen 2000" !in log.toList() && System.currentTimeMillis() < end) Thread.sleep(10)
        assertEquals(listOf("lauf 2000", "erstellen 2000"), log.toList())
        putReport(2000, report("Fertig").toJson(), 90_000)
        assertEquals("Fertig", made.get(20, TimeUnit.SECONDS))
        progress += RemoteReport(null, 0, false, null)
        val failing = CompletableFuture.supplyAsync { try { syncer().first.summary } catch (e: ReportException) { e.message } }
        while (log.count { it == "erstellen 2000" } < 2 && System.currentTimeMillis() < end + 10_000) Thread.sleep(10)
        progress += RemoteReport(null, 0, false, "Das Modell schläft.")
        assertEquals("Das Modell schläft.", failing.get(20, TimeUnit.SECONDS))
        act { ServerSync.logout(context) }
        assertFalse(ServerSync.reports(context))
    }

    @Test fun shoesMeetOnBothSides() {
        fun change(change: (ShoeBox, Long) -> ShoeBox) = ShoeStore.change(directory, change)
        change { box, now -> box.save(Shoe("h", "Handy"), true, now) }
        val web = ShoeBox().save(Shoe("w", "Web", startM = 5000), false, 1000)
        theirShoes!! += web.entries
        connect()
        assertEquals(setOf("h", "w"), ShoeStore.read(directory).shoes.map { it.id }.toSet())
        assertEquals(theirShoes, ShoeStore.read(directory).entries)
        log.clear()
        sync()
        assertEquals("nichts mehr zu tun", emptyList<String>(), log)
        val changes = ServerSync.changes
        theirShoes!! += ShoeBox(theirShoes!!.toMap()).save(Shoe("w", "Web"), true, System.currentTimeMillis() + 5).entries
        sync()
        assertEquals("w", ShoeStore.read(directory).active?.id)
        assertEquals(changes + 1, ServerSync.changes)
        // Ältere Server kennen keine Schuhe.
        theirShoes = null
        change { box, now -> box.delete("w", now) }
        sync()
        assertEquals(emptyList<String>(), log)
    }

    @Test fun picturesMeetOnBothSides() {
        fun jpeg(content: Int) = byteArrayOf(-1, 0xd8.toByte(), content.toByte(), -1, 0xd9.toByte())
        run(1000)
        val folder = PhotoStore.folder(directory)
        val mine = folder.add(1000, jpeg(1), 5)
        val theirs = Photo(1000, "7-0123456789abcdef")
        // Server vor 0.20 nehmen keine Bilder an.
        theirPhotos = null
        connect()
        assertTrue(log.none { "bild" in it })
        theirPhotos = mutableMapOf(theirs to jpeg(2), Photo(4711, theirs.id) to jpeg(3))
        log.clear()
        val changes = ServerSync.changes
        sync()
        assertEquals(listOf("bild schicken ${mine.id}", "bild holen ${theirs.id}"), log)
        assertEquals(listOf(mine, theirs), folder.all())
        assertEquals(changes + 1, ServerSync.changes)
        assertTrue(state.status, "2 Bilder abgeglichen" in state.status)
        // Auf beiden Seiten je eines gelöscht
        folder.delete(theirs)
        theirPhotos!! -= mine
        theirDeletedPhotos += mine
        log.clear()
        sync()
        assertEquals(listOf("bild löschen ${theirs.id}"), log)
        assertEquals(emptyList<Photo>(), folder.all())
        // Ein abgelehntes schickt die App nicht bei jedem Abgleich neu.
        val large = folder.add(1000, jpeg(1) + jpeg(2), 9)
        sync()
        sync()
        assertEquals(1, log.count { large.id in it })
        ServerSync.remove(context, 1000, null)
        assertEquals(emptySet<Photo>(), folder.all().toSet() + folder.deleted())
    }

    @Test fun captionsMeetOnBothSides() {
        fun jpeg(content: Int) = byteArrayOf(-1, 0xd8.toByte(), content.toByte(), -1, 0xd9.toByte())
        run(1000)
        val folder = PhotoStore.folder(directory)
        val mine = folder.add(1000, jpeg(1), 5)
        folder.describe(mine, "Vom Handy", 10)
        val theirs = Photo(1000, "7-0123456789abcdef")
        theirPhotos!![theirs] = jpeg(2)
        // Server vor 0.21 kennen keine Beschreibungen.
        theirCaptions = null
        connect()
        assertTrue(log.none { "beschreibung" in it })
        theirCaptions = mutableMapOf(theirs.fileName to SharedSetting("Vom Web", 20))
        log.clear()
        sync()
        assertEquals(listOf("beschreibungen 1"), log)
        PhotoStore.load(directory)
        assertEquals(mapOf(mine to "Vom Handy", theirs to "Vom Web"), PhotoStore.captions)
        assertEquals("Vom Handy", theirCaptions!![mine.fileName]!!.value)
        theirCaptions!![mine.fileName] = SharedSetting("Im Web geändert", 30)
        val changes = ServerSync.changes
        log.clear()
        sync()
        sync()
        assertEquals(emptyList<String>(), log)
        assertEquals("Im Web geändert", folder.captions()[mine]!!.value)
        assertEquals(changes + 1, ServerSync.changes)
    }

    @Test fun namesMeetOnBothSides() {
        run(1000)
        run(2000)
        connect()
        // Server vor 0.20 kennen keine eigenen Namen.
        NameStore.rename(directory, 1000, " Vom\nHandy ")
        log.clear()
        sync()
        assertEquals(emptyList<String>(), log)
        remote.replaceAll { _, it -> it.copy(title = SharedSetting("", 0)) }
        sync()
        assertEquals(listOf("name 1000"), log)
        assertEquals("Vom Handy", remote[1000]!!.title!!.value)
        remote[2000] = remote[2000]!!.copy(title = SharedSetting("Vom Web", 5))
        sync()
        NameStore.load(directory)
        assertEquals(mapOf(1000L to "Vom Handy", 2000L to "Vom Web"), NameStore.names)
        // Im Web wieder entfernt
        remote[1000] = remote[1000]!!.copy(title = SharedSetting("", System.currentTimeMillis() + 5))
        sync()
        NameStore.load(directory)
        assertEquals(mapOf(2000L to "Vom Web"), NameStore.names)
        assertEquals("nichts mehr zu senden", listOf("name 1000"), log)
        ServerSync.remove(context, 2000, null)
        assertFalse(2000L in NameStore.read(directory))
    }

    @Test fun sharingUploadsFirst() {
        assertFalse(state.sharing)
        connect()
        sync()
        assertTrue(state.sharing)
        run(1000)
        val result = runBlocking { ServerSync.share(context, 1000, hideEnds = false) }
        assertEquals("" to SharedLink("1000", false), result.error to result.link)
        assertEquals(listOf("lauf 1000", "teilen 1000"), log)
        assertEquals(SharedLink(), runBlocking { ServerSync.unshare(context, 1000) }.link)
        failure = ServerException.Problem.UNREACHABLE
        assertEquals("Störung", runBlocking { ServerSync.sharedLink(context, 1000) }.error)
        failure = ServerException.Problem.LOGGED_OUT
        runBlocking { ServerSync.sharedLink(context, 1000) }
        assertFalse(state.sharing || state.confirmed)
    }

    @Test fun changingTheLanguageKeepsTheAccount() {
        val prefs = context.getSharedPreferences("server", 0)
        connect()
        try {
            Lang.default = Language.ENGLISH
            act { ServerSync.logout(context) }
            login()
            assertEquals(null, state.preview!!.otherAccount)
            // So hat es App 0.41 auf Englisch gespeichert.
            prefs.edit().putString("besitzer", "anna on lauf.example.de").commit()
            act { ServerSync.check(context) }
            assertEquals(null, state.preview!!.otherAccount)
            prefs.edit().putString("besitzer", "bert auf lauf.example.de").commit()
            act { ServerSync.check(context) }
            assertEquals("bert on lauf.example.de", state.preview!!.otherAccount)
        } finally {
            Lang.default = Language.GERMAN
        }
    }

    @Test fun likesArriveWithTheSync() {
        connect()
        theirLikes = mapOf(5L to listOf("Bert", "Än\"na"))
        sync()
        assertEquals(theirLikes, state.likes)
        assertFalse("Server vor 0.30", state.feed)
        theirFeed = true
        theirLikes = emptyMap()
        sync()
        assertEquals(theirLikes, state.likes)
        assertTrue(state.feed)
    }

    @Test fun peopleAppearOnceTheServerKnowsThem() {
        connect()
        sync()
        assertNull("ältere Server", state.requests)
        theirRequests = 2
        sync()
        assertEquals(2, state.requests)
        assertEquals("", runBlocking { ServerSync.changeFollow(context, 2, FollowChange.ACCEPT) })
        assertEquals(1, runBlocking { ServerSync.people(context) }.value!!.requests.size)
        assertEquals("gleich, ohne auf den nächsten Abgleich zu warten", 1, state.requests)
        failure = ServerException.Problem.UNREACHABLE
        assertEquals("Störung", runBlocking { ServerSync.people(context) }.error)
        assertEquals("Störung", runBlocking { ServerSync.changeFollow(context, 2, FollowChange.ACCEPT) })
        failure = ServerException.Problem.LOGGED_OUT
        runBlocking { ServerSync.people(context) }
        assertNull(state.requests)
    }

    @Test fun friendRequestsAreAnnouncedOnce() {
        val manager = context.getSystemService(NotificationManager::class.java)
        val jobs = context.getSystemService(JobScheduler::class.java)
        fun shown() = manager.activeNotifications.map { it.tag to it.notification.extras.getString("android.text") }.sortedBy { it.first }
        fun check() {
            var done = false
            ServerSync.checkRequests(context) { done = true }
            val until = System.currentTimeMillis() + 10_000
            while (!done && System.currentTimeMillis() < until) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            assertTrue(done)
        }
        connect()
        sync()
        assertNull("Server vor 0.26", state.notices)
        assertNull(jobs.getPendingJob(2))
        theirRequests = 1
        theirNotices = Notices()
        sync()
        assertEquals(listOf("2" to "P0 (@p0) möchte dir folgen."), shown())
        assertTrue(jobs.getPendingJob(2)!!.let { it.isPeriodic && it.isPersisted })
        manager.cancelAll()
        check()
        assertEquals("nicht noch einmal", 0, shown().size)
        theirRequests = 2
        check()
        assertEquals(listOf("3"), shown().map { it.first })
        assertEquals(2, state.requests)
        runBlocking { ServerSync.people(context) }
        assertEquals("im Bereich gesehen", 0, shown().size)
        theirRequests = 3
        check()
        theirRequests = 2
        check()
        assertEquals("zurückgezogen", 0, shown().size)
        assertEquals("", runBlocking { ServerSync.changeFollowNotice(context, Notice.OFF) })
        assertEquals(Notice.OFF, state.notices!!.follow)
        assertNull(jobs.getPendingJob(2))
        theirRequests = 4
        sync()
        runBlocking { ServerSync.changeFollowNotice(context, Notice.APP) }
        check()
        assertEquals("nach dem Einschalten nichts Altes", 0, shown().size)
        runBlocking { ServerSync.changeFollowNotice(context, Notice.EMAIL) }
        assertNull("nur Mail", jobs.getPendingJob(2))
        runBlocking { ServerSync.changeFollowNotice(context, Notice.BOTH) }
        assertTrue(jobs.getPendingJob(2) != null)
        theirRequests = 5
        failure = ServerException.Problem.UNREACHABLE
        check()
        failure = null
        check()
        assertEquals(1, shown().size)
        failure = ServerException.Problem.LOGGED_OUT
        check()
        assertEquals("abgemeldet", 0, shown().size)
        assertNull(jobs.getPendingJob(2))
    }

    @Test fun profileIsEditedOnTheServer() {
        connect()
        sync()
        assertNull("ältere Server", state.profile)
        theirProfile = RemoteProfile("anna", "Anna", "Berg")
        firstName = "Anna"
        sync()
        assertEquals(theirProfile, state.profile)
        assertEquals("", runBlocking { ServerSync.rename(context, " Änni ", "") })
        assertEquals("Änni" to RemoteProfile("anna", "Änni"), state.user to state.profile)
        assertEquals("", runBlocking { ServerSync.changeTimezone(context, "Asia/Tokyo") })
        assertEquals("Asia/Tokyo", state.profile!!.timezone)
        assertNull("Server vor 0.25", state.profile!!.privacy)
        theirProfile = theirProfile!!.copy(privacy = Privacy(picture = null))
        sync()
        assertEquals("Server 0.25", Privacy(picture = null), state.profile!!.privacy)
        theirProfile = theirProfile!!.copy(privacy = Privacy())
        sync()
        assertEquals(Privacy(), state.profile!!.privacy)
        assertEquals("", runBlocking { ServerSync.changePrivacy(context, Audience.FOLLOWERS, null) })
        assertEquals("", runBlocking { ServerSync.changePrivacy(context, null, true) })
        assertEquals("", runBlocking { ServerSync.changePrivacy(context, null, null, Audience.EVERYONE) })
        assertEquals(Privacy(Audience.FOLLOWERS, open = true, picture = Audience.EVERYONE), state.profile!!.privacy)
        assertNull("Server vor 0.27", state.profile!!.bio)
        theirProfile = theirProfile!!.copy(bio = "")
        sync()
        assertEquals("", state.profile!!.bio)
        assertEquals("", runBlocking { ServerSync.changeBio(context, "Läuft gern ") })
        assertEquals("", runBlocking { ServerSync.changePrivacy(context, null, null, bio = Audience.EVERYONE) })
        assertEquals("Läuft gern" to Audience.EVERYONE, state.profile!!.let { it.bio to it.privacy!!.bio })
        failure = ServerException.Problem.UNREACHABLE
        assertEquals("Störung", runBlocking { ServerSync.rename(context, "X", "") })
        assertEquals("Änni", state.user)
        failure = null

        val file = java.io.File(context.cacheDir, "foto.png")
        file.outputStream().use { android.graphics.Bitmap.createBitmap(900, 600, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        assertEquals("", runBlocking { ServerSync.savePicture(context, android.net.Uri.fromFile(file)) })
        assertEquals(1L, state.profile!!.picture)
        val size = android.graphics.BitmapFactory.decodeByteArray(theirPicture, 0, theirPicture.size)
        assertEquals(512 to 512, size.width to size.height)
        log.clear()
        assertNotNull(runBlocking { ServerSync.picture(context, 1) })
        failure = ServerException.Problem.UNREACHABLE
        assertNotNull("danach auch ohne Verbindung", runBlocking { ServerSync.picture(context, 1) })
        assertNull(runBlocking { ServerSync.picture(context, 2) })
        assertEquals(listOf("bild"), log)
        failure = null
        file.writeText("kein Bild")
        assertTrue("nicht lesbar" in runBlocking { ServerSync.savePicture(context, android.net.Uri.fromFile(file)) })
        assertEquals("", runBlocking { ServerSync.removePicture(context) })
        assertEquals(0L, state.profile!!.picture)
        act { ServerSync.logout(context) }
        assertNull(state.profile)
        assertFalse(java.io.File(context.filesDir, "profile").exists())
    }

    @Test fun firstNameIsShownButDoesNotIdentifyTheAccount() {
        connect()
        assertEquals("anna", state.user)
        firstName = "Anna"
        sync()
        assertEquals("Anna", state.user)
        // Auch mit anderem Vornamen ist es dasselbe Konto.
        act { ServerSync.logout(context) }
        firstName = "Änni"
        login()
        assertEquals("Änni" to null, state.user to state.preview!!.otherAccount)
        firstName = ""
        act { ServerSync.check(context) }
        assertEquals("anna", state.user)
    }

    @Test fun trashIsManagedFromTheApp() {
        run(1000); run(2000)
        assertFalse(state.trash)
        connect()
        assertTrue(state.trash)
        // Noch nicht abgeglichen und trotzdem schon darin zu sehen
        deleteInApp(1000); deleteInApp(2000)
        assertEquals(listOf(1000L, 2000L), runBlocking { ServerSync.trash(context) }.runs!!.map { it.id })
        assertEquals(emptyList<Long>(), ids())
        val changes = ServerSync.changes
        assertEquals(listOf(2000L), runBlocking { ServerSync.restore(context, 1000) }.runs!!.map { it.id })
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("sofort wieder da", listOf(1000L), ids())
        assertTrue(ServerSync.changes > changes)
        assertEquals(emptyList<TrashedRun>(), runBlocking { ServerSync.purge(context, 2000) }.runs)
        sync()
        assertEquals(listOf(1000L), ids())
        failure = ServerException.Problem.UNREACHABLE
        val result = runBlocking { ServerSync.trash(context) }
        assertEquals(null to "Störung", result.runs to result.error)
        failure = ServerException.Problem.LOGGED_OUT
        runBlocking { ServerSync.trash(context) }
        assertFalse(state.trash)
    }

    @Test fun updateKeyComesFromTheServer() {
        val old = context.getSharedPreferences("settings", 0)
        old.edit().putString("update_schluessel", "eingetippt").commit()
        connect()
        assertEquals("gilt weiter, solange der Server keinen hat", "eingetippt", ServerSync.updateKey(context))
        updateKey = "vom-server"
        sync()
        assertEquals("vom-server", ServerSync.updateKey(context))
        assertFalse(old.contains("update_schluessel"))
        assertFalse("nicht im Klartext", "vom-server" in context.getSharedPreferences("server", 0).all.values)
        updateKey = "erneuert"
        sync()
        assertEquals("erneuert", ServerSync.updateKey(context))
        updateKey = null
        sync()
        assertFalse(ServerSync.hasUpdateKey(context))
        updateKey = "vom-server"
        sync()
        act { ServerSync.logout(context) }
        assertEquals("", ServerSync.updateKey(context))
        assertFalse(ServerSync.hasUpdateKey(context))
    }

    @Test fun oldServerIsNamed() {
        run(1000)
        deleted = null
        login()
        assertTrue(state.status, "0.5" in state.status)
        assertNull(state.preview)
    }

    @Test fun foreignLinksAreIgnored() {
        assertFalse(ServerSync.finishLogin(context, Uri.parse("lauftakt://anmeldung?code=c1&state=x")))
        act { ServerSync.login(context, "lauf.example.de") {} }
        act { ServerSync.finishLogin(context, Uri.parse("lauftakt://anmeldung?code=c1&state=x")) }
        assertNull(state.user)
        act { ServerSync.login(context, "http://lauf.example.de") { throw AssertionError() } }
        assertTrue(state.status, "HTTPS" in state.status)
    }

    @Test fun outagesAreRetriedAndLogoutIsNoticed() {
        run(1000)
        login()
        failure = ServerException.Problem.UNREACHABLE
        act { ServerSync.confirm(context) }
        assertEquals(1, jobs.allPendingJobs.size)
        var retry: Boolean? = null
        act { ServerSync.start(context) { retry = it } }
        assertEquals(true, retry)
        failure = ServerException.Problem.LOGGED_OUT
        act { ServerSync.start(context) { retry = it } }
        assertEquals(false, retry)
        assertNull(state.user)
        assertEquals("lauf.example.de", state.address)
        assertTrue(RunRepository.shared(context).load(null).any { it.id == 1000L })
    }

    @Test fun refusedRunsDoNotBlockOthers() {
        run(REFUSED); run(9000)
        login()
        act { ServerSync.confirm(context) }
        assertEquals(setOf(9000L), remote.keys)
        assertTrue(state.status, "1 Lauf nicht angenommen (zu groß)" in state.status)
        log.clear()
        act { ServerSync.start(context) }
        assertTrue(log.isEmpty())
    }

    @Test fun anotherAccountIsPointedOut() {
        run(1000)
        login()
        act { ServerSync.confirm(context) }
        act { ServerSync.logout(context) }
        user = "bert"
        remote.clear()
        login()
        assertEquals("anna auf lauf.example.de", state.preview!!.otherAccount)
        act { ServerSync.confirm(context) }
        assertEquals(setOf(1000L), remote.keys)
    }

    private companion object { const val REFUSED = 5000L }
}
