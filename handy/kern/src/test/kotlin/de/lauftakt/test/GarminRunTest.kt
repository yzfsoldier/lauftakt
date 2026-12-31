package de.lauftakt.test

import de.lauftakt.test.FitSamples.START_MS
import de.lauftakt.test.FitSamples.fit
import de.lauftakt.test.FitSamples.sealed
import de.lauftakt.test.history.FitFile
import de.lauftakt.test.history.GarminRun
import de.lauftakt.test.history.RunParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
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
}
