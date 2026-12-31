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
import de.lauftakt.sync.Uploader
import de.lauftakt.ui.UploadPreview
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

    /** Der Server; Schlüssel ist der Name des Nutzers. */
    private val remote = mutableMapOf<Long, RemoteRun>()
    private val log = mutableListOf<String>()
    private var failure: ServerException.Problem? = null
    private var user = "anna"

    private inner class Fake(address: String, private val token: String?) : ServerClient(address, token) {
        private fun ask() { failure?.let { throw ServerException("Störung", it) } }
        override fun check() = ask()
        override fun login(code: String, verifier: String) = "geheim-$code" to user
        override fun state(): RemoteState { ask(); assertEquals("geheim-c1", token); return RemoteState(user, remote.toMap()) }
        override fun upload(csv: ByteArray): Boolean {
            ask()
            val id = csv.decodeToString().lines()[1].substringBefore(',').toLong()
            log += "lauf $id"
            if (id == REFUSED) throw ServerException("zu groß", ServerException.Problem.REJECTED)
            return remote.put(id, RemoteRun(Uploader.sha256(csv), remote[id]?.rating)) == null
        }
        override fun rate(id: Long, json: String?) { log += "bewertung $id"; remote[id] = remote[id]!!.copy(rating = json) }
        override fun logout() { log += "abmelden"; ask() }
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
        remote[3000] = RemoteRun(Uploader.sha256(RunSamples.file(900, 3000).toByteArray()), null)
        login()
        assertEquals("anna", state.user)
        assertEquals(UploadPreview(2, 0, 1), state.preview)
        assertTrue(state.backup)
        ServerSync.request(context)
        act { ServerSync.start(context) }
        assertTrue(log.toString(), log.isEmpty() && jobs.allPendingJobs.isEmpty())
        act { ServerSync.confirm(context) }
        assertEquals(listOf("lauf 1000", "lauf 2000"), log)
        assertTrue(state.status, state.status.endsWith("2 Läufe hochgeladen"))
        act { ServerSync.start(context) }
        assertTrue(state.status, state.status.endsWith("alles auf dem Server"))
        assertEquals(2, log.size)
        assertFalse("nicht im Klartext", "geheim-c1" in context.getSharedPreferences("server", 0).all.values)
    }

    @Test fun changesFollowAndDeletionsDoNot() {
        run(1000); run(2000)
        login()
        act { ServerSync.confirm(context) }
        log.clear()
        RatingStore.save(directory, 1000, RunRating(5))
        run(2000, 1200)
        act { ServerSync.start(context) }
        assertEquals(listOf("bewertung 1000", "lauf 2000"), log)
        RatingStore.delete(directory, 1000)
        File(directory, "lauftakt_2000.csv").delete()
        act { ServerSync.start(context) }
        assertEquals(setOf(1000L, 2000L), remote.keys)
        assertNull(remote[1000]!!.rating)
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
