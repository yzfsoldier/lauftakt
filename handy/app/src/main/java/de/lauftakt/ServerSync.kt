package de.lauftakt

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import de.lauftakt.history.NameStore
import de.lauftakt.history.RunParser
import de.lauftakt.photo.PhotoStore
import de.lauftakt.history.RunRepository
import de.lauftakt.map.TileClient
import de.lauftakt.photo.Photo
import de.lauftakt.social.Audience
import de.lauftakt.sync.RemoteProfile
import de.lauftakt.sync.ServerClient
import de.lauftakt.sync.ServerException
import de.lauftakt.sync.SharedLink
import de.lauftakt.sync.ServerException.Problem
import de.lauftakt.rating.RatingStore
import de.lauftakt.report.ReportException
import de.lauftakt.report.ReportRunner
import de.lauftakt.report.RunReport
import de.lauftakt.social.Likes
import de.lauftakt.social.Notice
import de.lauftakt.sync.Feed
import de.lauftakt.sync.FollowChange
import de.lauftakt.sync.People
import de.lauftakt.sync.Person
import de.lauftakt.sync.PersonRuns
import de.lauftakt.sync.Step
import de.lauftakt.sync.SyncMemory
import de.lauftakt.sync.Syncer
import de.lauftakt.ui.Answer
import de.lauftakt.ui.SeenRun
import de.lauftakt.weather.WeatherStore
import de.lauftakt.ui.ServerState
import de.lauftakt.ui.ShareResult
import de.lauftakt.update.Updater
import de.lauftakt.ui.SyncPreview
import de.lauftakt.ui.TrashResult
import de.lauftakt.weather.Weather
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Gleicht Läufe und Bewertungen mit dem eigenen Server ab. Bis der Nutzer beiden Richtungen zugestimmt hat, lädt die App nur hoch.
 * Zustand und Methoden gehören auf den Main-Thread.
 */
