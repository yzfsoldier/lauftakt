package de.lauftakt.history

import de.lauftakt.tr
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Liest Garmins FIT-Dateien, soweit die App sie braucht. Aufbau: Kopf, dann abwechselnd
 * Beschreibungen und Daten, am Ende eine Prüfsumme.
 * https://developer.garmin.com/fit/protocol/
 */
object FitFile {
    /** Nachricht mit ihren Feldern nach Nummer; ungültige Werte fehlen. */
    class Message(val type: Int, private val fields: Map<Int, Number>) {
        fun long(field: Int): Long? = fields[field]?.toLong()
        fun scaled(field: Int, scale: Double, offset: Double = 0.0): Double? = fields[field]?.let { it.toDouble() / scale - offset }
    }

    private class Field(val number: Int, val size: Int, val base: Int)
    private class Definition(val type: Int, val order: ByteOrder, val fields: List<Field>, val extraBytes: Int)

    const val TIMESTAMP = 253
    private val CRC = intArrayOf(
        0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
        0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400,
    )

    fun isFit(bytes: ByteArray) = bytes.size >= 12 && String(bytes, 8, 4, Charsets.US_ASCII) == ".FIT"

    @Throws(IOException::class)
    fun read(bytes: ByteArray): List<Message> {
        if (!isFit(bytes)) throw IOException(tr("Keine FIT-Datei", "Not a FIT file"))
        val header = bytes[0].toInt() and 0xFF
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val length = data.getInt(4)
        val end = header.toLong() + length
        if (length < 0 || end + 2 > bytes.size) throw IOException(tr("FIT-Datei unvollständig", "FIT file incomplete"))
        if (crc(bytes, end.toInt()) != data.getShort(end.toInt()).toInt() and 0xFFFF) throw IOException(tr("FIT-Datei beschädigt", "FIT file damaged"))
        data.position(header)
        data.limit(end.toInt())
        try {
            return messages(data)
        } catch (e: RuntimeException) { // Lesen über das Ende hinaus oder unmögliche Längen
            throw IOException(tr("FIT-Datei fehlerhaft", "FIT file faulty"), e)
        }
    }

    private fun messages(data: ByteBuffer): List<Message> {
        val definitions = arrayOfNulls<Definition>(16)
        val messages = mutableListOf<Message>()
        var lastTime = 0L
        while (data.hasRemaining()) {
            val head = data.get().toInt() and 0xFF
            val compressed = head and 0x80 != 0
            if (!compressed && head and 0x40 != 0) {
                definitions[head and 0x0F] = definition(data, developer = head and 0x20 != 0)
                continue
            }
            val definition = definitions[if (compressed) head shr 5 and 0x03 else head and 0x0F]
                ?: throw IOException(tr("FIT-Datei fehlerhaft", "FIT file faulty"))
            val values = HashMap<Int, Number>()
            for (field in definition.fields) {
                val start = data.position()
                data.order(definition.order)
                value(data, field)?.let { values[field.number] = it }
                data.position(start + field.size)
            }
            data.position(data.position() + definition.extraBytes)
            if (compressed) {
                // Nur die unteren fünf Bit der Zeit sind gespeichert.
                lastTime += (head and 0x1F) - lastTime and 0x1F
                values[TIMESTAMP] = lastTime
            } else values[TIMESTAMP]?.let { lastTime = it.toLong() }
            messages += Message(definition.type, values)
        }
        return messages
    }

    private fun definition(data: ByteBuffer, developer: Boolean): Definition {
        data.get()
        val order = if (data.get().toInt() == 1) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
        val type = data.order(order).short.toInt() and 0xFFFF
        fun byte() = data.get().toInt() and 0xFF
        val fields = List(byte()) { Field(byte(), byte(), byte()) }
        // Felder von Connect-IQ-Apps werden übersprungen.
        val extra = if (developer) List(byte()) { byte(); byte().also { byte() } }.sum() else 0
        return Definition(type, order, fields, extra)
    }

    /** Erster Wert des Feldes; null bei Text, unbekannten Typen und Garmins Kennwerten für „ungültig“. */
    private fun value(data: ByteBuffer, field: Field): Number? {
        fun unsigned(value: Long, invalid: Long) = value.takeIf { it != invalid }
        return when (field.base and 0x1F) {
            0, 2, 13 -> unsigned(data.get().toLong() and 0xFF, 0xFF)
            10 -> unsigned(data.get().toLong() and 0xFF, 0)
            1 -> unsigned(data.get().toLong(), 0x7F)
            3 -> if (field.size < 2) null else unsigned(data.short.toLong(), 0x7FFF)
            4 -> if (field.size < 2) null else unsigned(data.short.toLong() and 0xFFFF, 0xFFFF)
            11 -> if (field.size < 2) null else unsigned(data.short.toLong() and 0xFFFF, 0)
            5 -> if (field.size < 4) null else unsigned(data.int.toLong(), 0x7FFFFFFF)
            6 -> if (field.size < 4) null else unsigned(data.int.toLong() and 0xFFFFFFFF, 0xFFFFFFFF)
            12 -> if (field.size < 4) null else unsigned(data.int.toLong() and 0xFFFFFFFF, 0)
            8 -> if (field.size < 4) null else data.float.takeIf { it.isFinite() }
            9 -> if (field.size < 8) null else data.double.takeIf { it.isFinite() }
            else -> null
        }
    }

    internal fun crc(bytes: ByteArray, length: Int): Int {
        var crc = 0
        for (i in 0 until length) {
            val byte = bytes[i].toInt() and 0xFF
            for (part in intArrayOf(byte and 0xF, byte shr 4)) {
                crc = (crc shr 4 and 0x0FFF) xor CRC[crc and 0xF] xor CRC[part]
            }
        }
        return crc
    }
}
