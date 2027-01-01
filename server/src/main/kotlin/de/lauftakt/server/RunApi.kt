package de.lauftakt.server

import de.lauftakt.tr
import de.lauftakt.history.RunParser
import de.lauftakt.history.RunPoint
import de.lauftakt.history.RunRecord
import de.lauftakt.history.Slope
import de.lauftakt.place.RunName
import de.lauftakt.rating.RunRating
import de.lauftakt.stats.Period
import de.lauftakt.stats.Record
import de.lauftakt.stats.Statistics
import de.lauftakt.stats.WeeklyDistance
import de.lauftakt.stats.Summary
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.request.receiveStream
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

@Serializable data class RatingAnswer(val effort: Int?, val effortLabel: String?, val feeling: String?, val symbol: String?, /** 1–5 */ val level: Int?, val note: String)

@Serializable
data class RunRow(
    val id: Long, val name: String, val distanceM: Int, val durationMs: Long, val pace: Int, val symbol: String?, val hasRoute: Boolean,
    val weather: WeatherBadge?, /** Für die Suche. */ val note: String? = null, val likes: Int = 0, /** Mein Like ist dabei, nur bei Läufen anderer. */ val liked: Boolean = false,
    /** Für die Karte in der Liste, siehe RouteLine. Nur im Verlauf und bei Freunden, leer ohne Strecke. */ val route: String = "",
)

/** Leer heißt automatisch. [changedAt] nur von der App. */
@Serializable data class NameRequest(val name: String, val changedAt: Long? = null)

@Serializable data class SplitAnswer(val label: String, val pace: Int)

/** Verlauf des Laufs, je Messwert eine Liste; gleiche Stellen gehören zusammen. */
@Serializable
data class Course(
    val distanceM: List<Int>, val pace: List<Float?>, val targetPace: List<Float?>, val heartRate: List<Float?>, val altitudeM: List<Float?>,
    val slope: List<Float?>, val latitude: List<Double?>, val longitude: List<Double?>, val contactMs: List<Float?>,
    val oscillationCm: List<Float?>, val stepM: List<Float?>,
)

@Serializable
data class RunAnswer(
    val id: Long, val name: String, val distanceM: Int, val durationMs: Long, val pace: Int, val cadence: Int?, val heartRate: Int?,
    val maxHeartRate: Int?, val ascentM: Int?, val descentM: Int?, val calories: Int?, val powerW: Int?, val trainingEffect: Float?,
    val targetPace: Int?, val onTarget: Float?, val tooFast: Float?, val tolerance: Float, val firstHalfPace: Int, val secondHalfPace: Int,
    val pauses: Int, val pausedMs: Long, val contactMs: Int?, val oscillationCm: Float?, val stepM: Float?,
    val splits: List<SplitAnswer>, val rating: RatingAnswer?, val weather: WeatherAnswer?, val course: Course,
    /** Nur für den Besitzer, nicht in geteilten Läufen. */ val shoe: RunShoe?,
    /** So hieße er ohne eigenen Namen, auch nur für den Besitzer. */ val automatic: String? = null,
    val photos: List<PhotoAnswer> = emptyList(),
    /** Damals neue Rekorde, auch nur für den Besitzer. */ val records: List<NewRecordAnswer> = emptyList(),
    /** Fertiger Satz, wem der Lauf gefällt; leer ohne Likes und bei allen anderen. */ val likedBy: String = "",
)

@Serializable
data class SummaryAnswer(
    val runs: Int, val distanceM: Int, val durationMs: Long, val pace: Int?, val onTarget: Float?, val heartRate: Int?, val ascentM: Int?,
)

@Serializable data class BucketAnswer(val label: String, val name: String, val summary: SummaryAnswer)
@Serializable data class RecordAnswer(val kind: String, /** nur bei Bestzeiten */ val meters: Int?, val value: Int, val date: String, val runId: Long?)

@Serializable data class NewRecordAnswer(val kind: String, /** nur bei Bestzeiten */ val meters: Int?, val value: Int, val previous: Int, /** Inzwischen überboten. */ val beaten: Boolean)

