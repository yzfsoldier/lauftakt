package de.lauftakt.test.watch

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

/** Uhr zum Vorführen, wann welche Aktion fällig ist; ohne echte Wartezeiten. */
class FakeClock : Clock {
    private class Task(val at: Long, val order: Int, val action: () -> Unit)
    private val tasks = ArrayList<Task>()
    private var count = 0
    var now = 0L
        private set

    override fun after(ms: Long, action: () -> Unit): Clock.Cancelable {
        val task = Task(now + ms, count++, action)
        tasks += task
        return Clock.Cancelable { tasks -= task }
    }

    fun runUntil(limit: Long, done: () -> Boolean) {
        while (!done()) {
            val task = tasks.minWithOrNull(compareBy({ it.at }, { it.order })) ?: return
            if (task.at > limit) return
            tasks -= task
            now = task.at
            task.action()
        }
    }
}

/** Bildet das Verhalten einer Garmin-Uhr nach und merkt sich jeden Befehl der App. */
class FakeWatch(private val clock: FakeClock, private val file: ByteArray) : Link {
    var busyChannel = false
    var fileList = true
    var greets = true
    var rejectService = false
    var dropEvery = 0
    var closesStream = true
    /** 0x80: Kanalnummern wie 0x81, 0: wie 0x01. */
    var handleFlag = 0x80
    /** Diese Dateianfrage lehnt die Uhr ab, 0 = keine. */
    var deny = 0
    private var pulls = 0
    /** Diesen Dienst nutzt schon eine andere App. */
    var refuse = 0

    fun realtime(service: RealtimeService, data: ByteArray) = deliver(byteArrayOf((0x20 + service.id).toByte()) + data)

    val messages = ArrayList<Int>()
    val services = ArrayList<Int>()
    val closed = ArrayList<Int>()
    var channel = 0x2810
    lateinit var toPhone: (ByteArray) -> Unit

    private var packets = 0
    private var main: ReliableChannel? = null
    private var stream: ReliableChannel? = null
    private val cobs = Cobs.Decoder { message(it) }
    override val payload = 100

    override fun switchTo(channel: Int, ready: (Boolean) -> Unit) {
        this.channel = channel
        clock.after(5) { ready(true) }
    }

    override fun send(packet: ByteArray) { if (!lost()) clock.after(5) { receive(packet) } }
    private fun deliver(packet: ByteArray) { if (!lost()) clock.after(5) { toPhone(packet) } }
    private fun lost() = dropEvery > 0 && packets++ > 12 && packets % dropEvery == 0

    private fun receive(p: ByteArray) {
        val first = p[0].toInt() and 0xFF
        if (first and 0xF0 == 0x90) { main?.packet(p); return }
        if (first and 0xF0 == 0xA0) { stream?.packet(p); return }
        val r = Reader(p)
        r.u8()
        val type = r.u8()
        val client = r.u64()
        val service = r.u16()
        fun answer(build: Writer.() -> Unit) = deliver(Writer().u8(0).u8(type + 1).u64(client).u16(service).apply(build).bytes())
        when (type) {
            5 -> answer { u8(1) }
            0 -> when {
                busyChannel && channel == 0x2810 -> answer { u8(3).u16(0x2812) }
                service == 1 -> {
                    main = ReliableChannel(1, { payload }, clock, ::deliver, cobs::feed)
                    answer { u8(0).u8(handleFlag or 1).u8(1).u8(0) }
                    // Verkehr von Garmin Connect auf derselben Funkverbindung
                    deliver(byteArrayOf(0xC1.toByte(), 5, 1, 2, 3))
                    deliver(Writer().u8(0).u8(1).u64(1).u16(6).u8(0).u8(0x35).bytes())
                    if (greets) say(5024, Writer().u16(150).u16(4570).u32(12345678).u16(1234).u16(500)
                        .text("FR570").text("Forerunner").text("Forerunner 570").bytes())
                }
                RealtimeService.of(service) != null -> {
                    services += service
                    if (service == refuse) answer { u8(3).u16(0x2812) } else answer { u8(0).u8(0x20 + service).u8(0) }
                }
                else -> {
                    stream = ReliableChannel(2, { payload }, clock, ::deliver, ::streamRequest)
                    answer { u8(0).u8(handleFlag or 2).u8(1).u8(0) }
                }
            }
            2 -> closed += service
        }
    }

