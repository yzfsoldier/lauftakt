package de.lauftakt.test

import de.lauftakt.test.history.FitFile
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Erfundene Garmin-Dateien für Tests. */
object FitSamples {
    const val START_MS = 1_798_636_943_000
    private const val EPOCH_S = 631_065_600L

    fun sealed(bytes: ByteArray) = bytes.also {
        val crc = FitFile.crc(it, it.size - 2)
        it[it.size - 2] = crc.toByte()
        it[it.size - 1] = (crc shr 8).toByte()
    }

    /** Zehn Minuten mit 3 m/s nach Norden, eine Messung je Sekunde. */
    fun fit(
        sport: Int = 1, firstRecord: Int = 0, pauseAt: Int? = null, pause: Int = 0,
        order: ByteOrder = ByteOrder.LITTLE_ENDIAN, developer: Boolean = false, form: Boolean = false,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun write(size: Int, fill: ByteBuffer.() -> Unit) = out.write(ByteBuffer.allocate(size).order(order).apply(fill).array())
        /** Felder als Nummer, Größe, Typ */
        fun define(local: Int, type: Int, extra: Boolean, vararg fields: Triple<Int, Int, Int>) {
            write(6 + fields.size * 3 + if (extra) 4 else 0) {
                put((0x40 or local or if (extra) 0x20 else 0).toByte()).put(0)
                put(if (order == ByteOrder.BIG_ENDIAN) 1 else 0).putShort(type.toShort()).put(fields.size.toByte())
                fields.forEach { (number, size, base) -> put(number.toByte()).put(size.toByte()).put(base.toByte()) }
                if (extra) put(1).put(0).put(3).put(0)
            }
        }
        val start = START_MS / 1000 - EPOCH_S
        define(0, 21, false, Triple(253, 4, 0x86), Triple(0, 1, 0), Triple(1, 1, 0))
        define(
            1, 20, developer, Triple(253, 4, 0x86), Triple(0, 4, 0x85), Triple(1, 4, 0x85), Triple(78, 4, 0x86), Triple(3, 1, 2),
            Triple(4, 1, 2), Triple(53, 1, 2), Triple(5, 4, 0x86), Triple(73, 4, 0x86), Triple(7, 2, 0x84),
            *(if (form) arrayOf(Triple(41, 2, 0x84), Triple(39, 2, 0x84), Triple(85, 2, 0x84)) else emptyArray()),
        )
        define(2, 18, false, Triple(253, 4, 0x86), Triple(5, 1, 0), Triple(11, 2, 0x84), Triple(22, 2, 0x84), Triple(23, 2, 0x84), Triple(24, 1, 2))
        fun event(second: Int, kind: Int) = write(7) { put(0).putInt((start + second).toInt()).put(0).put(kind.toByte()) }
        event(0, 0)
        for (s in firstRecord..600) {
            val time = s + if (pauseAt != null && s > pauseAt) pause else 0
            write(30 + (if (form) 6 else 0) + if (developer) 3 else 0) {
                put(1).putInt((start + time).toInt())
                putInt(((52.5 + s * 3 / 111_320.0) * 2147483648.0 / 180).toInt()).putInt((13.4 * 2147483648.0 / 180).toInt())
                putInt((100 + 500) * 5).put(150.toByte()).put(82).put(64).putInt(s * 300).putInt(3000).putShort(0xFFFF.toShort())
                if (form) putShort((2600 + s / 5 * 2).toShort()).putShort(930).putShort(10_900)
                if (developer) put(1).put(2).put(3)
            }
            if (s == pauseAt) {
                event(s, 4)
                event(s + pause, 0)
            }
        }
        event(600 + pause, 4)
        write(13) { put(2).putInt((start + 600 + pause).toInt()).put(sport.toByte()).putShort(130).putShort(12).putShort(9).put(32) }
        val data = out.toByteArray()
        val head = ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN).put(14).put(0x20).putShort(2100).putInt(data.size)
            .put(".FIT".toByteArray()).putShort(0).array()
        return sealed(head + data + ByteArray(2))
    }
}
