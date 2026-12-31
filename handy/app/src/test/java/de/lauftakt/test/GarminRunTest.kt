package de.lauftakt.test

import de.lauftakt.test.history.FitFile
import de.lauftakt.test.history.GarminRun
import de.lauftakt.test.history.RunParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GarminRunTest {
    private fun record(bytes: ByteArray) = RunParser.parse(GarminRun.read(bytes).toCsv().lineSequence())!!

    @Test fun runIsConverted() {
        val run = record(fit())
        assertEquals(START_MS, run.startedAtMs)
        assertEquals(1800, run.distanceM)
        assertEquals(600_000, run.durationMs)
        assertEquals(333, run.paceSeconds)
        assertEquals("Doppelschritte werden zu Schritten", 165, run.cadence)
        assertEquals(150, run.heartRate)
        assertEquals(listOf(12, 9, 130), listOf(run.ascentM, run.descentM, run.calories))
        assertEquals(3.2f, run.trainingEffect!!, 0.01f)
        assertEquals(100f, run.points.first().altitudeM!!, 0.2f)
        assertEquals(52.5, run.points.first().latitude!!, 1e-5)
        assertEquals(13.4, run.points.first().longitude!!, 1e-5)
        assertNull(run.targetPaceSeconds)
        assertNull(run.onTarget)
        assertEquals(0, run.pauses)
        assertEquals(333.0, run.bestTimes.getValue(1000).toDouble(), 2.0)
    }

    @Test fun runningFormIsRead() {
        val run = record(fit(form = true))
        assertEquals(272, run.contactMs!!)
        assertEquals(9.3f, run.oscillationCm!!, 0.01f)
        assertEquals(1.09f, run.stepM!!, 0.001f)
        assertEquals(260f, run.points.first().contactMs!!, 1f)
        assertNull(record(fit()).contactMs)
    }

    /** Aufzeichnung der App aus dem Garmin-Lauf, ohne Laufwerte und ohne die Zeilen in [missing]. */
    private fun recording(missing: IntRange): List<String> =
        GarminRun.read(fit()).toCsv().trim().lines().map { it.split(',').dropLast(3).joinToString(",") }
            .filterIndexed { i, _ -> i - 1 !in missing }

    @Test fun gapsAreFilledWithoutChangingTheRun() {
        val garmin = GarminRun.read(fit(form = true))
        val csv = recording(200..259)
        val before = RunParser.parse(csv.asSequence())!!
        val filled = garmin.complete(csv)!!
        val after = RunParser.parse(filled.lineSequence())!!
        assertEquals(listOf(before.id, before.distanceM, before.durationMs, 0), listOf(after.id, after.distanceM, after.durationMs, after.pauses))
        assertEquals(csv.size + 60 - 2, filled.trim().lines().size) // je 1 s Abstand zu den Nachbarn
        assertTrue(after.points.size > before.points.size)
        assertEquals(272, after.contactMs!!)
        assertNull("Beim zweiten Mal gibt es nichts mehr zu tun", garmin.complete(filled.trim().lines()))
    }

    @Test fun missingEndIsAdded() {
        val garmin = GarminRun.read(fit(form = true))
        val csv = recording(400..700)
        assertEquals(1197, RunParser.parse(csv.asSequence())!!.distanceM)
        val after = RunParser.parse(garmin.complete(csv)!!.lineSequence())!!
        assertEquals(1800, after.distanceM)
        assertEquals(600_000, after.durationMs)
        assertEquals(START_MS, after.id)
        assertEquals(12, after.ascentM)
    }

    @Test fun pauseIsNotRunningTime() {
        val run = record(fit(pauseAt = 300, pause = 60))
        assertEquals(600_000, run.durationMs)
        assertEquals(1, run.pauses)
        assertEquals(60_000, run.pausedMs)
        assertEquals(1800, run.distanceM)
    }

    @Test fun runBeginsWithTheTimer() {
        val run = record(fit(firstRecord = 4))
        assertEquals(START_MS, run.startedAtMs)
        assertEquals(600_000, run.durationMs)
        assertEquals(1800, run.distanceM)
    }

    @Test fun bigEndianAndDeveloperFieldsWork() {
        assertEquals(record(fit()), record(fit(order = ByteOrder.BIG_ENDIAN, developer = true)))
    }

    @Test fun damagedFilesAndOtherSportsAreRejected() {
        val good = fit()
        assertThrows(GarminRun.NotARun::class.java) { GarminRun.read(fit(sport = 2)) }
        for (size in listOf(0, 5, 14, 100, good.size - 1)) {
            assertThrows(IOException::class.java) { FitFile.read(good.copyOf(size)) }
        }
        val changed = good.clone().also { it[200] = (it[200] + 1).toByte() }
        assertThrows(IOException::class.java) { FitFile.read(changed) }
        // Auch bei stimmiger Prüfsumme darf unsinniger Inhalt nur als Lesefehler enden.
        val random = java.util.Random(1)
        repeat(300) {
            val bytes = good.clone()
            repeat(5) { bytes[14 + random.nextInt(bytes.size - 16)] = random.nextInt().toByte() }
            try {
                GarminRun.read(sealed(bytes)).toCsv()
            } catch (e: IOException) {
                // erwartet
            }
        }
        assertTrue(FitFile.isFit(good))
    }

    companion object {
        const val START_MS = 1_798_636_943_000
        private const val EPOCH_S = 631_065_600L

        private fun sealed(bytes: ByteArray) = bytes.also {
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
}
