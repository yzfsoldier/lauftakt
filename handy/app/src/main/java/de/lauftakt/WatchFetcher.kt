package de.lauftakt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import de.lauftakt.history.RunRecord
import de.lauftakt.history.RunRepository
import de.lauftakt.watch.Clock
import de.lauftakt.watch.GattLink
import de.lauftakt.watch.SessionListener
import de.lauftakt.watch.WatchFile
import de.lauftakt.watch.WatchSession
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/**
 * Holt neue Läufe direkt per Bluetooth von der Uhr in den Verlauf, ohne Garmin Connect.
 * Zustand und Methoden gehören auf den Main-Thread.
 */
@SuppressLint("StaticFieldLeak") // nur der Kontext der ganzen App
object WatchFetcher {
    enum class Outcome { NEW, NOTHING, FAILED }
    fun interface Callback { fun done(outcome: Outcome) }

    /** Für die Anzeige in den Einstellungen. */
    val status: String get() = lastStatus ?: tr("Noch nicht abgerufen", "Not fetched yet")
    private var lastStatus: String? = null
    @JvmStatic var busy = false
        private set
    /** Steigt, sobald ein Abruf den Verlauf geändert hat. */
    var changes = 0
        private set
    /** Letzter gelungener Abruf nach [SystemClock.elapsedRealtime]; 0 = noch keiner. */
    private var lastSuccess = 0L

    private val main = Handler(Looper.getMainLooper())
    private val files = Executors.newSingleThreadExecutor()
    internal val clock = object : Clock {
        override fun after(ms: Long, action: () -> Unit): Clock.Cancelable {
            val task = Runnable { action() }
            main.postDelayed(task, ms)
            return Clock.Cancelable { main.removeCallbacks(task) }
        }
    }
    private var link: GattLink? = null
    private var session: WatchSession? = null
    private var callback: Callback? = null
    private var app: Context? = null
    /** Unterscheidet Abrufe, damit Nachzügler eines abgebrochenen nichts mehr bewirken. */
    private var round = 0

    @JvmStatic fun permitted(context: Context) = Build.VERSION.SDK_INT < 31 ||
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** Ob seit dem letzten gelungenen Abruf genug Zeit für einen neuen vergangen ist. */
    @JvmStatic fun due() = !busy && (lastSuccess == 0L || SystemClock.elapsedRealtime() - lastSuccess > PAUSE_MS)

