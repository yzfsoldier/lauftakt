package de.lauftakt.test.watch

import de.lauftakt.test.WatchSampleAccess
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppReceiverTest {
    private val app = "42fd7e57e7f450cab9ea7319fb5af5af"
    private val values = listOf(3, 17, 123456, 3030, 168, 1500, 3, 250, 0, 2, 152, 480000, 1123, 12, 9, 52500000, 13400000, 4, 300, 999999999, 25)
    // Sollwerte aus einer unabhängigen Python-Umsetzung der veröffentlichten Referenz
    private val plain = unhex("01da7ada7a0000006e050000001501000000030100000011010001e2400100000bd601000000a801000005dc010000000301000000fa01000000000100000002010000009801000753000100000463010000000c010000000901032116200100cc77c00100000004010000012c013b9ac9ff010000001900")
    private val cipher = unhex("a8c0847dfbf4b44a39e9222c69d361752212b61bfce9032de611f169f16fecc70fd0b6a8687a6591136dbe14379dc55ff447f577a844707721a9d5ec60951d67395bd376557c8b6417284c6f33efca1e186d20857d7ce6e0f8d2a3d131d461741429c67495677b1723252c3594c3042de1048e46076ac845")
    private val key = ByteArray(16) { it.toByte() }

    private fun unhex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** Inhalt ohne Füllbyte vorn und hinten, so wie ihn die Forerunner 570 im Klartext schickt. */
    private val clear = plain.copyOfRange(1, plain.size - plain[0])

    /**
     * Die Seite der Uhr, die eine Nachricht verschickt. Liefert, ob das Handy sie bestätigt hat.
     * Mit [other] antwortet daneben Garmin Connect, dessen Antworten Lauftakt nicht sieht.
     */
    private inner class Sender(val fragment: Int = 200, val encrypted: Boolean = false, val other: Boolean = false) {
        val got = ArrayList<Any?>()
        val log = ArrayList<String>()
        var blocked = 0
        val clock = FakeClock()
        val replies = ArrayDeque<ByteArray>()
        val receiver = AppReceiver(app, clock, { replies += it }, { log += it }, { got += it }, { blocked++ })

        private fun reply(): ByteArray? {
            if (!other) clock.runUntil(clock.now + 2000) { replies.isNotEmpty() }
            return replies.removeFirstOrNull()
        }

        fun send(id: String = app, wrongKey: Boolean = false, damage: Boolean = false, otherSum: Boolean = false): Boolean {
            receiver.received(bytes(0, 3) + unhex(id) + 0)
            val opened = reply()
            if (opened == null && !other) return false
            if (opened != null) assertArrayEquals(bytes(0, 3, 0, 1), opened)
            var secret: ByteArray? = null
            if (encrypted) {
                receiver.received(bytes(0xF1, 6))
                val answer = reply()
                if (answer != null) {
                    assertArrayEquals(bytes(0xF1, 5), answer.copyOf(2))
                    assertEquals(19, answer.size)
                    assertEquals(2, answer[18].toInt())
                }
                secret = if (wrongKey || other || answer == null) ByteArray(16) { 9 } else answer.copyOfRange(2, 18)
            }
            val data = if (secret == null) clear.clone() else Xxtea.encrypt(plain, secret)
            receiver.received(Writer().u8(0xF1).u8(0).u8(if (encrypted) 2 else 0).u32(data.size.toLong()).bytes())
            reply()?.let { assertArrayEquals(bytes(0xF1, 2, 0, 0, 0xFF), it) }
            val crc = crc16(data) xor if (otherSum) 1 else 0
            if (damage) data[5] = (data[5] + 1).toByte()
            val parts = data.toList().chunked(fragment)
            parts.forEachIndexed { i, part -> receiver.received(bytes((i shl 4) or 1) + part) }
            receiver.received(Writer().u8(0xF1).u8(1).u8(parts.size).u16(crc).bytes())
            val last = reply()
            if (last != null) {
                assertArrayEquals(bytes(0xF1, 2, 2), last.copyOf(3))
                assertEquals(parts.size, last[4].toInt())
            }
            receiver.received(bytes(0, 4))
            reply()?.let { assertArrayEquals(bytes(0, 4, 0, 1), it) }
            assertTrue(replies.isEmpty())
            return last != null && last[3].toInt() == 0
        }
    }

    @Test fun clearMessageLooksLikeTheRealWatch() {
        assertEquals(0x76, clear.size) // „f1000076000000“ im Protokoll vom 30.12.2026
        assertEquals("da7ada7a000000", clear.hex(7).substringBefore("…"))
    }

    @Test fun besideGarminConnectTheAppOnlyListens() {
        val s = Sender(other = true)
        repeat(50) {
            s.send()
            s.clock.runUntil(s.clock.now + 1000) { false }
        }
        assertEquals(List(50) { values }, s.got)
        assertTrue(s.log.any { "nur mitgehört" in it })
        assertTrue(s.log.none { "übernimmt" in it })
        assertEquals(0, s.blocked)
    }

    @Test fun takesOverWhenGarminConnectStopsAnswering() {
        val s = Sender()
        assertTrue(s.send())
        assertTrue(s.log.any { "Niemand antwortet" in it })
        assertTrue(s.log.any { "selbst beantwortet" in it })
    }

    @Test fun encryptedBesideGarminConnectIsReportedAsUnreadable() {
        val s = Sender(encrypted = true, other = true)
        repeat(12) { s.send() }
        assertTrue(s.got.isEmpty())
        assertEquals(1, s.blocked)
    }

    @Test fun cipherMatchesReference() {
        assertEquals("ab043705808c5d57", Xxtea.encrypt(ByteArray(8), ByteArray(16)).hex())
        assertArrayEquals(cipher, Xxtea.encrypt(plain, key))
        assertArrayEquals(plain, Xxtea.decrypt(cipher, key))
    }

    @Test fun messagesArriveInAnyPacketSize() {
        for (encrypted in listOf(true, false)) for (size in listOf(200, 19, 10)) {
            val s = Sender(size, encrypted)
            repeat(20) { assertTrue(s.send()) }
            assertEquals(List(20) { values }, s.got)
            assertEquals(0, s.blocked)
        }
    }

    @Test fun sampleIsUnderstood() {
        val s = Sender()
        s.send()
        assertEquals("17 3030 168 3 152 52.5", WatchSampleAccess.describe(s.got.single()))
    }

    @Test fun damagedMessageIsRefusedAndNextOneWorks() {
        val s = Sender()
        assertEquals(false, s.send(damage = true))
        assertEquals(true, s.send())
        assertEquals(listOf<Any?>(values), s.got)
    }

    @Test fun unknownChecksumDoesNotStopReadableMessages() {
        val s = Sender()
        repeat(3) { assertTrue(s.send(otherSum = true)) }
        assertEquals(List(3) { values }, s.got)
        assertEquals(1, s.log.count { "Prüfsumme" in it })
    }

    @Test fun otherAppsAreIgnored() {
        val s = Sender()
        repeat(20) { s.send(id = app.reversed()) }
        assertTrue(s.got.isEmpty())
        assertEquals(0, s.blocked)
    }

    @Test fun foreignKeysMeanAnotherAppAnswers() {
        val s = Sender(encrypted = true)
        repeat(12) { s.send(wrongKey = true) }
        assertTrue(s.got.isEmpty())
        assertEquals(1, s.blocked)
    }

    @Test fun runningSensorIsParsed() {
        // 2,75 m/s, 84 Schritte, 1,10 m, 1234,5 m
        val all = SensorProbe.parse(unhex("07" + "c002" + "54" + "6e00" + "39300000"))!!
        assertEquals("2.75 84 1.1 1234.5", "${all.speedMs} ${all.cadence} ${all.stepM} ${all.distanceM}")
        val short = SensorProbe.parse(unhex("00c00254"))!!
        assertEquals("2.75 84 null null", "${short.speedMs} ${short.cadence} ${short.stepM} ${short.distanceM}")
        assertNull(SensorProbe.parse(unhex("03c00254")))
        assertNull(SensorProbe.parse(ByteArray(0)))
    }

    @Test fun nonsenseIsHarmless() {
        val s = Sender()
        val random = java.util.Random(1)
        repeat(20_000) {
            s.receiver.received(ByteArray(random.nextInt(24)).also(random::nextBytes).also { b ->
                if (b.isNotEmpty() && random.nextInt(3) > 0) b[0] = if (random.nextBoolean()) 0 else 0xF1.toByte()
                if (b.size > 1 && random.nextBoolean()) b[1] = random.nextInt(8).toByte()
            })
        }
        assertTrue(s.got.isEmpty())
        s.replies.clear()
        assertTrue(s.send() || s.send()) // die erste darf als „blockiert“ gelten
    }

    @Test fun nestedValuesAreReadLevelByLevel() {
        // ["Hallo", [1, null], true, [2]]: Inhalte der inneren Listen folgen am Ende
        val texts = "0006" + "48616c6c6f" + "00"
        val data = "05" + "00000004" + "03" + "00000000" + "05" + "00000002" + "0901" + "05" + "00000001" +
            "01" + "00000001" + "00" + "01" + "00000002"
        fun section(magic: String, body: String) = magic + "%08x".format(body.length / 2) + body
        val result = WatchValues.decode(unhex(section("abcdabcd", texts) + section("da7ada7a", data)))
        assertEquals(listOf("Hallo", listOf(1, null), true, listOf(2)), result)
        assertNull(WatchValues.decode(unhex(section("da7ada7a", "00"))))
    }
}