@Serializable data class StreakAnswer(val weeks: Int, val unit: String, val hint: String, val record: String, /** Die letzten Wochen, diese zuletzt. */ val recent: List<Boolean>)

@Serializable
data class StatsAnswer(
    val title: String, val summary: SummaryAnswer, val weeks: Int, val previous: String, val previousDistanceM: Int?, val hasEarlier: Boolean,
    val buckets: List<BucketAnswer>, val records: List<RecordAnswer>, /** Hängt nicht vom Zeitraum ab. */ val streak: StreakAnswer,
)

@Serializable data class WeekAnswer(val label: String, val distanceM: Int, /** Beim Ablesen, mit Zeit und Höhenmetern. */ val text: String)
@Serializable data class WeeklyAnswer(val weeks: List<WeekAnswer>, val hint: String, val ranges: List<Int>)

@Serializable data class CalendarDayAnswer(val day: Int, val name: String, val today: Boolean, val runs: List<RunRow>)
@Serializable data class CalendarAnswer(val title: String, val summary: String, val weekdays: List<String>, val blanks: Int, val days: List<CalendarDayAnswer>, val hasEarlier: Boolean)

/** Kürzere Aufzeichnungen sind meist Tests; wie MIN_DISTANCE_M in der App. */
private const val MIN_DISTANCE_M = 200

internal const val IMPORT_PATH = "/api/runs/import"

@Serializable data class TrashRow(val run: RunRow, val deletedAt: Long, /** Ab dann endgültig weg. */ val until: Long)

/** Wendet [action] auf den Lauf aus der Adresse an. Null heißt, dass der angemeldete Nutzer ihn nicht hat. */
internal suspend fun <T : Any> ApplicationCall.onRun(action: (userId: Long, id: Long) -> T?): T =
    parameters["id"]?.toLongOrNull()?.let { id -> withContext(Dispatchers.IO) { action(session.user.id, id) } }
        ?: throw ApiError(HttpStatusCode.NotFound, tr("Diesen Lauf gibt es nicht.", "This run does not exist."))

/** Für Browser und App gleich; der Zweig über [path] prüft die Anmeldung. */
internal fun Route.trash(path: String, store: RunStore) {
    get(path) {
        val user = call.session.user
        val zone = ZoneId.of(user.timezone)
        call.respond(withContext(Dispatchers.IO) { store.trash(user.id) }.map { TrashRow(it.row(emptyMap(), zone), it.deletedAt!!, it.deletedAt + RunStore.KEEP.toMillis()) })
    }
    post("$path/{id}/restore") { call.done(store::restore) }
    delete("$path/{id}") { call.done(store::purge) }
}

