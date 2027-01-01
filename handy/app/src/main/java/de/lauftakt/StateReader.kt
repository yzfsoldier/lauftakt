package de.lauftakt

import android.app.NotificationManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import de.lauftakt.history.NameStore
import de.lauftakt.photo.PhotoStore
import de.lauftakt.shoes.ShoeStore
import de.lauftakt.place.PlaceStore
import de.lauftakt.rating.RatingStore
import de.lauftakt.report.ReportRunner
import de.lauftakt.ui.AppState
import de.lauftakt.ui.Phase
import de.lauftakt.ui.RunState
import de.lauftakt.ui.SettingsState
import de.lauftakt.ui.UpdateState
import de.lauftakt.update.Updater
import de.lauftakt.weather.WeatherStore
import kotlin.math.roundToInt

/** Übersetzt den Zustand des Dienstes und die Einstellungen in das, was die Oberfläche anzeigt. */
internal class StateReader(private val context: Context, private val settings: Settings) {
    private val lastCrash = CrashLog.take(context)

    fun read(): AppState {
        val now = SystemClock.elapsedRealtime()
        return AppState(
            phase = phase(now),
            status = WatchService.status,
            targetPaceSeconds = settings.paceSeconds(),
            run = if (WatchService.running) run() else null,
            settings = SettingsState(
                usualCadence = settings.usualCadence(),
                volume = settings.volume(),
                language = settings.language(),
                speech = settings.speech(),
                autoStart = settings.autoStart(),
                batteryRestricted = !context.getSystemService(PowerManager::class.java)
                    .isIgnoringBatteryOptimizations(context.packageName),
                silenced = !context.getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
                goal = settings.goal(),
                serverReports = ServerSync.reports(context),
                watchFetch = settings.watchFetch(),
                watchFetchStatus = WatchFetcher.status,
                watchFetchBusy = WatchFetcher.busy,
                liveDirect = settings.liveDirect(),
                liveProblem = WatchService.directProblem,
                weather = settings.weather(),
                places = settings.places(),
                map = settings.map(),
                darkMap = settings.darkMap(),
                carto = ServerSync.mapKey(context).isNotEmpty(),
            ),
            update = UpdateState(
                keySet = ServerSync.hasUpdateKey(context), automatic = settings.autoUpdate(), status = Updater.status,
                busy = Updater.busy, version = Updater.available?.name, notes = Updater.available?.notes.orEmpty(), ready = Updater.ready,
            ),
            server = ServerSync.state(context),
            storageError = WatchService.storageError,
            reports = ReportRunner.reports,
            reportJob = ReportRunner.job,
            weather = WeatherStore.weather,
            places = PlaceStore.places,
            ratings = RatingStore.ratings,
            names = NameStore.names,
            photos = PhotoStore.photos,
            captions = PhotoStore.captions,
            shoes = ShoeStore.box,
            diagnostics = diagnostics(now),
            receiving = WatchService.receiving(),
            realtime = LiveLink.active?.let { realtime(it, now) },
            lastCrash = lastCrash,
            version = BuildConfig.VERSION_NAME,
        )
    }

    private fun phase(now: Long): Phase {
        val lastArrival = WatchService.stats.lastArrivalMs
        return when {
            !WatchService.running -> if (WatchService.alive()) Phase.STANDBY else Phase.OFF
            lastArrival < 0 || now - lastArrival > STALE_MS -> Phase.WAITING
            WatchService.run.paused() -> Phase.PAUSED
            else -> Phase.RUNNING
        }
    }

    private fun run(): RunState {
        val controller = WatchService.controller
        val sample = WatchService.latest
        val speed = controller.smoothSpeed().takeIf { it > MIN_SPEED }
        return RunState(
            paceSeconds = speed?.let { (1000 / it).roundToInt() },
            deviation = speed?.let { (it / settings.targetSpeed() - 1).toFloat() },
            beat = controller.beat().roundToInt(),
            beatNote = when {
                WatchService.muted -> tr(" (stumm)", " (muted)")
                WatchService.run.paused() || !controller.beatOn() -> tr(" (Pause)", " (break)")
                else -> ""
            },
            cadence = sample?.cadence()?.takeIf { it >= 0 },
            heartRate = sample?.heartRate()?.takeIf { it > 0 },
            watchOutdated = sample != null && sample.extras() == null,
            distanceM = sample?.distanceM()?.takeIf { it >= 0 },
            lastCue = WatchService.lastCue,
            muted = WatchService.muted,
            speechMissing = !WatchService.speechReady,
        )
    }

