package de.lauftakt

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import de.lauftakt.history.RunRepository
import de.lauftakt.sync.ServerClient
import de.lauftakt.sync.ServerException
import de.lauftakt.sync.ServerException.Problem
import de.lauftakt.sync.Uploader
import de.lauftakt.ui.ServerState
import de.lauftakt.ui.UploadPreview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Lädt Läufe und Bewertungen auf den eigenen Server. Holt von dort nichts und ändert nichts auf dem Handy.
 * Zustand und Methoden gehören auf den Main-Thread.
 */
object ServerSync {
    var busy = false
        private set
    private var status = ""
    private var preview: UploadPreview? = null
    /** Während des Hochladens hat sich etwas geändert. */
    private var again = false
    private var lastSuccess = 0L
    /** Prüfsummen, die der Server nicht annimmt; bis zum nächsten Start der App nicht erneut schicken. */
    private val rejected = mutableSetOf<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    internal var vault: Vault = KeystoreVault
    internal var client: (address: String, token: String?) -> ServerClient = ::ServerClient

    internal fun state(context: Context): ServerState {
        val account = account(context)
        return ServerState(
            account.address.removePrefix("https://"), account.user.takeIf { account.connected }, account.confirmed, busy, status, preview, backup(context).exists(),
        )
    }

    /** Prüft die Adresse und öffnet danach mit [browse] die Anmeldeseite im Browser. */
    internal fun login(context: Context, input: String, browse: (Uri) -> Unit) {
        if (busy) return
        val address = ServerClient.normalizeAddress(input)
        if (address == null) {
            status = "Diese Adresse ist ungültig. Sie braucht HTTPS, etwa https://lauf.example.de."
            return
        }
        work("Prüfe den Server …") {
            withContext(Dispatchers.IO) { client(address, null).check() }
            browse(account(context).begin(address, Build.MODEL))
            "Bitte im Browser anmelden und dort „Verbinden“ antippen."
        }
    }

    /** Der Browser hat die App mit [link] wieder geöffnet. False, wenn sie darauf nicht wartet. */
    internal fun finishLogin(context: Context, link: Uri): Boolean {
        val app = context.applicationContext
        if (busy) return false
        // Fehlt die eigene Anfrage, ist es ein alter oder fremder Link.
        val login = account(app).takeLogin() ?: return false
        val code = link.getQueryParameter("code")
        if (code == null || link.getQueryParameter("state") != login.state) {
            status = "Die Anmeldung passt nicht zu dieser App. Bitte versuche es noch einmal."
            return true
        }
        work("Melde an …") {
            val (token, user) = withContext(Dispatchers.IO) { client(login.address, null).login(code, login.verifier) }
            account(app).connect(token, user)
            prepare(app)
        }
        return true
    }

    /** Beim Öffnen der App. */
    internal fun opened(context: Context) {
        val account = account(context)
        if (busy || !account.connected) return
        if (!account.confirmed) {
            if (preview == null) check(context)
        } else if (lastSuccess == 0L || SystemClock.elapsedRealtime() - lastSuccess > PAUSE_MS) start(context)
    }

    /** Vergleicht noch einmal, ohne etwas hochzuladen. */
    internal fun check(context: Context) {
        if (!busy && account(context).connected) work("Vergleiche mit dem Server …") { prepare(context.applicationContext) }
    }

    /** Sichert die Läufe in der App und zählt, was hochzuladen wäre. */
    private suspend fun prepare(app: Context): String {
        val account = account(app)
        val uploader = uploader(app)
        val recording = recording()
        preview = withContext(Dispatchers.IO) {
            val (plan, onServer) = uploader.plan(recording)
            val file = backup(app)
            file.parentFile!!.mkdirs()
            val temp = File(file.path + ".tmp")
            RunRepository.shared(app).exportAll(temp.outputStream(), recording)
            if (!temp.renameTo(file)) throw java.io.IOException("Sicherung nicht gespeichert")
            UploadPreview(plan.count { it.isNew }, plan.count { !it.isNew }, onServer, account.owner.takeIf { it.isNotEmpty() && it != account.account })
        }
        return ""
    }

    /** Der Nutzer hat die Vorschau bestätigt. */
    internal fun confirm(context: Context) {
        val account = account(context)
        if (busy || !account.connected) return
        if (account.owner != account.account) uploadedFile(context).delete()
        account.confirm()
        preview = null
        start(context)
    }

