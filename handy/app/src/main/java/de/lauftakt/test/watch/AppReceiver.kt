package de.lauftakt.test.watch

import java.io.ByteArrayOutputStream
import java.security.SecureRandom

/**
 * Empfängt Nachrichten einer Connect-IQ-App direkt von der Uhr, also das, was sonst Garmin Connect
 * annimmt und weiterreicht. Die Uhr eröffnet jede Nachricht, das Handy bestätigt. Verschlüsselt wird
 * nur, wenn die Uhr nach einem Schlüssel fragt; die Forerunner 570 (19.28) tut das nicht.
 * Beschrieben ist das nirgends offiziell; Ablauf nach Gadgetbridge, selbst umgesetzt.
 *
 * Android gibt die Pakete der Uhr an alle Apps weiter. Antwortet Garmin Connect, hört diese Klasse
 * deshalb nur mit. Erst wenn die Uhr ohne Antwort bleibt, antwortet sie selbst.
 */
class AppReceiver(
    /** Kennung der Uhren-App als 32 Hexziffern wie in uhr/manifest.xml. */
    private val app: String,
    private val clock: Clock,
    private val send: (ByteArray) -> Unit,
    private val log: (String) -> Unit,
    private val message: (Any?) -> Unit,
    /** Mehrere Nachrichten in Folge begonnen, aber keine lesbar angekommen. */
    private val blocked: () -> Unit,
) {
    private var from = ""
    /** Ob diese App der Uhr antwortet; sonst hört sie nur mit. */
    private var answering = false
    private var turns = 0
    private var silence: Clock.Cancelable? = null
    private var key: ByteArray? = null
    private var expected = 0
    private val data = ByteArrayOutputStream()
    private var unread = 0
    private var seen = 0
    private var read = 0
    private var sumReported = false

    fun received(packet: ByteArray) {
        if (seen < LOGGED) {
            seen++
            // Inhalte sind verschlüsselt; ihr Anfang genügt zur Fehlersuche.
            log("App-Kanal: ${packet.hex(8)}")
        }
        if (packet.size < 2) return
        val second = packet[1].toInt()
        when (packet[0].toInt() and 0xFF) {
            COMMAND -> when (second) {
                OPEN -> if (packet.size >= 18) open(packet.copyOfRange(2, 18).joinToString("") { "%02x".format(it) })
                CLOSE -> if (answering) answer(COMMAND, CLOSE, 0, 1)
            }
            DATA -> when (second) {
                KEY_WANTED -> if (answering) {
                    val fresh = ByteArray(16).also { random.nextBytes(it) }
                    key = fresh
                    send(byteArrayOf(DATA.toByte(), KEY.toByte()) + fresh + INCOMING.toByte())
                }
                START -> if (packet.size >= 7) {
                    silence?.cancel() // jemand hat geantwortet
                    expected = Reader(packet.copyOfRange(3, 7)).u32().toInt()
                    data.reset()
                    if (answering) answer(DATA, CONFIRM, START, 0, 0xFF)
                }
                LAST -> if (packet.size >= 5) {
                    val intact = complete(Reader(packet.copyOfRange(3, 5)).u16())
                    if (answering) answer(DATA, CONFIRM, LAST_CONFIRMED, if (intact) 0 else 1, packet[2].toInt())
                }
            }
            else -> if (data.size() < MAX_SIZE) data.write(packet, 1, packet.size - 1)
        }
    }

    private fun answer(vararg values: Int) = send(ByteArray(values.size) { values[it].toByte() })

    private fun open(id: String) {
        from = id
        key = null
        data.reset()
        if (id == app && ++unread > MAX_UNREAD) {
            unread = 0
            if (++turns > 1) {
                turns = 0
                return blocked()
            }
            log("Nichts lesbar, versuche es mit ${if (answering) "Mithören" else "eigenen Antworten"}")
            answering = !answering
        }
        if (answering) return answer(COMMAND, OPEN, 0, 1)
        silence?.cancel()
        silence = clock.after(SILENCE_MS) {
            log("Niemand antwortet der Uhr, das übernimmt jetzt Lauftakt")
            answering = true
            answer(COMMAND, OPEN, 0, 1)
        }
    }

    /** Die Verbindung ist beendet. */
    fun close() { silence?.cancel() }

    /** Ob die Nachricht heil und lesbar ankam. */
    private fun complete(crc: Int): Boolean {
        val received = data.toByteArray()
        data.reset()
        val secret = key
        key = null
        val content = try {
            require(received.size == expected) { "${received.size} statt $expected Byte" }
            val sum = crc16(received)
            if (sum != crc) {
                // Bluetooth sichert die Pakete schon selbst; bei Klartext zeigt sich ein Fehler auch beim Lesen.
                require(secret == null) { "Prüfsumme" }
                if (!sumReported) log("Prüfsumme %04x statt %04x".format(sum, crc))
                sumReported = true
            }
            if (secret == null) WatchValues.decode(received) else {
                val plain = Xxtea.decrypt(received, secret)
                val padding = plain[0].toInt()
                require(padding in 0..4) { "Schlüssel passt nicht" }
                WatchValues.decode(plain.copyOfRange(1, plain.size - padding))
            }
        } catch (e: RuntimeException) {
            log("Nachricht der Uhr nicht lesbar: ${e.message}")
            return false
        }
        if (from != app) return true // andere Uhren-Apps gehen uns nichts an
        unread = 0
        turns = 0
        if (++read in setOf(1, 10, 60, 300)) log("$read Nachrichten gelesen, ${if (answering) "selbst beantwortet" else "nur mitgehört"}")
        message(content)
        return true
    }

    private companion object {
        const val COMMAND = 0x00
        const val OPEN = 3
        const val CLOSE = 4
        const val DATA = 0xF1
        const val START = 0
        const val LAST = 1
        const val CONFIRM = 2
        const val KEY = 5
        const val KEY_WANTED = 6
        const val LAST_CONFIRMED = 2
        const val INCOMING = 2
        const val MAX_SIZE = 4096
        const val MAX_UNREAD = 4
        const val SILENCE_MS = 1000L
        const val LOGGED = 24
        val random = SecureRandom()
    }
}
