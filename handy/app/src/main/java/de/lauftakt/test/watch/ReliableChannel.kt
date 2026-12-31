package de.lauftakt.test.watch

/** Zeitgeber, damit sich das Protokoll ohne echte Wartezeiten testen lässt. */
interface Clock {
    fun after(ms: Long, action: () -> Unit): Cancelable
    fun interface Cancelable { fun cancel() }
}

/**
 * Gesicherte Übertragung der Uhr: Jedes Paket trägt eine laufende Nummer (0–63) und bestätigt die
 * zuletzt erwartete. Kopf: 1 Bit Kennung, 3 Bit Kanal, 6 Bit Bestätigung, 6 Bit Paketnummer.
 */
class ReliableChannel(
    private val handle: Int,
    private val payload: () -> Int,
    private val clock: Clock,
    private val send: (ByteArray) -> Unit,
    private val receive: (ByteArray) -> Unit,
) {
    private val waiting = ArrayDeque<ByteArray>()
    private val unconfirmed = ArrayDeque<ByteArray>()
    private var firstUnconfirmed = 0
    private var nextSend = 0
    private var expected = 0
    private var confirmed = 0
    private var window = WINDOW
    private var timeout = FIRST_TIMEOUT
    private var resend: Clock.Cancelable? = null
    private var ack: Clock.Cancelable? = null
    private var closed = false

    fun write(data: ByteArray) {
        val size = (payload() - 2).coerceAtLeast(1)
        for (i in data.indices step size) waiting += data.copyOfRange(i, minOf(i + size, data.size))
        pump()
    }

    fun packet(bytes: ByteArray) {
        if (closed || bytes.size < 2) return
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        confirm((b0 and 0x0F shl 2) or (b1 shr 6))
        if (bytes.size > 2) {
            if (b1 and 0x3F == expected) {
                expected = next(expected)
                receive(bytes.copyOfRange(2, bytes.size))
                if (closed) return
                if (distance(confirmed, expected) >= 5) acknowledge()
                else if (ack == null) ack = clock.after(20) { acknowledge() }
            } else acknowledge() // Lücke oder Wiederholung: sagen, was fehlt
        }
        pump()
    }

    fun close() {
        closed = true
        resend?.cancel()
        ack?.cancel()
    }

    private fun confirm(upTo: Int) {
        val count = distance(firstUnconfirmed, upTo)
        if (count == 0 || count > unconfirmed.size) return
        repeat(count) { unconfirmed.removeFirst() }
        firstUnconfirmed = upTo
        window = minOf(window + count, WINDOW)
        timeout = FIRST_TIMEOUT
        schedule()
    }

    private fun pump() {
        while (!closed && waiting.isNotEmpty() && unconfirmed.size < window) {
            val data = waiting.removeFirst()
            unconfirmed += data
            transmit(nextSend, data)
            nextSend = next(nextSend)
            if (unconfirmed.size == 1) schedule()
        }
    }

    private fun schedule() {
        resend?.cancel()
        resend = if (unconfirmed.isEmpty() || closed) null else clock.after(timeout) {
            timeout = minOf(timeout * 2, 20_000)
            window = maxOf(1, window / 2)
            unconfirmed.toList().forEachIndexed { i, data -> transmit((firstUnconfirmed + i) and 63, data) }
            schedule()
        }
    }

    private fun acknowledge() { if (!closed) transmit(0, ByteArray(0)) }

    private fun transmit(number: Int, data: ByteArray) {
        ack?.cancel()
        ack = null
        confirmed = expected
        send(byteArrayOf(
            (0x80 or ((handle and 7) shl 4) or (expected shr 2)).toByte(),
            (((expected and 3) shl 6) or number).toByte(),
        ) + data)
    }

    private fun next(n: Int) = (n + 1) and 63
    private fun distance(from: Int, to: Int) = (to - from) and 63

    private companion object {
        const val WINDOW = 32
        const val FIRST_TIMEOUT = 1000L
    }
}