/** Läufe des angemeldeten Nutzers. */
internal fun Route.runs(store: RunStore, likes: LikeStore, surroundings: Surroundings, clock: Clock) {
    get("/runs") {
        val user = call.session.user
        val zone = ZoneId.of(user.timezone)
        call.respond(withContext(Dispatchers.IO) {
            val places = store.places(user.id)
            val liked = likes.names(user.id)
            store.list(user.id).map { run -> run.row(places, zone).let { it.copy(likes = liked[it.id]?.size ?: 0, route = run.summary.route) } }
        })
    }
    post("/runs/import") {
        val user = call.session.user
        val result = withContext(Dispatchers.IO) {
            val file = Files.createTempFile("lauftakt", ".import")
            try {
                call.receiveStream().use { input -> Files.newOutputStream(file).use { input.copyTo(it) } }
                store.import(user.id, file)
            } finally {
                Files.deleteIfExists(file)
            }
        }
        surroundings.request()
        call.respond(result)
    }
    get("/runs/export") {
        val user = call.session.user
        val zone = ZoneId.of(user.timezone)
        call.download("lauftakt_${LocalDate.now(clock.withZone(zone))}.zip")
        call.respondOutputStream(ContentType.Application.Zip) { withContext(Dispatchers.IO) { store.export(user.id, zone, this@respondOutputStream) } }
    }
    get("/runs/{id}/csv") {
        val zone = ZoneId.of(call.session.user.timezone)
        val (id, csv) = call.onRun { userId, id -> store.csv(userId, id)?.let { id to it } }
        call.download(RunStore.exportName(id, zone))
        call.respondBytes(csv, ContentType.Text.CSV)
    }
    get("/runs/{id}") {
        val user = call.session.user
        call.respond(call.onRun { userId, id ->
            store.find(userId, id)?.let { stored -> store.load(userId, id)?.first?.let { it.answer(stored, store.places(userId), ZoneId.of(user.timezone)).copy(automatic = RunName.of(it, store.places(userId), ZoneId.of(user.timezone))) } }
                ?.copy(photos = store.photoAnswers(userId, id), records = newRecords(store.counted(userId), id, ZoneId.of(user.timezone)), shoe = store.shoes.box(userId).of(id)?.let { RunShoe(it.id, it.label) }, likedBy = likes.text(userId, id))
        })
    }
    post("/runs/{id}/name") {
        val request = call.receive<NameRequest>()
        call.done { user, id -> store.rename(user, id, request.name) }
    }
    delete("/runs/{id}") { call.done(store::delete) }
    get("/calendar") {
        val user = call.session.user
        call.respond(withContext(Dispatchers.IO) { calendar(store, user.id, call.offset(), ZoneId.of(user.timezone), clock) })
    }
    get("/weekly") {
        val user = call.session.user
        val zone = ZoneId.of(user.timezone)
        val count = call.request.queryParameters["weeks"]?.toIntOrNull()?.takeIf { it in WeeklyDistance.RANGES } ?: throw noPeriod()
        val runs = withContext(Dispatchers.IO) { store.counted(user.id) }
        val weekly = Statistics(zone).weekly(count, LocalDate.now(clock.withZone(zone)), runs)
        call.respond(WeeklyAnswer(weekly.weeks.map { WeekAnswer(it.label, it.distanceM, it.text) }, weekly.hint, weekly.ranges))
    }
    get("/stats") {
        val user = call.session.user
        val period = Period.entries.find { it.name.lowercase() == call.request.queryParameters["period"] }
        val offset = call.offset()
        if (period == null) throw noPeriod()
        val runs = withContext(Dispatchers.IO) { store.counted(user.id) }
        call.respond(statistics(runs, period, if (period == Period.TOTAL) 0 else offset, ZoneId.of(user.timezone), clock))
    }
}

private fun noPeriod() = ApiError(HttpStatusCode.BadRequest, tr("Diesen Zeitraum gibt es nicht.", "This period does not exist."))

/** 0 ist der laufende Zeitraum, davor wird es negativ. */
private fun ApplicationCall.offset(): Int = (request.queryParameters["offset"] ?: "0").toIntOrNull()?.takeIf { it in -5000..0 } ?: throw noPeriod()

private fun ApplicationCall.download(name: String) =
    response.header(HttpHeaders.ContentDisposition, ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, name).toString())

internal suspend fun ApplicationCall.done(action: (Long, Long) -> Boolean) {
    onRun { user, id -> action(user, id).takeIf { it } }
    respond(HttpStatusCode.NoContent)
}

internal fun StoredRun.row(places: Map<String, String>, zone: ZoneId): RunRow {
    val run = summary.toRecord()
    return RunRow(
        run.id, title.value.ifEmpty { RunName.of(run.id, summary.cell?.let(places::get), zone) }, run.distanceM, run.durationMs, run.paceSeconds, rating?.feeling?.symbol, summary.hasRoute, badge(), rating?.note?.ifEmpty { null },
    )
}