    private fun streamRequest(data: ByteArray) {
        check(data.contentEquals(byteArrayOf(0, 0, 7, 0, 0, 0)))
        val deflater = Deflater().apply { setInput(file); finish() }
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        stream!!.write(byteArrayOf(0, 0, 0))
        stream!!.write(out.toByteArray())
        if (closesStream) clock.after(5000) {
            toPhone(Writer().u8(0).u8(3).u64(WatchSession.CLIENT).u16(0x2018).u8(handleFlag or 2).u8(0).bytes())
        }
    }

    private fun say(type: Int, body: ByteArray) {
        val m = Writer().u16(body.size + 6).u16(type).raw(body).bytes()
        main!!.write(Cobs.encode(Writer().raw(m).u16(crc16(m)).bytes()))
    }

    private var oldFile = ByteArray(0)
    private var oldSent = 0
    private fun oldChunk() {
        val part = oldFile.copyOfRange(oldSent, minOf(oldSent + 300, oldFile.size))
        say(5004, Writer().u8(0).u16(crc16(oldFile, oldSent + part.size)).u32(oldSent.toLong()).raw(part).bytes())
        oldSent += part.size
    }

    private fun message(bytes: ByteArray) {
        val r = Reader(bytes.copyOf(bytes.size - 2))
        r.u16()
        val type = r.u16()
        messages += type
        when (type) {
            5000 -> {
                val to = r.u16()
                check(r.u8() == 0)
                if (to == 5024) say(5050, Writer().u8(16).raw(ByteArray(16).also { if (fileList) it[11] = 4 }).bytes())
                if (to == 5004) { check(r.u8() == 0); check(r.u32() == oldSent.toLong()); if (oldSent < oldFile.size) oldChunk() }
            }
            5002 -> {
                val index = r.u16()
                oldFile = if (index == 0) directory() else { check(index == 42); file }
                oldSent = 0
                say(5000, Writer().u16(5002).u8(0).u8(0).u32(oldFile.size.toLong()).bytes())
                oldChunk()
            }
            5043 -> {
                val id = r.u16()
                r.raw(12)
                val service = ProtoMessage(r.raw()).message(43)!!
                services += service.numbers
                say(5000, Writer().u16(5043).u8(0).u16(id).u32(0).u8(0).u8(0).bytes())
                if (rejectService) return
                val answer = service.message(9)?.let { list(it) } ?: ProtoWriter().message(2) { if (++pulls == deny) int(1, 8) else { int(1, 0); int(3, 7) } }.done()
                protobuf(id, ProtoWriter().bytes(43, answer).done())
            }
        }
    }

    /** Antworten über 150 Byte kommen in Stücken, wie bei der echten Uhr. */
    private fun protobuf(id: Int, body: ByteArray) {
        for (i in body.indices step 150) {
            val part = body.copyOfRange(i, minOf(i + 150, body.size))
            say(5044, Writer().u16(id).u32(i.toLong()).u32(body.size.toLong()).u32(part.size.toLong()).raw(part).bytes())
        }
    }

    private fun list(request: ProtoMessage) = ProtoWriter().message(10) {
        val second = request.long(1) == 9L
        int(1, 0)
        if (!second) int(2, 9)
        fun item(time: Long, key: Long, name: String?) = message(4) {
            message(1) { fixed64(1, time shl 32); fixed64(2, time) }
            message(2) { int(1, 0); if (name != null) bytes(2, name.toByteArray()); int(3, key) }
            int(3, file.size.toLong())
            int(7, time)
        }
        if (!second) {
            item(1_100_000_000, 32, "FIT_TYPE_32")
            item(1_000_000_000, 4, "FIT_TYPE_4")
            repeat(6) { item(1_000_000_100L + it, 4, null) }
        } else item(1_000_000_500, 4, null)
    }.done()

    private fun directory() = Writer().raw(ByteArray(16)).apply {
        fun entry(index: Int, subtype: Int, time: Long) = u16(index).u8(128).u8(subtype).u32(0).u32(file.size.toLong()).u32(time)
        entry(41, 4, 1_000_000_000); entry(42, 4, 1_000_000_500); entry(43, 32, 1_100_000_000)
    }.bytes()
}
