package de.lauftakt.test.watch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class WatchSessionTest {
    private val clock = FakeClock()
    private val file = Random(1).nextBytes(20_000).also { bytes -> for (i in bytes.indices step 3) bytes[i] = 0 }

    private inner class Result(val watch: FakeWatch, val choose: (List<WatchFile>) -> List<WatchFile>) : SessionListener {
        val log = ArrayList<String>()
        var listed = emptyList<WatchFile>()
        val loaded = LinkedHashMap<WatchFile, ByteArray>()
        var complete = false
        var failure: String? = null
        override fun log(line: String) { log += line }
        // Die Auswahl liest erst den Verlauf und kommt deshalb später.
        override fun listed(files: List<WatchFile>, load: (List<WatchFile>) -> Unit) {
            listed = files
            clock.after(300) { load(choose(files)) }
        }
        override fun loaded(file: WatchFile, bytes: ByteArray) { loaded[file] = bytes }
        override fun finished() { complete = true }
        override fun failed(reason: String) { failure = reason }
    }

    private fun newest(files: List<WatchFile>) = listOf(files.maxBy { it.seconds })

    private fun run(choose: (List<WatchFile>) -> List<WatchFile> = ::newest, setup: FakeWatch.() -> Unit): Result {
        val watch = FakeWatch(clock, file).apply(setup)
        val result = Result(watch, choose)
        val session = WatchSession(watch, clock, WatchSession.Phone("S23", "samsung", "dm1q"), result)
        watch.toPhone = session::received
        session.start()
        clock.runUntil(clock.now + 600_000) { result.complete || result.failure != null }
        clock.runUntil(clock.now + 100) { false }
        // Egal was passiert: Es gehen nur lesende Befehle zur Uhr.
        assertTrue("${watch.messages}", watch.messages.all { it in setOf(5000, 5002, 5043, 5044, 5050) })
        assertTrue("${watch.services}", watch.services.all { it in setOf(1, 9) })
        return result
    }

    private fun Result.isComplete(count: Int = 1) {
        assertNull("$failure\n${log.joinToString("\n")}", failure)
        assertEquals(log.joinToString("\n"), count, loaded.size)
        loaded.values.forEach { assertArrayEquals(file, it) }
    }

    @Test fun mehrereLäufeNacheinander() {
        for (closes in listOf(true, false)) run({ it.takeLast(3) }) { closesStream = closes }.isComplete(3)
        run({ it.filter { f -> f.index == 42 } + it.filter { f -> f.index == 42 } }) { fileList = false }.let {
            assertNull(it.failure)
            assertTrue(it.complete)
        }
    }

    @Test fun nurVorstellenFragtKeineDateienAb() {
        val watch = FakeWatch(clock, file)
        val result = Result(watch, ::newest)
        val session = WatchSession(watch, clock, WatchSession.Phone("S23", "samsung", "dm1q"), result, onlyGreet = true)
        watch.toPhone = session::received
        session.start()
        clock.runUntil(clock.now + 600_000) { false }
        assertNull(result.failure)
        assertTrue(result.log.contains("Sitzung mit der Uhr steht"))
        assertEquals("Keine Dateianfragen", emptyList<Int>(), watch.services)
        assertTrue("${watch.messages}", watch.messages.isNotEmpty() && watch.messages.all { it in setOf(5000, 5050) })
    }

    @Test fun echtzeitWerteNurAufWunsch() {
        val watch = FakeWatch(clock, file).apply { refuse = RealtimeService.RESPIRATION.id }
        var values = RealtimeValues()
        val log = ArrayList<String>()
        var session: WatchSession? = null
        var ready = false
        val listener = object : SessionListener {
            override fun log(line: String) { log += line }
            override fun listed(files: List<WatchFile>, load: (List<WatchFile>) -> Unit) = error("nicht erwartet")
            override fun loaded(file: WatchFile, bytes: ByteArray) = error("nicht erwartet")
            override fun finished() = error("nicht erwartet")
            override fun failed(reason: String) = error(reason)
            override fun ready() { ready = true }
            override fun realtime(service: RealtimeService, data: ByteArray) { values = values.with(service, data) }
        }
        session = WatchSession(watch, clock, WatchSession.Phone("S23", "samsung", "dm1q"), listener, onlyGreet = true)
        watch.toPhone = session::received
        session.start()
        fun wait() = clock.runUntil(clock.now + 20_000) { false }
        wait()
        assertTrue(ready)
        assertEquals(emptyList<Int>(), watch.services)
        session.realtime(RealtimeService.entries.toSet())
        wait()
        assertEquals("Je eine Anmeldung, die abgelehnte nicht wiederholt", listOf(6, 7, 21), watch.services.sorted())
        assertTrue(log.any { "Atemfrequenz: von der Uhr abgelehnt" in it })
        watch.realtime(RealtimeService.HEART_RATE, byteArrayOf(3, 64, 48, -1, -1))
        watch.realtime(RealtimeService.STEPS, Writer().u32(8421).u32(10_000).bytes())
        wait()
        assertEquals(RealtimeValues(64, 48, 8421, 10_000), values)
        session.realtime(emptySet())
        wait()
        assertEquals(listOf(6, 7), watch.closed.sorted())
        watch.realtime(RealtimeService.HEART_RATE, byteArrayOf(3, 99, 48))
        wait()
        assertEquals("Nach dem Abbestellen zählt nichts mehr", 64, values.heartRate)
        session.realtime(setOf(RealtimeService.HEART_RATE))
        watch.realtime(RealtimeService.HEART_RATE, byteArrayOf(3, 70, 48))
        wait()
        assertEquals("Erneut abonnieren geht", 3, watch.services.count { it != 7 && it != 0 })
        assertTrue("Die Sitzung bleibt lesend", watch.messages.all { it in setOf(5000, 5050) })
    }

    @Test fun unbekannteEchtzeitWerteBleibenLeer() {
        val none = RealtimeValues()
        assertEquals(none, none.with(RealtimeService.HEART_RATE, byteArrayOf(0, 0, -1)))
        assertEquals(none, none.with(RealtimeService.RESPIRATION, byteArrayOf(-2)))
        assertEquals(14, none.with(RealtimeService.RESPIRATION, byteArrayOf(14)).breaths)
        for (service in RealtimeService.entries) assertEquals(none, none.with(service, ByteArray(0)))
    }

    @Test fun nichtsNeues() = run({ emptyList() }) { }.let {
        assertTrue(it.complete)
        assertEquals(listOf(9, 9), it.watch.services)
    }

    @Test fun gesperrteDateiHältDieÜbrigenNichtAuf() {
        val r = run({ it.takeLast(3) }) { deny = 2 }
        assertTrue(r.complete)
        r.isComplete(2)
    }

    @Test fun neuesVerfahren() {
        val r = run { }
        r.isComplete()
        assertEquals(8, r.listed.size)
        assertEquals(8, r.listed.map { it.key }.toSet().size)
        assertEquals(1_000_000_500L + 631_065_600, r.loaded.keys.single().seconds)
        assertEquals(listOf(9, 9, 1), r.watch.services)
        assertTrue(1 in r.watch.closed) // eigener Kanal wieder frei
        assertTrue(r.log.none { "12345678" in it }) // keine Seriennummer im Protokoll
    }

    @Test fun belegterKanalFührtZumFreien() {
        val r = run { busyChannel = true }
        r.isComplete()
        assertEquals(0x2812, r.watch.channel)
    }

    @Test fun andereSchreibweiseDerKanäle() = run { handleFlag = 0 }.isComplete()

    @Test fun älteresVerfahren() {
        val r = run { fileList = false }
        r.isComplete()
        assertEquals(listOf(41, 42), r.listed.map { it.index })
    }

    @Test fun neueDateilisteOhneAntwortFälltAufDasÄltereZurück() = run { rejectService = true }.isComplete()
    @Test fun ohneBegrüßung() = run { greets = false }.isComplete()
    @Test fun uhrSchließtDenDateikanalNicht() = run { closesStream = false }.isComplete()

    @Test fun verlorenePaketeWerdenNachgeholt() {
        for (every in listOf(7, 11, 23)) run { dropEvery = every; closesStream = false }.isComplete()
        run { dropEvery = 13; fileList = false }.isComplete()
    }

    @Test fun stummeUhrMeldetFehler() {
        val watch = FakeWatch(clock, file)
        val r = Result(watch, ::newest)
        val session = WatchSession(watch, clock, WatchSession.Phone("", "", ""), r)
        watch.toPhone = { }
        session.start()
        clock.runUntil(100_000) { r.failure != null }
        assertTrue(r.failure != null)
    }

    @Test fun müllBringtNichtsZumAbsturz() {
        val watch = FakeWatch(clock, file)
        val r = Result(watch, ::newest)
        val session = WatchSession(watch, clock, WatchSession.Phone("", "", ""), r)
        watch.toPhone = session::received
        session.start()
        val random = Random(2)
        repeat(20_000) {
            session.received(random.nextBytes(random.nextInt(1, 40)))
            if (it % 50 == 0) clock.runUntil(clock.now + 5) { false }
        }
    }
}