object ServerSync {
    var busy = false
        private set
    /** Steigt, sobald ein Abgleich den Verlauf geändert hat. */
    var changes = 0
        private set
    private var status = ""
    private var preview: SyncPreview? = null
    private var memory: SyncMemory? = null
    /** Während des Abgleichs hat sich etwas geändert. */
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
            account.address.removePrefix("https://"), account.shownName.takeIf { account.connected }, account.confirmed, account.twoWay, busy, status, preview, backup(context).exists(), account.sharing, account.trash && account.twoWay, account.profile, account.requests, account.notices, account.likes, account.feed,
        )
    }

    /** Prüft die Adresse und öffnet danach mit [browse] die Anmeldeseite im Browser. */
    internal fun login(context: Context, input: String, browse: (Uri) -> Unit) {
        if (busy) return
        val address = ServerClient.normalizeAddress(input)
        if (address == null) {
            status = tr("Diese Adresse ist ungültig. Sie braucht HTTPS, etwa https://lauf.example.de.", "This address is not valid. It needs HTTPS, for example https://lauf.example.de.")
            return
        }
        work(tr("Prüfe den Server …", "Checking the server …")) {
            withContext(Dispatchers.IO) { client(address, null).check() }
            browse(account(context).begin(address, Build.MODEL))
            tr("Bitte im Browser anmelden und dort „Verbinden“ antippen.", "Please sign in in the browser and tap “Connect” there.")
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
            status = tr("Die Anmeldung passt nicht zu dieser App. Bitte versuche es noch einmal.", "This sign-in does not match the app. Please try again.")
            return true
        }
        work(tr("Melde an …", "Signing in …")) {
            val (token, user) = withContext(Dispatchers.IO) { client(login.address, null).login(code, login.verifier) }
            val account = account(app)
            account.connect(token, user)
            // Was mit einem anderen Konto abgeglichen war, sagt über dieses nichts.
            if (account.owner != account.account) withContext(Dispatchers.IO) { memory(app).clear() }
            prepare(app)
        }
        return true
    }

    /** Beim Öffnen der App. */
    internal fun opened(context: Context) {
        val account = account(context)
        planNotices(context)
        if (busy || !account.connected) return
        if (!account.confirmed) {
            if (preview == null) check(context)
        } else if (lastSuccess == 0L || SystemClock.elapsedRealtime() - lastSuccess > PAUSE_MS) start(context)
    }

    /** Vergleicht noch einmal, ohne etwas zu ändern. */
    internal fun check(context: Context) {
        if (!busy && account(context).connected) work(tr("Vergleiche mit dem Server …", "Comparing with the server …")) { prepare(context.applicationContext) }
    }

    /** Sichert die Läufe in der App und zählt, was der Abgleich ändern würde. */
    private suspend fun prepare(app: Context): String {
        val account = account(app)
        val syncer = syncer(app)
        val recording = recording()
        preview = withContext(Dispatchers.IO) {
            val (plan, onServer) = syncer.plan(recording)
            val file = backup(app)
            file.parentFile!!.mkdirs()
            val temp = File(file.path + ".tmp")
            RunRepository.shared(app).exportAll(temp.outputStream(), recording)
            if (!temp.renameTo(file)) throw java.io.IOException(tr("Sicherung nicht gespeichert", "Backup not saved"))
            fun count(vararg steps: Step) = plan.count { task -> task.steps.any { it in steps } }
            SyncPreview(
                count(Step.UPLOAD_NEW, Step.RESTORE), count(Step.DOWNLOAD_NEW), plan.count { it.local != null && it.remote != null && it.steps.isNotEmpty() },
                count(Step.DELETE_HERE), count(Step.DELETE_THERE), onServer, account.owner.takeIf { it.isNotEmpty() && it != account.account }?.let { tr(it, it.replace(" auf ", " on ")) },
            )
        }
        return ""
    }

    /** Der Nutzer hat die Vorschau bestätigt. */
    internal fun confirm(context: Context) {
        val account = account(context)
        if (busy || !account.connected) return
        account.confirm()
        preview = null
        start(context)
    }

    /** Gleicht ab. [done] erfährt, ob sich ein späterer Versuch lohnt. */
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
        work(tr("Gleiche ab …", "Syncing …"), { problem ->
            val retry = problem == Problem.UNREACHABLE
            if (done != null) done(retry) else if (retry) schedule(app)
            if (again && problem == null) schedule(app)
        }) {
            val syncer = syncer(app)
            val twoWay = account(app).twoWay
            val recording = recording()
            val result = withContext(Dispatchers.IO) {
                syncer.sync(recording, rejected, twoWay) { part, total -> scope.launch { if (busy) status = tr("Gleiche ab: $part von $total", "Syncing: $part of $total") } }
            }
            if (result.changedPhone) changed(app)
            planNotices(app)
            if ((account(app).requests ?: 0) > 0 || account(app).knownRequests.isNotEmpty()) requestsOf(app)
            lastSuccess = SystemClock.elapsedRealtime()
            tr("Zuletzt um ${LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))}: ${describe(result)}", "Last at ${LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))}: ${describe(result)}")
        }
    }

    private fun changed(app: Context) {
        changes++
        StreakWidget.refresh(app)
    }

    /** Es gibt etwas Neues. Gleicht ab, sobald Internet da ist, auch wenn die App dann nicht offen ist. */
    @JvmStatic @JvmOverloads fun request(context: Context, /** Wartet, falls gleich noch mehr folgt. */ delayMs: Long = 0) {
        if (!account(context).confirmed) return
        if (busy) again = true else schedule(context, delayMs)
    }

    /** Vor dem Löschen in der App aufrufen, nicht auf dem Main-Thread. Ohne diese Marke käme der Lauf vom Server zurück. */
    internal fun deleting(context: Context, id: Long) {
        if (account(context).owner.isNotEmpty()) memory(context).deletedHere(id)
    }

    /** Entfernt einen Lauf und alles, was die App dazu gespeichert hat. Nicht auf dem Main-Thread. */
    internal fun remove(context: Context, id: Long, recording: String?) {
        val directory = RunRepository.directory(context)
        RunRepository.shared(context).delete(id, recording)
        ReportRunner.delete(context.applicationContext, directory, id)
        WeatherStore.delete(directory, id)
        RatingStore.delete(directory, id)
        NameStore.delete(directory, id)
        PhotoStore.folder(directory).forget(id)
    }

    internal fun logout(context: Context) {
        val app = context.applicationContext
        val account = account(app)
        if (busy) return
        context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        work(tr("Melde ab …", "Signing out …")) {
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
            if (gone) tr("Abgemeldet.", "Signed out.") else tr("Abgemeldet. Der Server war nicht erreichbar, entferne das Gerät dort unter „Konto“.", "Signed out. The server could not be reached, so remove the device there under “Account”.")
        }
    }

    internal fun backup(context: Context) = File(context.filesDir, "backup/before-sync.zip")

    /** Leer für OpenStreetMap. */
    internal fun mapKey(context: Context): String = account(context).mapKey

    /** Der Server erstellt KI-Berichte, das Handy braucht dafür kein eigenes Sprachmodell. */
    internal fun reports(context: Context): Boolean = account(context).reports

    /** Womit [ReportRunner] den Server nach einem Bericht fragt. Vorher gleicht er ab, damit Lauf, Bewertung und Ziel dort sind. */
    internal fun reporter(context: Context, id: Long): () -> Pair<RunReport, Long> {
        val app = context.applicationContext
        val recording = recording()
        val twoWay = account(app).twoWay
        val syncer = try { syncer(app) } catch (e: ServerException) { return { throw ReportException(e.message.orEmpty()) } }
        return {
            try {
                if (syncer.sync(recording, rejected, twoWay) { _, _ -> }.changedPhone) scope.launch { changed(app) }
                syncer.report(id)
            } catch (e: ServerException) {
                throw ReportException(e.message.orEmpty())
            }
        }
    }

    internal suspend fun sharedLink(context: Context, id: Long): ShareResult = sharing(context) { it.sharedLink(id) }

    /** Gleicht vorher ab, damit der Lauf und seine letzten Ergänzungen auf dem Server sind. */
    internal suspend fun share(context: Context, id: Long, hideEnds: Boolean): ShareResult = sharing(context, sync = true) { it.share(id, hideEnds) }

    internal suspend fun unshare(context: Context, id: Long): ShareResult = sharing(context) {
        it.unshare(id)
        SharedLink()
    }

    private suspend fun sharing(context: Context, sync: Boolean = false, action: (ServerClient) -> SharedLink): ShareResult =
        ask(context) { client, syncNow ->
            if (sync) syncNow()
            action(client)
        }.let { (link, error) -> ShareResult(link, error) }

    /** Gleicht vorher ab, damit auch gerade erst in der App Gelöschtes darin liegt. */
    internal suspend fun trash(context: Context): TrashResult = trashed(context) { _, sync -> sync() }

    /** Gleicht danach ab, damit der Lauf gleich wieder auf dem Handy ist. */
    internal suspend fun restore(context: Context, id: Long): TrashResult = trashed(context) { client, sync ->
        client.restore(id)
        sync()
    }

    internal suspend fun purge(context: Context, id: Long): TrashResult = trashed(context) { client, _ -> client.purge(id) }

    private suspend fun trashed(context: Context, action: (ServerClient, sync: () -> Unit) -> Unit): TrashResult =
        ask(context) { client, sync ->
            action(client, sync)
            client.trash()
        }.let { (runs, error) -> TrashResult(runs, error) }

    /** Leer, wenn es geklappt hat, sonst der Grund. */
    internal suspend fun rename(context: Context, firstName: String, lastName: String): String = changeProfile(context) { it.rename(firstName, lastName) }

    internal suspend fun changeTimezone(context: Context, timezone: String): String = changeProfile(context) { it.changeTimezone(timezone) }

    internal suspend fun changePrivacy(context: Context, runs: Audience?, open: Boolean?, picture: Audience? = null, bio: Audience? = null): String = changeProfile(context) { it.changePrivacy(runs, open, picture, bio) }

    internal suspend fun changeBio(context: Context, bio: String): String = changeProfile(context) { it.changeBio(bio) }

    internal suspend fun savePicture(context: Context, picture: Uri): String {
        val image = withContext(Dispatchers.IO) { ProfilePicture.prepare(context, picture) }
            ?: return tr("Dieses Bild ist nicht lesbar. Bitte nimm ein anderes.", "This picture cannot be read. Please use another one.")
        return changeProfile(context) { it.savePicture(image) }
    }

    internal suspend fun removePicture(context: Context): String = changeProfile(context) { it.removePicture() }

    private suspend fun changeProfile(context: Context, change: (ServerClient) -> RemoteProfile): String =
        ask(context) { client, _ -> change(client) }.let { (profile, error) ->
            if (profile != null) account(context).setProfile(profile)
            error
        }

    /** Profilbild mit dem Stand [version], nach dem ersten Mal ohne Verbindung. Null, wenn es gerade nicht zu bekommen ist. */
    internal suspend fun picture(context: Context, version: Long): Bitmap? =
        withContext(Dispatchers.IO) { ProfilePicture.load(context, version) }
            ?: ask(context) { client, _ -> client.picture() }.first?.let { withContext(Dispatchers.IO) { ProfilePicture.store(context, version, it) } }

    internal suspend fun people(context: Context): Answer<People> = requestsOf(context, shown = true)

    /** Fragt nach Anfragen und meldet neue. [shown]: Der Nutzer sieht sie gerade selbst. */
    private suspend fun requestsOf(context: Context, shown: Boolean = false): Answer<People> = answer(context) { it.people() }.also { answer ->
        val requests = answer.value?.requests ?: return@also
        val account = account(context)
        account.requests = requests.size
        val known = account.knownRequests
        val now = requests.associateBy { "${it.id}" }
        for (person in if (shown) known + now.keys else known - now.keys) FriendNotices.cancel(context, person)
        if (!shown && account.notices?.follow?.app == true) for ((id, person) in now) if (id !in known) FriendNotices.show(context, person)
        // Auch ohne Meldung merken, sonst käme beim Einschalten alles Alte auf einmal.
        account.knownRequests = now.keys
    }

    /** Aus [FriendNoticeJob]. */
    internal fun checkRequests(context: Context, done: () -> Unit) {
        val app = context.applicationContext
        if (account(app).notices?.follow?.app != true) return done()
        scope.launch {
            try { requestsOf(app) } catch (e: Exception) { Log.w("Lauftakt", "Anfragen nicht abgerufen", e) }
            done()
        }
    }

    private fun planNotices(context: Context) = FriendNoticeJob.plan(context, account(context).notices?.follow?.app == true)

    internal suspend fun changeFollowNotice(context: Context, notice: Notice): String {
        val changed = answer(context) { it.changeFollowNotice(notice) }
        changed.value?.let { account(context).notices = it }
        planNotices(context)
        return changed.error
    }

    internal suspend fun findPeople(context: Context, text: String): Answer<List<Person>> = answer(context) { it.findPeople(text) }

    internal suspend fun person(context: Context, id: Long): Answer<PersonRuns> = answer(context) { it.person(id) }

    internal suspend fun changeFollow(context: Context, id: Long, change: FollowChange): String = answer(context) { it.changeFollow(id, change) }.error

    internal suspend fun seenRun(context: Context, person: Long, run: Long): Answer<SeenRun> = answer(context) { client ->
        val found = client.seenRun(person, run)
        val record = RunParser.parse(found.csv.lineSequence()) ?: throw ServerException(tr("Diese Aufzeichnung ist nicht lesbar.", "This recording cannot be read."), Problem.REJECTED)
        val photos = found.photos.mapNotNull { (id, caption) -> Photo.of(record.id, id)?.let { it to caption } }
        SeenRun(record, found.name, found.weather?.let(Weather::fromJson), photos.map { it.first }, photos.filter { it.second.isNotEmpty() }.toMap(), found.likes)
    }

    internal suspend fun feed(context: Context, before: Long?): Answer<Feed> = answer(context) { it.feed(before) }

    internal suspend fun like(context: Context, person: Long, run: Long, on: Boolean): Answer<Likes> = answer(context) { it.like(person, run, on) }

    /** Bleibt nicht auf dem Handy liegen. */
    internal suspend fun seenPhoto(context: Context, person: Long, photo: Photo, side: Int): Bitmap? =
        answer(context) { it.seenPhoto(person, photo) }.value?.let { withContext(Dispatchers.Default) { PhotoStore.bitmap(it, side) } }

    internal suspend fun personPicture(context: Context, person: Long): Bitmap? =
        answer(context) { it.personPicture(person) }.value?.let { withContext(Dispatchers.Default) { PhotoStore.bitmap(it, 512) } }

    private suspend fun <T : Any> answer(context: Context, action: (ServerClient) -> T): Answer<T> = ask(context) { client, _ -> action(client) }.let { (value, error) -> Answer(value, error) }

    /** Fragt den Server außerhalb des Abgleichs. Ohne Ergebnis steht an zweiter Stelle der Grund. */
    private suspend fun <T : Any> ask(context: Context, action: (ServerClient, sync: () -> Unit) -> T): Pair<T?, String> {
        val app = context.applicationContext
        val account = account(app)
        val recording = recording()
        val twoWay = account.twoWay
        return try {
            val syncer = syncer(app)
            withContext(Dispatchers.IO) {
                action(client(account.address, account.token())) {
                    if (syncer.sync(recording, rejected, twoWay) { _, _ -> }.changedPhone) scope.launch { changed(app) }
                } to ""
            }
        } catch (e: ServerException) {
            if (e.problem == Problem.LOGGED_OUT) forget(app)
            null to e.message.orEmpty()
        }
    }

    /** Womit die App auf GitHub nach Updates sucht; leer, wenn sie keinen Schlüssel hat. */
    internal fun updateKey(context: Context): String = account(context).updateKey.ifEmpty { Settings(context).oldUpdateKey() }

    internal fun hasUpdateKey(context: Context): Boolean = account(context).hasUpdateKey || Settings(context).oldUpdateKey().isNotEmpty()

    private fun setMapKey(context: Context, key: String) {
        val account = account(context)
        if (account.mapKey == key) return
        account.mapKey = key
        TileClient.clearCache(context.cacheDir)
    }

    private fun forget(context: Context) {
        for (person in account(context).knownRequests) FriendNotices.cancel(context, person)
        account(context).disconnect()
        planNotices(context)
        ProfilePicture.clear(context)
        if (!hasUpdateKey(context)) Updater.reset()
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
                tr("Das hat nicht geklappt: ${e.message ?: e.javaClass.simpleName}", "That did not work: ${e.message ?: e.javaClass.simpleName}")
            }
            busy = false
            status = result
            finished(problem)
        }
    }

    /** Meldet die App ab, wenn der Server ihren Schlüssel nicht mehr kennt. */
    private fun syncer(app: Context): Syncer {
        val account = account(app)
        val token = account.token() ?: run {
            forget(app)
            throw ServerException(tr("Die Anmeldung ist verloren gegangen. Bitte melde dich neu an.", "The sign-in has been lost. Please sign in again."), Problem.LOGGED_OUT)
        }
        val recording = recording()
        return Syncer(
            client(account.address, token), RunRepository.shared(app), RunRepository.directory(app), memory(app),
            remove = { remove(app, it, recording) }, settings = TrainingStore(app),
            seen = {
                setMapKey(app, it.mapKey.orEmpty())
                account.reports = it.reports
                account.updateKey = it.updateKey.orEmpty()
                account.sharing = it.sharing
                account.trash = it.trash
                account.requests = it.requests
                account.notices = it.notices
                account.likes = it.likes
                account.feed = it.feed
                account.setProfile(it.profile, it.firstName)
                if (it.updateKey != null) Settings(app).forgetOldUpdateKey()
            },
            loggedOut = { scope.launch { forget(app) } },
        )
    }

    private fun schedule(context: Context, delayMs: Long = 0) {
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, SyncJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setBackoffCriteria(10 * 60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .apply { if (delayMs > 0) setMinimumLatency(delayMs) }
            .build()
        context.getSystemService(JobScheduler::class.java).schedule(job)
    }

    private fun describe(result: Syncer.Result) = listOfNotNull(
        tr("${count(result.added)} hochgeladen", "${count(result.added)} uploaded").takeIf { result.added > 0 },
        tr("${count(result.fetched)} geholt", "${count(result.fetched)} fetched").takeIf { result.fetched > 0 },
        tr("${count(result.updated + result.updatedHere)} aktualisiert", "${count(result.updated + result.updatedHere)} updated").takeIf { result.updated + result.updatedHere > 0 },
        tr("${count(result.deletedThere + result.deletedHere)} gelöscht", "${count(result.deletedThere + result.deletedHere)} deleted").takeIf { result.deletedThere + result.deletedHere > 0 },
        (if (result.reports == 1) tr("1 Bericht abgeglichen", "1 report synced") else tr("${result.reports} Berichte abgeglichen", "${result.reports} reports synced")).takeIf { result.reports > 0 },
        (if (result.photos == 1) tr("1 Bild abgeglichen", "1 picture synced") else tr("${result.photos} Bilder abgeglichen", "${result.photos} pictures synced")).takeIf { result.photos > 0 },
        tr("${count(result.rejected)} nicht angenommen (${result.reason})", "${count(result.rejected)} not accepted (${result.reason})").takeIf { result.rejected > 0 },
    ).joinToString(", ").ifEmpty { tr("alles auf dem gleichen Stand", "everything up to date") }

    private fun count(runs: Int) = if (runs == 1) tr("1 Lauf", "1 run") else tr("$runs Läufe", "$runs runs")
    /** Die laufende Aufzeichnung bleibt außen vor, bis sie fertig ist. */
    private fun recording() = WatchService.recording.ifEmpty { null }
    private fun account(context: Context) = ServerAccount(context, vault)

    /** Immer dieselbe, damit Löschen und Abgleich nicht aneinander vorbei schreiben. */
    private fun memory(context: Context): SyncMemory = synchronized(this) {
        val file = File(context.filesDir, "synced.json")
        memory?.takeIf { it.file == file } ?: SyncMemory(file).also { memory = it }
    }

    private const val JOB_ID = 1
    private const val PAUSE_MS = 10 * 60_000L
}

/** Startet den Abgleich im Hintergrund, sobald Android Internet meldet. */
class SyncJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        ServerSync.start(this) { retry -> jobFinished(params, retry) }
        return true
    }

    // Unterbrochenes lässt sich gefahrlos wiederholen.
    override fun onStopJob(params: JobParameters) = true
}
