package de.lauftakt.server

import de.lauftakt.place.PlaceClient
import de.lauftakt.weather.WeatherClient
import org.slf4j.LoggerFactory
import java.io.Closeable
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Holt im Hintergrund Wetter und Ortsnamen zu den Läufen nach. Beide Dienste erfahren nur eine gerundete Position.
 * Ohne [weather] oder [places] ist der jeweilige Dienst ausgeschaltet.
 */
class Surroundings(
    private val store: RunStore, private val weather: WeatherClient?, private val places: PlaceClient?, private val clock: Clock = Clock.systemUTC(),
    /** Nominatim erlaubt höchstens eine Anfrage pro Sekunde. */ private val pauseMs: Long = 1100,
) : Closeable {
    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "wetter").apply { isDaemon = true } }
    private val waiting = AtomicBoolean()
    /** Läufe, zu denen der Dienst (noch) nichts weiß, mit dem Zeitpunkt der letzten Frage. */
    private val unknown = mutableMapOf<Pair<Long, Long>, Long>()

    /** Sieht jede Stunde nach, etwa für Läufe, bei denen der Dienst nicht erreichbar war. */
    fun start() {
        if (weather != null || places != null) worker.scheduleWithFixedDelay(::safely, 5, 3600, TimeUnit.SECONDS)
    }

    /** Es gibt neue Läufe. */
    fun request() {
        if ((weather != null || places != null) && waiting.compareAndSet(false, true)) worker.execute(::safely)
    }

    private fun safely() {
        waiting.set(false)
        try { update() } catch (e: Exception) { log.warn("Wetter und Orte nicht nachgeholt", e) }
    }

    /** Blockiert während der Abrufe. */
    internal fun update() {
        if (places != null) each(store.unknownCells(), "Ort") { store.savePlace(it, places.fetch(it)) }
        if (weather != null) each(store.withoutWeather(), "Wetter") { (userId, id) -> fetchWeather(userId, id) }
    }

    /** Holt das Wetter dieses Laufs sofort, falls es noch fehlt. */
    fun ensureWeather(userId: Long, id: Long) {
        if (weather == null || userId to id !in store.withoutWeather()) return
        try { fetchWeather(userId, id) } catch (e: IOException) { log.warn("Wetter nicht abgerufen: {}", e.message) }
    }

    @Synchronized
    private fun fetchWeather(userId: Long, id: Long) {
        val now = clock.millis()
        if (unknown[userId to id]?.let { now - it < RETRY.toMillis() } == true) return
        val run = store.load(userId, id)?.first ?: return
        val found = weather!!.fetch(run, clock.instant())
        if (found == null) unknown[userId to id] = now
        else {
            store.saveWeather(userId, id, found)
            unknown -= userId to id
        }
    }

    /** Einzelne Fehler überspringt er, bei mehreren ist der Dienst vermutlich nicht erreichbar. */
    private fun <T> each(items: List<T>, what: String, action: (T) -> Unit) {
        var failures = 0
        items.forEachIndexed { i, item ->
            if (i > 0) Thread.sleep(pauseMs)
            try {
                action(item)
            } catch (e: IOException) {
                // Ohne Adresse, sie enthält die Gegend.
                log.warn("{} nicht abgerufen: {}", what, e.javaClass.simpleName)
                if (++failures == MAX_FAILURES) return
            }
        }
    }

    override fun close() {
        worker.shutdownNow()
    }

    companion object {
        private const val MAX_FAILURES = 3
        private val RETRY = Duration.ofHours(12)
        private val log = LoggerFactory.getLogger(Surroundings::class.java)
        private val AGENT = "PrivateRunTracker/$VERSION (server, personal use)"

        fun of(config: Config, store: RunStore, clock: Clock) =
            Surroundings(store, if (config.weather) WeatherClient(AGENT) else null, if (config.places) PlaceClient(AGENT) else null, clock)
    }
}
