package de.lauftakt.server

import de.lauftakt.tr
import de.lauftakt.rating.Feeling
import de.lauftakt.rating.RunRating
import de.lauftakt.report.RunReport
import de.lauftakt.sync.SharedSetting
import de.lauftakt.sync.Training
import de.lauftakt.weather.Headwind
import de.lauftakt.weather.Sky
import de.lauftakt.weather.Weather
import de.lauftakt.history.RunRecord
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.time.Clock

/** Für Listen; [sky] ist das Symbol, null bei unbekanntem Wetter. */
@Serializable data class WeatherBadge(val temperature: Double, val description: String, val sky: String?, val day: Boolean)

@Serializable
data class WeatherAnswer(
    val badge: WeatherBadge, val apparent: Double, val humidity: Int, val precipitation: Double, val wind: Double, val gusts: Double,
    val windOrigin: String?, /** Anteile der Strecke, null ohne klare Richtung oder bei schwachem Wind. */ val against: Float?, val behind: Float?,
)

@Serializable data class ReportPart(val title: String, val text: String)
@Serializable data class ReportSuggestion(val text: String, val reason: String)
@Serializable
data class ReportAnswer(
    val summary: String, val points: List<ReportPart>, val suggestions: List<ReportSuggestion>, val model: String, val unknownNumbers: List<String>,
)
/** [available]: Der Server kann neue Berichte erstellen. */
@Serializable data class ReportState(val available: Boolean, val report: ReportAnswer?, val working: Boolean, val error: String?)

@Serializable data class WebRating(val effort: Int? = null, /** 1–5 */ val feeling: Int? = null, val note: String = "")
/** Null heißt: noch nicht festgelegt, beim Speichern unverändert. */
@Serializable data class TrainingValues(val goal: String? = null, val pace: Int? = null, val cadence: Int? = null, val reports: Boolean = false)

/** Für die App: [report] ist JSON von RunReport. */
@Serializable data class SyncReport(val report: String?, val at: Long, val working: Boolean, val error: String?)
@Serializable data class ReportUpload(val report: String, val at: Long)
@Serializable data class SettingValue(val value: String, val at: Long)

internal fun StoredRun.badge() = weather?.let { WeatherBadge(it.temperature, it.description, Sky.of(it.code)?.name?.lowercase(), summary.day) }

internal fun StoredRun.weatherAnswer(run: RunRecord): WeatherAnswer? = weather?.let { weather: Weather ->
    val wind = Headwind.of(run, weather)
    WeatherAnswer(
        badge()!!, weather.apparent, weather.humidity, weather.precipitation, weather.wind, weather.gusts, weather.windOrigin, wind?.against, wind?.behind,
    )
}

private fun RunReport.answer() =
    ReportAnswer(summary, points.map { ReportPart(it.title, it.text) }, suggestions.map { ReportSuggestion(it.text, it.reason) }, model, unknownNumbers)

/** Bewertung, Berichte und Trainingseinstellungen im Browser. */
internal fun Route.services(store: RunStore, reports: Reports, clock: Clock) {
    post("/runs/{id}/rating") {
        val request = call.receive<WebRating>()
        if (request.effort?.let { it in 1..RunRating.MAX_EFFORT } == false || request.feeling?.let { it in 1..Feeling.entries.size } == false ||
            request.note.length > RunRating.MAX_NOTE
        ) throw InvalidInput(tr("Diese Bewertung ist nicht gültig.", "This rating is not valid."))
        val rating = RunRating(request.effort, request.feeling?.let { Feeling.entries[it - 1] }, request.note.trim())
        call.onRun { user, id -> store.rate(user, id, rating.takeUnless { it.isEmpty }?.toJson()).takeIf { it } }
        call.respond(HttpStatusCode.NoContent)
    }
    get("/runs/{id}/report") {
        call.respond(call.onRun { user, id ->
            store.find(user, id)?.let {
                val job = reports.job(user, id)
                ReportState(reports.available, store.report(user, id)?.first?.let(RunReport::fromJson)?.answer(), job != null && job.error == null, job?.error)
            }
        })
    }
    post("/runs/{id}/report") {
        val user = call.session.user
        call.onRun { _, id -> reports.start(user, id).takeIf { it } }
        call.respond(HttpStatusCode.NoContent)
    }
    get("/me/training") {
        val values = withContext(Dispatchers.IO) { store.training(call.session.user.id) }
        call.respond(
            TrainingValues(
                values[Training.GOAL]?.value, values[Training.PACE]?.value?.toInt(), values[Training.CADENCE]?.value?.toInt(), reports.available,
            ),
        )
    }
    post("/me/training") {
        val request = call.receive<TrainingValues>()
        val userId = call.session.user.id
        withContext(Dispatchers.IO) {
            val old = store.training(userId)
            val new = mapOf(Training.GOAL to request.goal, Training.PACE to request.pace?.toString(), Training.CADENCE to request.cadence?.toString())
            // Unverändertes behält seinen Zeitpunkt, sonst überstimmte es eine Änderung auf dem Handy.
            store.saveTraining(userId, new.mapNotNull { (name, value) -> value?.takeIf { it != old[name]?.value }?.let { name to SharedSetting(it, clock.millis()) } }.toMap())
        }
        call.respond(HttpStatusCode.NoContent)
    }
}

/** Dasselbe für die App, unter dem Schutz ihres Schlüssels. */
internal fun Route.syncServices(store: RunStore, reports: Reports) {
    get("/sync/runs/{id}/report") {
        call.respond(call.onRun { user, id ->
            store.find(user, id)?.let {
                val job = reports.job(user, id)
                val report = store.report(user, id)
                SyncReport(report?.first, report?.second ?: 0, job != null && job.error == null, job?.error)
            }
        })
    }
    put("/sync/runs/{id}/report") {
        val request = call.receive<ReportUpload>()
        call.onRun { user, id -> store.putReport(user, id, request.report, request.at).takeIf { it } }
        call.respond(HttpStatusCode.NoContent)
    }
    post("/sync/runs/{id}/report") {
        val user = call.session.user
        call.onRun { _, id -> reports.start(user, id).takeIf { it } }
        call.respond(HttpStatusCode.NoContent)
    }
    put("/sync/settings") {
        val request = call.receive<Map<String, SettingValue>>()
        withContext(Dispatchers.IO) { store.saveTraining(call.session.user.id, request.mapValues { SharedSetting(it.value.value, it.value.at) }) }
        call.respond(HttpStatusCode.NoContent)
    }
}
