package de.lauftakt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import de.lauftakt.watch.AppReceiver
import de.lauftakt.watch.GattLink
import de.lauftakt.watch.RealtimeService
import de.lauftakt.watch.RealtimeValues
import de.lauftakt.watch.SessionListener
import de.lauftakt.watch.WatchFile
import de.lauftakt.watch.WatchSession
import java.util.Locale

/**
 * Hält die Bluetooth-Verbindung zur Uhr selbst und nimmt die Live-Daten des Datenfelds ohne
 * Garmin Connect entgegen. Gehört auf den Main-Thread.
 */
class LiveLink(context: Context, private val app: String, private val listener: Listener) {
    interface Listener {
        fun onStatus(text: String)
        /** Verbunden; [returned], wenn die Uhr wirklich weg war. */
        fun onConnected(returned: Boolean)
        fun onMessage(message: List<Any?>, arrivalMs: Long)
        /** So geht es nicht; der Dienst soll den Weg über Garmin Connect nehmen. */
        fun onUnavailable(reason: String)
    }

    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val wake = this.context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lauftakt:live").apply { setReferenceCounted(false) }
    private var link: GattLink? = null
    private var session: WatchSession? = null
    private var receiver: AppReceiver? = null
    /** Echtzeit-Werte kosten Akku, deshalb nur, solange sie jemand ansieht. */
    private var watching = false
    var values = RealtimeValues()
        private set
    /** Ankunft des letzten Echtzeit-Werts, -1 = noch keiner. */
    var valuesAt = -1L
        private set
    private var stopped = false
    private var paused = false
    /** Unterscheidet Verbindungen, damit Nachzügler einer alten nichts mehr bewirken. */
    private var round = 0
    private val reopen = Runnable { open(true) }
    /** Erst nach einer Bedenkzeit wechseln, denn einzelne Nachrichten könnten noch durchkommen. */
    private val giveUp = Runnable {
        log("Wechsel zu Garmin Connect")
        listener.onUnavailable(tr("Die Nachrichten der Uhr sind nicht lesbar", "The messages from the watch cannot be read"))
    }

    fun start() {
        protocol.clear()
        log("Lauftakt ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}")
        active = this
        open(true)
    }

    fun stop() {
        stopped = true
        if (active === this) active = null
        release()
    }

    /** Macht den Weg für einen Dateiabruf frei; danach geht es mit [resume] weiter. */
    fun pause() {
        paused = true
        log("Pause für den Abruf von Läufen")
        release()
    }

    fun resume() {
        if (!paused || stopped) return
        paused = false
        main.postDelayed({ open(false) }, SWITCH_MS)
    }

    fun watch(on: Boolean) {
        if (watching == on) return
        watching = on
        subscribe()
    }

    private fun subscribe() {
        session?.realtime(if (watching) RealtimeService.entries.toSet() else emptySet())
    }

    private fun release() {
        round++
        main.removeCallbacks(reopen)
        main.removeCallbacks(giveUp)
        session?.close()
        receiver?.close()
        link?.close()
        session = null
        link = null
        receiver = null
        if (wake.isHeld) wake.release()
    }

    @SuppressLint("MissingPermission")
    private fun open(returned: Boolean) {
        if (stopped || paused || link != null) return
        if (!WatchFetcher.permitted(context)) return listener.onUnavailable(tr("Es fehlt die Erlaubnis „Geräte in der Nähe“", "The “Nearby devices” permission is missing"))
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter?.isEnabled != true) {
            listener.onStatus(tr("Bluetooth ist ausgeschaltet", "Bluetooth is switched off"))
            main.postDelayed(reopen, 30_000)
            return
        }
        val watch = WatchFetcher.findWatch(adapter) ?: return listener.onUnavailable(tr("Keine gekoppelte Garmin-Uhr gefunden", "No paired Garmin watch found"))
        listener.onStatus(tr("Warte auf die Uhr", "Waiting for the watch"))
        val mine = ++round
        fun current() = mine == round
        var established = false
        val link = GattLink(context, watch, ::log,
            connected = {
                if (current()) {
                    established = true
                    wake.acquire(15_000)
                    listener.onStatus(tr("Direkt mit der Uhr verbunden", "Connected directly to the watch"))
                    session?.start()
                    listener.onConnected(returned)
                }
            },
            received = { if (current()) session?.received(it) },
            lost = { reason ->
                if (current()) {
                    log(reason)
                    wake.acquire(10_000)
                    listener.onStatus(tr("Uhr nicht erreichbar, verbinde neu", "Watch out of reach, reconnecting"))
                    release()
                    // Klappt schon der Aufbau nicht, seltener versuchen; das schont den Akku.
                    main.postDelayed(reopen, if (established) 1000L else 30_000L)
                    if (reason == GattLink.NO_MESSAGES) listener.onUnavailable(tr("Die Uhr unterstützt es nicht", "The watch does not support it"))
                }
            },
            messages = {
                if (current()) {
                    wake.acquire(3000)
                    receiver?.received(it)
                }
            })
        this.link = link
        receiver = AppReceiver(app, WatchFetcher.clock, link::sendToApp, ::log,
            message = { content ->
                main.removeCallbacks(giveUp)
                val arrival = SystemClock.elapsedRealtime()
                if (content is List<*>) listener.onMessage(content, arrival) else log("Unerwarteter Inhalt")
            },
            blocked = {
                log("Mehrere Nachrichten in Folge nicht lesbar")
                if (!main.hasCallbacks(giveUp)) main.postDelayed(giveUp, GIVE_UP_MS)
            })
        // Die Uhr soll das Handy als verbunden ansehen; Dateien fragt diese Sitzung nicht ab.
        session = WatchSession(link, WatchFetcher.clock, WatchFetcher.phone(adapter), object : SessionListener {
            override fun log(line: String) = this@LiveLink.log(line)
            override fun listed(files: List<WatchFile>, load: (List<WatchFile>) -> Unit) = Unit
            override fun loaded(file: WatchFile, bytes: ByteArray) = Unit
            override fun finished() = Unit
            // Der Kanal für Nachrichten ist davon unabhängig und bleibt offen.
            override fun failed(reason: String) = log(reason)
            override fun ready() = subscribe()
            override fun realtime(service: RealtimeService, data: ByteArray) {
                values = values.with(service, data)
                valuesAt = SystemClock.elapsedRealtime()
            }
        }, onlyGreet = true)
        link.open()
    }

    private fun log(line: String) {
        Log.i("Lauftakt", "Live: $line")
        protocol += String.format(Locale.GERMANY, "%tT  %s", System.currentTimeMillis(), line)
        while (protocol.size > MAX_LINES) protocol.removeFirst()
    }

    companion object {
        const val SWITCH_MS = 1000L
        private const val GIVE_UP_MS = 20_000L
        private const val MAX_LINES = 300
        /** Zur Fehlersuche; enthält weder Messwerte noch Positionen. */
        private val protocol = ArrayDeque<String>()
        /** Die laufende Verbindung, damit sich Abruf und Live-Daten abwechseln. */
        internal var active: LiveLink? = null
            private set

        fun protocolText() = protocol.joinToString("\n")
    }
}