    private fun diagnostics(now: Long): List<Pair<String, String>> {
        val sample = WatchService.latest ?: return emptyList()
        val stats = WatchService.stats
        return listOf(
            tr("Letzte Nachricht vor", "Last message") to age(now - stats.lastArrivalMs),
            tr("Aktuelles Tempo der Uhr", "Current pace from the watch") to "${sample.pace()} min/km",
            tr("Puls", "Heart rate") to (sample.heartRate().takeIf { it > 0 }?.let { "$it/min" } ?: "–"),
            tr("Schrittlänge", "Stride length") to (sample.stepLengthM().takeUnless { it.isNaN() }
                ?.let { Lang.number("%.2f m", it) } ?: "–"),
            tr("Empfangen", "Received") to "${stats.received}",
            tr("Verloren", "Lost") to "${stats.lost}",
            tr("Größte Lücke", "Largest gap") to "${stats.maxGapMs} ms",
            tr("Zusatzverzögerung", "Extra delay") to "${stats.extraDelayMs} ms (max. ${stats.maxExtraDelayMs})",
            tr("Bestätigung an Uhr nach", "Reply to watch after") to "${sample.lastAckMs()} ms",
            tr("Sendefehler", "Send errors") to "${sample.errors()}",
            tr("Übersprungene Sekunden", "Skipped seconds") to "${sample.skipped()}",
        ) + (sample.extras()?.let(::sensors) ?: emptyList())
    }

    /** Was die Uhr von sich aus meldet, unabhängig vom Datenfeld. */
    private fun realtime(link: LiveLink, now: Long): List<Pair<String, String>> {
        if (link.valuesAt < 0) return emptyList()
        val v = link.values
        return listOf(
            tr("Letzter Wert vor", "Last value") to age(now - link.valuesAt),
            tr("Puls", "Heart rate") to (v.heartRate?.let { "$it/min" } ?: "–"),
            tr("Ruhepuls", "Resting heart rate") to (v.restingHeartRate?.let { "$it/min" } ?: "–"),
            tr("Schritte heute", "Steps today") to (v.steps?.let { steps ->
                Lang.number("%,d", steps) + (v.stepGoal?.let { Lang.number(tr(" von %,d", " of %,d"), it) } ?: "")
            } ?: "–"),
            tr("Atemfrequenz", "Breathing rate") to (v.breaths?.let { "$it/min" } ?: "–"),
        )
    }

    private fun age(ms: Long) = if (ms < 100_000) Lang.number("%.1f s", ms / 1000.0) else "${ms / 60_000} min"

    /** Zeigt schon vor dem Lauf, welche Werte die Uhr liefert. */
    private fun sensors(extras: WatchSample.Extras) = listOf(
        tr("GPS-Empfang", "GPS reception") to (extras.gpsQuality()?.let { tr("$it von 4", "$it of 4") } ?: "–"),
        tr("Position", "Position") to if (extras.latitude() != null) tr("vorhanden", "available") else "–",
        tr("Höhe", "Elevation") to (extras.altitudeM()?.let { "${it.roundToInt()} m" } ?: "–"),
        tr("Anstieg / Abstieg", "Ascent / descent") to "${extras.ascentM() ?: "–"} / ${extras.descentM() ?: "–"} m",
        tr("Kalorien", "Calories") to (extras.calories()?.let { "$it kcal" } ?: "–"),
        tr("Leistung", "Power") to (extras.powerW()?.let { "$it W" } ?: "–"),
        "Training Effect" to (extras.trainingEffect()?.let { Lang.number("%.1f", it) } ?: "–"),
    )

    private companion object {
        const val STALE_MS = 10_000L
        /** Darunter (langsamer als etwa 33 min/km) gilt es als Stand. */
        const val MIN_SPEED = 0.5
    }
}
