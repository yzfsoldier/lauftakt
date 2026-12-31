package de.lauftakt.test.watch

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Schreibt Zahlen mit dem niedrigsten Byte zuerst, wie die Uhr sie erwartet. */
class Writer {
    private val out = ByteArrayOutputStream()
    fun u8(v: Int) = apply { out.write(v) }
    fun u16(v: Int) = apply { u8(v); u8(v shr 8) }
    fun u32(v: Long) = apply { u16(v.toInt()); u16((v shr 16).toInt()) }
    fun u64(v: Long) = apply { u32(v); u32(v ushr 32) }
    fun raw(b: ByteArray) = apply { out.write(b, 0, b.size) }
    fun text(s: String) = apply { val b = s.toByteArray().copyOf(minOf(s.toByteArray().size, 255)); u8(b.size); raw(b) }
    fun bytes(): ByteArray = out.toByteArray()
}

/** Gegenstück zu [Writer]; Lesen über das Ende hinaus wirft eine RuntimeException. */
class Reader(bytes: ByteArray) {
    private val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val left get() = data.remaining()
    fun u8() = data.get().toInt() and 0xFF
    fun u16() = data.short.toInt() and 0xFFFF
    fun u32() = data.int.toLong() and 0xFFFFFFFFL
    fun u64() = data.long
    fun raw(n: Int = left): ByteArray {
        require(n in 0..left) { "Länge $n, vorhanden $left" }
        return ByteArray(n).also { data.get(it) }
    }
    fun text() = String(raw(u8()))
}

fun ByteArray.hex(max: Int = 40) =
    take(max).joinToString("") { "%02x".format(it) } + if (size > max) "… ($size Byte)" else ""

/** Prüfsumme der FIT-Dateien, die auch das Funkprotokoll verwendet (CRC-16/ARC). */
fun crc16(bytes: ByteArray, length: Int = bytes.size, start: Int = 0): Int {
    var crc = start
    for (i in 0 until length) {
        crc = crc xor (bytes[i].toInt() and 0xFF)
        repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1 }
    }
    return crc
}

/** COBS-Rahmen: Nullen kommen nur am Anfang und Ende vor und trennen so die Nachrichten. */
object Cobs {
    fun encode(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0)
        var start = 0
        while (true) {
            var end = start
            while (end < data.size && data[end].toInt() != 0 && end - start < 254) end++
            out.write(end - start + 1)
            out.write(data, start, end - start)
            if (end == data.size) break
            start = if (end - start == 254) end else end + 1 // ein voller Block steht nicht für eine Null
        }
        out.write(0)
        return out.toByteArray()
    }

    /** Setzt eingehende Stücke zu Nachrichten zusammen; Beschädigtes wird verworfen. */
    class Decoder(private val limit: Int = 200_000, private val onFrame: (ByteArray) -> Unit) {
        private val frame = ByteArrayOutputStream()
        fun feed(bytes: ByteArray) {
            for (b in bytes) {
                if (b.toInt() != 0) {
                    if (frame.size() < limit) frame.write(b.toInt())
                } else if (frame.size() > 0) {
                    val done = frame.toByteArray()
                    frame.reset()
                    decode(done)?.let(onFrame)
                }
            }
        }
    }

    private fun decode(frame: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < frame.size) {
            val code = frame[i].toInt() and 0xFF
            if (i + code > frame.size) return null
            out.write(frame, i + 1, code - 1)
            i += code
            if (code != 0xFF && i < frame.size) out.write(0)
        }
        return out.toByteArray()
    }
}
