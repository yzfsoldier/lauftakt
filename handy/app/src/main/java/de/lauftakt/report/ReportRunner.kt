package de.lauftakt.report

import de.lauftakt.tr
import android.content.Context
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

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
                job = Job(it, tr("Die App wurde beendet, bevor der Bericht fertig war. Versuche es noch einmal.", "The app was closed before the report was finished. Please try again."))
            }
            marker.delete()
        }
    }

    /** [make] blockiert, bis der Bericht da ist, und nennt dazu den Zeitpunkt seiner Entstehung. */
    @Synchronized
    fun start(context: Context, directory: File, runId: Long, make: () -> Pair<RunReport, Long>) {
        if (busy) return
        val started = Job(runId, null)
        job = started
        marker(directory).writeText("$runId")
        ReportService.cancelResult(context, runId)
        ReportService.start(context)
        val lock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lauftakt:bericht")
        scope.launch {
            // Sonst schläft das Handy bei ausgeschaltetem Bildschirm vor der Antwort ein.
            lock.acquire(MAX_DURATION_MS)
            try {
                val error = try {
                    val (report, at) = make()
                    save(directory, started, report, at)
                    null
                } catch (e: ReportException) {
                    e.message
                } catch (e: Exception) {
                    Log.e(TAG, "Bericht", e)
                    tr("Der Bericht konnte nicht erstellt werden.", "The report could not be created.")
                }
                if (finish(directory, started, error)) {
                    ReportService.notifyResult(context, runId, error)
                }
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
    private fun save(directory: File, started: Job, report: RunReport, at: Long) {
        if (job === started) write(directory, started.runId, report, at) // sonst ist der Lauf inzwischen gelöscht
    }

    /** Übernimmt einen Bericht vom eigenen Server. */
    @Synchronized
    fun take(directory: File, runId: Long, json: String, at: Long): Boolean {
        write(directory, runId, RunReport.fromJson(json) ?: return false, at)
        // Etwa „Die App wurde beendet“: Der Server war inzwischen fertig.
        if (job?.runId == runId && !busy) job = null
        return true
    }

    /** Wann der gespeicherte Bericht entstand, 0 ohne. */
    fun createdAt(directory: File, runId: Long): Long = file(directory, runId).lastModified()

    /** Der gespeicherte Bericht als JSON. */
    fun read(directory: File, runId: Long): String? = file(directory, runId).takeIf(File::exists)?.let { RunReport.fromJson(it.readText()) }?.toJson()

    private fun write(directory: File, runId: Long, report: RunReport, at: Long) {
        val temp = File(directory, "bericht.tmp")
        temp.writeText(report.toJson())
        if (!temp.renameTo(file(directory, runId))) throw IOException(tr("Bericht nicht gespeichert", "Report not saved"))
        file(directory, runId).setLastModified(at)
        reports = reports + (runId to report)
    }

    private fun marker(directory: File) = File(directory, "bericht.offen")

    private fun file(directory: File, runId: Long) = File(directory, "bericht_$runId.json")
}
