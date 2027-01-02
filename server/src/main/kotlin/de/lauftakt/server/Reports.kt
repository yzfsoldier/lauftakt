package de.lauftakt.server

import de.lauftakt.tr
import de.lauftakt.report.ReportClient
import de.lauftakt.report.ReportException
import de.lauftakt.report.ReportRequest
import de.lauftakt.report.RunReport
import de.lauftakt.sync.Training
import io.ktor.http.HttpStatusCode
import org.slf4j.LoggerFactory
import java.io.Closeable
import java.time.ZoneId
import java.util.concurrent.Executors

/** Lässt ein Sprachmodell Berichte schreiben, einen nach dem anderen. Ohne [ask] gibt es nur die schon gespeicherten. */
class Reports(private val store: RunStore, private val surroundings: Surroundings, private val ask: ((String) -> RunReport)?) : Closeable {
    /** Laufende oder zuletzt gescheiterte Anfrage. */
    data class Job(val runId: Long, val error: String?)

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "berichte").apply { isDaemon = true } }
    /** Je Nutzer höchstens eine, damit niemand die Schlange füllt. */
    private val jobs = mutableMapOf<Long, Job>()

    val available: Boolean get() = ask != null

    @Synchronized fun job(userId: Long, runId: Long): Job? = jobs[userId]?.takeIf { it.runId == runId }

    /** Beginnt einen Bericht; entsteht er schon, geschieht nichts. False, wenn dieser Nutzer den Lauf nicht hat. */
    @Synchronized
    fun start(user: User, runId: Long): Boolean {
        val ask = ask ?: throw ApiError(HttpStatusCode.Conflict, tr("Auf diesem Server sind keine KI-Berichte eingerichtet.", "AI reports are not set up on this server."))
        if (store.find(user.id, runId) == null) return false
        val current = jobs[user.id]
        if (current != null && current.error == null) {
            if (current.runId == runId) return true
            throw ApiError(HttpStatusCode.Conflict, tr("Gerade entsteht der Bericht zu einem anderen Lauf.", "A report for another run is being written right now."))
        }
        jobs[user.id] = Job(runId, null)
        worker.execute(inThisLanguage {
            val error = try {
                create(user, runId, ask)
                null
            } catch (e: ReportException) {
                log.warn("Bericht nicht erstellt: {}", e.message)
                e.message
            } catch (e: Exception) {
                log.error("Bericht nicht erstellt", e)
                tr("Der Bericht konnte nicht erstellt werden.", "The report could not be created.")
            }
            finish(user.id, runId, error)
        })
        return true
    }

    @Synchronized
    private fun finish(userId: Long, runId: Long, error: String?) {
        if (error == null) jobs -= userId else jobs[userId] = Job(runId, error)
    }

    private fun create(user: User, runId: Long, ask: (String) -> RunReport) {
        surroundings.ensureWeather(user.id, runId)
        val runs = store.list(user.id)
        val (run, _) = store.load(user.id, runId) ?: return // inzwischen gelöscht
        val previous = runs.firstOrNull { it.summary.startedAtMs < runId && it.summary.distanceM >= ReportRequest.MIN_COMPARED_M }
            ?.let { store.load(user.id, it.summary.startedAtMs)?.first }
        val goal = store.training(user.id)[Training.GOAL]?.value.orEmpty()
        val report = ask(
            ReportRequest.data(
                ZoneId.of(user.timezone), run, previous, goal,
                runs.mapNotNull { r -> r.weather?.let { r.summary.startedAtMs to it } }.toMap(),
                runs.mapNotNull { r -> r.rating?.let { r.summary.startedAtMs to it } }.toMap(),
            ),
        )
        store.addReport(user.id, runId, report)
    }

    override fun close() {
        worker.shutdownNow()
    }

    companion object {
        private val log = LoggerFactory.getLogger(Reports::class.java)

        fun of(config: Config, store: RunStore, surroundings: Surroundings) =
            Reports(store, surroundings, config.ai?.let { ai -> { data -> ReportClient(ai.url, ai.key, ai.model, ai.session, ai.zeroRetention, "Lauftakt/$VERSION").create(data) } })
    }
}