internal fun RunRecord.answer(stored: StoredRun, places: Map<String, String>, zone: ZoneId) = RunAnswer(
    id, stored.title.value.ifEmpty { RunName.of(this, places, zone) }, distanceM, durationMs, paceSeconds, cadence, heartRate, maxHeartRate, ascentM, descentM, calories,
    powerW, trainingEffect.finite(), targetPaceSeconds, onTarget, tooFast, RunParser.TOLERANCE, firstHalfPace, secondHalfPace, pauses, pausedMs,
    contactMs, oscillationCm.finite(), stepM.finite(), splits.map { SplitAnswer(it.label, it.paceSeconds) },
    stored.rating?.let { RatingAnswer(it.effort, it.effort?.let(RunRating::effortLabel), it.feeling?.label, it.feeling?.symbol, it.feeling?.let { f -> f.ordinal + 1 }, it.note) },
    stored.weatherAnswer(this),
    course(points), shoe = null,
)

private fun course(points: List<RunPoint>) = Course(
    points.map { it.distanceM }, points.map { it.pace.finite() }, points.map { it.targetPace.finite() }, points.map { it.heartRate.finite() },
    points.map { it.altitudeM.finite() }, points.map { Slope.at(points, it.distanceM).finite() },
    points.map { it.latitude?.takeIf { value -> value in -85.0..85.0 } }, points.map { it.longitude?.takeIf { value -> value in -180.0..180.0 } },
    points.map { it.contactMs.finite() }, points.map { it.oscillationCm.finite() }, points.map { it.stepM.finite() },
)

/** JSON kennt weder NaN noch unendlich. */
private fun Float?.finite() = this?.takeIf(Float::isFinite)

private fun calendar(store: RunStore, userId: Long, offset: Int, zone: ZoneId, clock: Clock): CalendarAnswer {
    val places = store.places(userId)
    val today = LocalDate.now(clock.withZone(zone))
    val month = Statistics(zone).calendar(offset, today, store.counted(userId))
    val shown = month.days.flatMapTo(mutableSetOf()) { day -> day.runs.map { it.id } }
    val rows = store.list(userId).filter { it.summary.startedAtMs in shown }.map { it.row(places, zone) }.associateBy { it.id }
    return CalendarAnswer(
        month.title, month.summary, month.weekdays, month.blanks,
        month.days.map { day -> CalendarDayAnswer(day.date.dayOfMonth, day.name, day.date == today, day.runs.mapNotNull { rows[it.id] }) }, month.hasEarlier,
    )
}

/** Läufe, die für Statistik und Rekorde zählen. */
private fun RunStore.counted(userId: Long) = list(userId).map { it.summary.toRecord() }.filter { it.distanceM >= MIN_DISTANCE_M }

private fun newRecords(runs: List<RunRecord>, id: Long, zone: ZoneId): List<NewRecordAnswer> =
    runs.find { it.id == id }?.let { Statistics(zone).newRecords(it, runs) }.orEmpty()
        .map { NewRecordAnswer(it.kind.key, (it.kind as? Record.BestTime)?.meters, it.value, it.previous, it.beaten) }

private val Record.Kind.key get() = if (this is Record.Other) name.lowercase() else "best_time"

private fun statistics(runs: List<RunRecord>, period: Period, offset: Int, zone: ZoneId, clock: Clock): StatsAnswer {
    val statistics = Statistics(zone)
    val today = clock.instant().atZone(zone).toLocalDate()
    val span = statistics.span(period, offset, today, runs)
    val selected = statistics.within(runs, span)
    return StatsAnswer(
        statistics.title(period, span), statistics.summarize(selected).answer(), statistics.weeks(span), period.previous,
        if (period == Period.TOTAL) null
        else statistics.within(runs, statistics.span(period, offset - 1, today, runs)).sumOf { it.distanceM },
        period != Period.TOTAL && runs.any { statistics.date(it) < span.start },
        statistics.buckets(period, span, selected).map { BucketAnswer(it.label, it.name, it.summary.answer()) },
        statistics.records(runs).map { record ->
            val kind = record.kind
            RecordAnswer(
                kind.key, (kind as? Record.BestTime)?.meters,
                record.value, record.date.toString(), record.runId,
            )
        },
        statistics.streak(runs, today).let { StreakAnswer(it.weeks, it.unit, it.hint, it.record, it.recent) },
    )
}

private fun Summary.answer() = SummaryAnswer(runs, distanceM, durationMs, paceSeconds, onTarget, heartRate, ascentM)
