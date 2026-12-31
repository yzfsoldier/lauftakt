package de.lauftakt.test.report

import android.content.Context
import android.os.PowerManager
import android.util.Log
import de.lauftakt.test.history.RunRecord
import de.lauftakt.test.rating.RatingStore
import de.lauftakt.test.weather.WeatherStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.time.ZoneId

/**
 * Erstellt Berichte im Hintergrund und bewahrt sie neben den Läufen auf. Hängt am Prozess statt
 * am Bildschirm; [ReportService] schützt ihn, solange ein Bericht entsteht.
 */
object ReportRunner {
    /** Laufende oder zuletzt gescheiterte Anfrage. */
    data class Job(val runId: Long, val error: String?)

    private const val TAG = "Lauftakt"
    private const val MAX_DURATION_MS = 25 * 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile var reports: Map<Long, RunReport> = emptyMap()
        private set
    @Volatile var job: Job? = null
        private set
    val busy: Boolean get() = job.let { it != null && it.error == null }

    @Synchronized
    fun load(directory: File) {
        reports = directory.listFiles().orEmpty().mapNotNull { file ->
            val id = file.name.removeSurrounding("bericht_", ".json").toLongOrNull() ?: return@mapNotNull null
            try {
                RunReport.fromJson(file.readText())?.let { id to it }
            } catch (e: IOException) {
                Log.w(TAG, "${file.name} nicht lesbar", e)
                null
            }
        }.toMap()
        // Die Markierung bleibt nur liegen, wenn die App mitten in der Arbeit beendet wurde.
        val marker = marker(directory)
        if (!busy && marker.exists()) {
            marker.readText().toLongOrNull()?.let {
                job = Job(it, "Die App wurde beendet, bevor der Bericht fertig war. Versuche es noch einmal.")
            }
            marker.delete()
        }
    }

    @Synchronized
    fun start(
        context: Context, directory: File, run: RunRecord, previous: RunRecord?, goal: String, client: ReportClient,
    ) {
        if (busy) return
        val started = Job(run.id, null)
        job = started
        marker(directory).writeText("${run.id}")
        ReportService.cancelResult(context, run.id)
        ReportService.start(context)
        val lock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lauftakt:bericht")
        scope.launch {
            // Sonst schläft das Handy bei ausgeschaltetem Bildschirm vor der Antwort ein.
            lock.acquire(MAX_DURATION_MS)
            try {
                val error = try {
                    val report = client.create(ReportRequest.data(ZoneId.systemDefault(), run, previous, goal, WeatherStore.weather, RatingStore.ratings))
                    save(directory, started, report)
                    null
                } catch (e: ReportException) {
                    e.message
                } catch (e: Exception) {
                    Log.e(TAG, "Bericht", e)
                    "Der Bericht konnte nicht erstellt werden."
                }
                if (finish(directory, started, error)) ReportService.notifyResult(context, run.id, error)
            } finally {
                ReportService.stopWhenIdle()
                if (lock.isHeld) lock.release()
            }
        }
    }

    /** Verwirft auch einen Bericht, der gerade noch entsteht. */
    @Synchronized
    fun delete(context: Context, directory: File, runId: Long) {
        if (job?.runId == runId) {
            job = null
            marker(directory).delete()
            ReportService.stopWhenIdle()
        }
        ReportService.cancelResult(context, runId)
        file(directory, runId).delete()
        reports = reports - runId
    }

    @Synchronized
    private fun finish(directory: File, started: Job, error: String?): Boolean {
        if (job !== started) return false
        marker(directory).delete()
        job = error?.let { started.copy(error = it) }
        return true
    }

    @Synchronized
    private fun save(directory: File, started: Job, report: RunReport) {
        if (job !== started) return // Lauf inzwischen gelöscht
        val runId = started.runId
        val temp = File(directory, "bericht.tmp")
        temp.writeText(report.toJson())
        if (!temp.renameTo(file(directory, runId))) throw IOException("Bericht nicht gespeichert")
        reports = reports + (runId to report)
    }

    private fun marker(directory: File) = File(directory, "bericht.offen")

    private fun file(directory: File, runId: Long) = File(directory, "bericht_$runId.json")
}
