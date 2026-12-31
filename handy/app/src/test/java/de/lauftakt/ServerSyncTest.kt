package de.lauftakt

import android.app.job.JobScheduler
import android.net.Uri
import android.os.Looper
import de.lauftakt.history.RunRepository
import de.lauftakt.rating.RatingStore
import de.lauftakt.rating.RunRating
import de.lauftakt.sync.RemoteRun
import de.lauftakt.sync.RemoteState
import de.lauftakt.sync.ServerClient
import de.lauftakt.sync.ServerException
import de.lauftakt.sync.Syncer
import de.lauftakt.ui.SyncPreview
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

@RunWith(RobolectricTestRunner::class)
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
    /** Geschieht, während der Server antwortet. */
    private var meanwhile = {}

    private inner class Fake(address: String, private val token: String?) : ServerClient(address, token) {
        private fun ask() { failure?.let { throw ServerException("Störung", it) } }
        override fun check() = ask()
        override fun login(code: String, verifier: String) = "geheim-$code" to user
        override fun state(): RemoteState { ask(); assertEquals("geheim-c1", token); return RemoteState(user, remote.toMap(), deleted?.toSet()) }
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
        override fun logout() { log += "abmelden"; ask() }
    }

    private fun there(id: Long, csv: ByteArray, rating: String? = null, at: Long = 0): RemoteRun? {
        files[id] = csv
        return remote.put(id, RemoteRun(Syncer.sha256(csv), rating, at))
    }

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
