package de.lauftakt.test.watch

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Liest Werte, die eine Connect-IQ-App auf der Uhr mit `Communications.transmit` verschickt.
 * Aufbau: wahlweise ein Textabschnitt, dann ein Datenabschnitt. Listen nennen zuerst nur ihre Länge,
 * der Inhalt folgt erst nach allen Werten derselben Ebene.
 */
object WatchValues {
    private const val TEXTS = 0xABCDABCD.toInt()
    private const val DATA = 0xDA7ADA7A.toInt()
    private const val MAX_VALUES = 1000

    /** Zahlen, Wahrheitswerte, Texte, Listen und null; wirft bei allem anderen eine RuntimeException. */
    fun decode(bytes: ByteArray): Any? {
        val data = ByteBuffer.wrap(bytes) // höchstes Byte zuerst
        var magic = data.int
        var texts = ByteArray(0)
        if (magic == TEXTS) {
            texts = ByteArray(length(data)).also { data.get(it) }
            magic = data.int
        }
        require(magic == DATA) { "Unbekannter Aufbau" }
        length(data)
        val open = ArrayDeque<Pair<MutableList<Any?>, Int>>()
        var count = 0
        fun value(): Any? {
            require(++count <= MAX_VALUES) { "Zu viele Werte" }
            return when (val type = data.get().toInt()) {
                0 -> null
                1, 19 -> data.int
                2 -> data.float
                3 -> text(texts, data.int)
                5 -> ArrayList<Any?>().also { open += it to data.int }
                9 -> data.get().toInt() != 0
                14 -> data.long
                15 -> data.double
                else -> throw IllegalArgumentException("Datentyp $type")
            }
        }
        val result = value()
        while (true) {
            val (list, size) = open.removeFirstOrNull() ?: return result
            repeat(size) { list += value() }
        }
    }

    private fun length(data: ByteBuffer) = data.int.also { require(it in 0..data.remaining()) { "Länge $it" } }

    private fun text(texts: ByteArray, offset: Int): String {
        val length = ByteBuffer.wrap(texts).getShort(offset).toInt() - 1 // mit Nullbyte am Ende
        return String(texts, offset + 2, length)
    }
}

/** Das frei beschriebene Verfahren „Corrected Block TEA“ (XXTEA), mit dem Uhr und Handy Nachrichten verschlüsseln. */
object Xxtea {
    private const val DELTA = -0x61c88647

    fun encrypt(data: ByteArray, key: ByteArray): ByteArray {
        val v = words(data)
        val k = words(key)
        var sum = 0
        repeat(6 + 52 / v.size) {
            sum += DELTA
            for (p in v.indices) v[p] += mix(v[(p + v.size - 1) % v.size], v[(p + 1) % v.size], sum, p, k)
        }
        return bytes(v)
    }

    fun decrypt(data: ByteArray, key: ByteArray): ByteArray {
        val v = words(data)
        val k = words(key)
        val rounds = 6 + 52 / v.size
        var sum = rounds * DELTA
        repeat(rounds) {
            for (p in v.indices.reversed()) v[p] -= mix(v[(p + v.size - 1) % v.size], v[(p + 1) % v.size], sum, p, k)
            sum -= DELTA
        }
        return bytes(v)
    }

    private fun mix(before: Int, after: Int, sum: Int, p: Int, k: IntArray) =
        ((before ushr 5 xor (after shl 2)) + (after ushr 3 xor (before shl 4))) xor
            ((sum xor after) + (k[p and 3 xor (sum ushr 2 and 3)] xor before))

    private fun words(b: ByteArray): IntArray {
        require(b.size >= 8 && b.size % 4 == 0) { "Länge ${b.size}" }
        return IntArray(b.size / 4).also { ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(it) }
    }

    private fun bytes(v: IntArray): ByteArray =
        ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { it.asIntBuffer().put(v) }.array()
}