    /** Holt Läufe ab [sinceMs] und ergänzt Aufzeichnungen, die schon im Verlauf stehen. */
    @SuppressLint("MissingPermission")
    @JvmStatic fun start(context: Context, sinceMs: Long, done: Callback) {
        if (busy) return done.done(Outcome.FAILED)
        val app = context.applicationContext
        callback = done
        this.app = app
        busy = true
        round++
        lastStatus = tr("Hole Läufe von der Uhr …", "Fetching runs from the watch …")
        if (!permitted(app)) return end(Outcome.FAILED, tr("Es fehlt die Erlaubnis „Geräte in der Nähe“.", "The “Nearby devices” permission is missing."))
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter?.isEnabled != true) return end(Outcome.FAILED, tr("Bluetooth ist ausgeschaltet.", "Bluetooth is switched off."))
        val watch = findWatch(adapter)
            ?: return end(Outcome.FAILED, tr("Keine gekoppelte Garmin-Uhr gefunden.", "No paired Garmin watch found."))
        val mine = round
        val link = GattLink(app, watch, ::log,
            connected = { if (mine == round) session?.start() },
            received = { if (mine == round) session?.received(it) },
            lost = { if (mine == round) end(Outcome.FAILED, tr("Uhr nicht erreichbar.", "Watch out of reach."), it) })
        this.link = link
        session = WatchSession(link, clock, phone(adapter), Import(app, sinceMs, mine))
        // Beide Verbindungen melden sich unter derselben Kennung an, deshalb nur nacheinander.
        val live = LiveLink.active ?: return link.open()
        live.pause()
        main.postDelayed({ if (mine == round) link.open() }, LiveLink.SWITCH_MS)
    }

    /** Ein beginnender Lauf hat Vorrang. */
    @JvmStatic fun cancel() {
        if (busy) end(Outcome.FAILED, tr("Abruf unterbrochen, wird nachgeholt.", "Fetching was interrupted, it will be made up for."))
    }

    private fun end(outcome: Outcome, text: String, detail: String = text) {
        if (!busy) return
        log(detail)
        round++
        session?.close()
        link?.close()
        session = null
        link = null
        busy = false
        lastStatus = text
        if (outcome != Outcome.FAILED) lastSuccess = SystemClock.elapsedRealtime()
        if (outcome == Outcome.NEW) app?.let(ServerSync::request)
        app = null
        val done = callback
        callback = null
        LiveLink.active?.resume()
        done?.done(outcome)
    }

    @SuppressLint("MissingPermission")
    internal fun findWatch(adapter: BluetoothAdapter) =
        adapter.bondedDevices.orEmpty().filter { WATCH_NAME.containsMatchIn(it.name.orEmpty()) }.minByOrNull { it.name }

    @SuppressLint("MissingPermission")
    internal fun phone(adapter: BluetoothAdapter) =
        WatchSession.Phone(adapter.name ?: Build.MODEL, Build.MANUFACTURER, Build.DEVICE)

    private fun log(line: String) { Log.i("Lauftakt", "Uhr: $line") }

    private class Import(private val context: Context, private val sinceMs: Long, private val mine: Int) : SessionListener {
        private val runs = RunRepository.shared(context)
        private val directory = RunRepository.directory(context)
        private var added = 0
        private var completed = 0
        private var failures = 0

        override fun log(line: String) = WatchFetcher.log(line)

        override fun listed(files: List<WatchFile>, load: (List<WatchFile>) -> Unit) = background({
            choose(files, done(directory), runs.load(null), sinceMs / 1000)
        }) { result ->
            result.onFailure { failures++ }
            load(result.getOrElse { emptyList() })
        }

        override fun loaded(file: WatchFile, bytes: ByteArray) = background({
            val result = runs.importFit(bytes, null)
            // Auch Radfahrten und Unlesbares nicht jedes Mal erneut laden.
            remember(directory, file)
            result
        }) { result ->
            result.onSuccess {
                added += it.added
                completed += it.completed
                if (it.added + it.completed > 0) {
                    changes++
                    StreakWidget.refresh(context)
                }
            }.onFailure { failures++ }
        }

        // Wartet über dieselbe Warteschlange, bis alle Dateien gespeichert sind.
        override fun finished() = background({}) {
            if (mine != round) return@background
            val parts = listOfNotNull(
                tr("$added ${if (added == 1) "Lauf" else "Läufe"} geholt", "$added ${if (added == 1) "run" else "runs"} fetched").takeIf { added > 0 },
                tr("$completed ${if (completed == 1) "Lauf" else "Läufe"} ergänzt", "$completed ${if (completed == 1) "run" else "runs"} completed").takeIf { completed > 0 },
            ).joinToString(", ").ifEmpty { tr("nichts Neues", "nothing new") }
            when {
                failures > 0 -> end(Outcome.FAILED, tr("Die Läufe ließen sich nicht speichern.", "The runs could not be saved."))
                added + completed > 0 -> end(Outcome.NEW, tr("Zuletzt um ${now()}: $parts", "Last at ${now()}: $parts"))
                else -> end(Outcome.NOTHING, tr("Zuletzt um ${now()}: $parts", "Last at ${now()}: $parts"))
            }
        }

        override fun failed(reason: String) {
            if (mine == round) end(Outcome.FAILED, reason)
        }

        private fun <T> background(work: () -> T, then: (Result<T>) -> Unit) {
            files.execute {
                val result = runCatching(work).onFailure { Log.e("Lauftakt", "Lauf von der Uhr", it) }
                main.post { then(result) }
            }
        }

        private fun now() = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
    }

    /** Neue Läufe und solche, zu denen schon eine Aufzeichnung der App vorliegt; älteste zuerst. */
    internal fun choose(files: List<WatchFile>, done: Set<String>, runs: List<RunRecord>, since: Long) =
        files.filter { file ->
            file.key !in done && (file.seconds >= since || runs.any {
                file.seconds in it.startedAtMs / 1000 - MARGIN_S..(it.startedAtMs + it.durationMs + it.pausedMs) / 1000 + MARGIN_S
            })
        }.sortedBy { it.seconds }

    private fun list(directory: File) = File(directory, "from_watch.txt")
    private fun done(directory: File) = list(directory).let { if (it.exists()) it.readLines().toSet() else emptySet() }
    private fun remember(directory: File, file: WatchFile) = list(directory).appendText("${file.key}\n")

    private val WATCH_NAME = Regex("forerunner|garmin", RegexOption.IGNORE_CASE)
    private const val PAUSE_MS = 30 * 60_000L
    private const val MARGIN_S = 600L
}