    /** Lädt hoch, was fehlt. [done] erfährt, ob sich ein späterer Versuch lohnt. */
    internal fun start(context: Context, done: ((retry: Boolean) -> Unit)? = null) {
        val app = context.applicationContext
        if (!account(app).confirmed) {
            done?.invoke(false)
            return
        }
        if (busy) {
            again = true
            done?.invoke(false)
            return
        }
        again = false
        work("Lade hoch …", { problem ->
            val retry = problem == Problem.UNREACHABLE
            if (done != null) done(retry) else if (retry) schedule(app)
            if (again && problem == null) schedule(app)
        }) {
            val uploader = uploader(app)
            val recording = recording()
            val result = withContext(Dispatchers.IO) {
                uploader.upload(recording, rejected) { part, total -> scope.launch { if (busy) status = "Lade hoch: $part von $total" } }
            }
            lastSuccess = SystemClock.elapsedRealtime()
            "Zuletzt um ${LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))}: ${describe(result)}"
        }
    }

    /** Es gibt etwas Neues. Lädt hoch, sobald Internet da ist, auch wenn die App dann nicht offen ist. */
    @JvmStatic fun request(context: Context) {
        if (!account(context).confirmed) return
        if (busy) again = true else schedule(context)
    }

    internal fun logout(context: Context) {
        val app = context.applicationContext
        val account = account(app)
        if (busy) return
        context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        work("Melde ab …") {
            val token = account.token()
            val gone = token == null || withContext(Dispatchers.IO) {
                try {
                    client(account.address, token).logout()
                    true
                } catch (e: ServerException) {
                    e.problem == Problem.LOGGED_OUT
                }
            }
            forget(app)
            if (gone) "Abgemeldet." else "Abgemeldet. Der Server war nicht erreichbar, entferne das Gerät dort unter „Konto“."
        }
    }

    internal fun backup(context: Context) = File(context.filesDir, "sicherung/vor-abgleich.zip")

    private fun forget(context: Context) {
        account(context).disconnect()
        preview = null
        lastSuccess = 0
        rejected.clear()
    }

    /** Führt [action] aus; ihr Ergebnis oder der Fehler wird zum [status]. */
    private fun work(text: String, finished: (Problem?) -> Unit = {}, action: suspend () -> String) {
        busy = true
        status = text
        scope.launch {
            var problem: Problem? = null
            val result = try {
                action()
            } catch (e: ServerException) {
                problem = e.problem
                e.message.orEmpty()
            } catch (e: Exception) {
                Log.e("Lauftakt", "Server", e)
                problem = Problem.UNSUITABLE
                "Das hat nicht geklappt: ${e.message ?: e.javaClass.simpleName}"
            }
            busy = false
            status = result
            finished(problem)
        }
    }

    /** Meldet die App ab, wenn der Server ihren Schlüssel nicht mehr kennt. */
    private fun uploader(app: Context): Uploader {
        val account = account(app)
        val token = account.token() ?: run {
            forget(app)
            throw ServerException("Die Anmeldung ist verloren gegangen. Bitte melde dich neu an.", Problem.LOGGED_OUT)
        }
        return Uploader(client(account.address, token), RunRepository.shared(app), RunRepository.directory(app), uploadedFile(app)) {
            scope.launch { forget(app) }
        }
    }

    private fun schedule(context: Context) {
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, SyncJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setBackoffCriteria(10 * 60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .build()
        context.getSystemService(JobScheduler::class.java).schedule(job)
    }

    private fun describe(result: Uploader.Result) = listOfNotNull(
        "${count(result.added)} hochgeladen".takeIf { result.added > 0 },
        "${count(result.updated)} aktualisiert".takeIf { result.updated > 0 },
        "${count(result.rejected)} nicht angenommen (${result.reason})".takeIf { result.rejected > 0 },
    ).joinToString(", ").ifEmpty { "alles auf dem Server" }

    private fun count(runs: Int) = if (runs == 1) "1 Lauf" else "$runs Läufe"
    /** Die laufende Aufzeichnung bleibt außen vor, bis sie fertig ist. */
    private fun recording() = WatchService.recording.ifEmpty { null }
    private fun account(context: Context) = ServerAccount(context, vault)
    private fun uploadedFile(context: Context) = File(context.filesDir, "hochgeladen.json")

    private const val JOB_ID = 1
    private const val PAUSE_MS = 10 * 60_000L
}

/** Startet das Hochladen im Hintergrund, sobald Android Internet meldet. */
class SyncJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        ServerSync.start(this) { retry -> jobFinished(params, retry) }
        return true
    }

    // Unterbrochenes lässt sich gefahrlos wiederholen.
    override fun onStopJob(params: JobParameters) = true
}
