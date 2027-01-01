package de.lauftakt.watch

import de.lauftakt.tr
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/** Eine Aktivität auf der Uhr. Je nach Protokoll zählt [index] (alt) oder [item] (neu). */
class WatchFile(
    /** Zeitpunkt der Aufzeichnung in Sekunden seit 1970. */
    val seconds: Long,
    val size: Long, val index: Int = -1, val item: ProtoMessage? = null,
) {
    /** Erkennt die Datei beim nächsten Abruf wieder. */
    val key: String get() = item?.message(1)?.let { "%x-%x".format(it.long(1) ?: 0, it.long(2) ?: 0) } ?: "$seconds-$size"

    companion object {
        /** Garmin zählt die Zeit in Sekunden ab dem 31.12.1989. */
        private const val EPOCH_S = 631_065_600L

        /**
         * Die Kennung beginnt mit dem Zeitpunkt der Aufzeichnung. Die Änderungszeit allein genügt
         * nicht, sie könnte sich auch später noch ändern.
         */
        fun time(uid: Long, modified: Long?): Long {
            val created = (uid ushr 32).takeIf { it in 800_000_000L..2_500_000_000L }
            return (listOfNotNull(created, modified?.takeIf { it > 0 }).minOrNull() ?: 0) + EPOCH_S
        }

        fun time(garmin: Long) = garmin + EPOCH_S
    }
}

/** Verbindung, über die [WatchSession] Pakete verschickt. */
interface Link {
    val payload: Int
    fun send(packet: ByteArray)
    /** Auf ein anderes Kanalpaar wechseln, z. B. 0x2812; [ready] sagt, ob es das gibt. */
    fun switchTo(channel: Int, ready: (Boolean) -> Unit)
}

interface SessionListener {
    fun log(line: String)
    /** Alle Aktivitäten der Uhr; [load] nennt die gewünschten und darf später gerufen werden. */
    fun listed(files: List<WatchFile>, load: (List<WatchFile>) -> Unit)
    fun loaded(file: WatchFile, bytes: ByteArray)
    fun finished()
    fun failed(reason: String)
    /** Nur mit `onlyGreet`: Die Uhr ist bereit für [WatchSession.realtime]. */
    fun ready() = Unit
    fun realtime(service: RealtimeService, data: ByteArray) = Unit
}

/**
 * Liest Aktivitäten direkt von einer Garmin-Uhr. Das Protokoll ist nicht offiziell dokumentiert;
 * Ablauf nach https://gadgetbridge.org/internals/specifics/garmin-protocol/, selbst umgesetzt.
 *
 * Die Klasse kann nur lesen: [sendMessage] und [sendFileService] lassen allein die dafür nötigen
 * Befehle durch. Löschen, Archivieren und „als übertragen markieren“ gibt es nicht. Sonst würde
 * Garmin Connect die Läufe womöglich nicht mehr abholen.
 */
class WatchSession(
    private val link: Link,
    private val clock: Clock,
    private val phone: Phone,
    private val listener: SessionListener,
    /** Nur anmelden und vorstellen, dann offen bleiben. */
    private val onlyGreet: Boolean = false,
) {
    class Phone(val name: String, val maker: String, val model: String)

    private class Open(val service: Int, val handle: Int, val reliable: ReliableChannel?, val receive: (ByteArray) -> Unit)

    private val open = HashMap<Int, Open>()
    private val foreign = HashSet<Int>()
    private var timer: Clock.Cancelable? = null
    private var over = false
    private var switches = 0
    private val cobs = Cobs.Decoder { message(it) }

    private var syncByList = false
    private var greeted = false
    private enum class Stage { OPEN, GREET, LIST, LOAD, HOLD }
    private var stage = Stage.OPEN
    private var requestId = 0
    private val parts = HashMap<Int, ByteArrayOutputStream>()
    private var pages = 0
    private val typeNames = HashMap<Long, String>()
    private val found = ArrayList<WatchFile>()

    private var oldDownload: OldDownload? = null
    private val queue = ArrayDeque<WatchFile>()
    private var current: WatchFile? = null
    private val stream = ByteArrayOutputStream()
    private var streamStarted = false

    private class OldDownload(val index: Int, val done: (ByteArray) -> Unit) {
        var size = -1L
        var crc = 0
        val data = ByteArrayOutputStream()
    }

    // --- Kanal öffnen -------------------------------------------------------------------------

    fun start() {
        waitFor(5000) { register(GFDI) } // Antwort auf das Aufräumen fehlt: trotzdem weiter
        link.send(Writer().u8(0).u8(CLOSE_ALL).u64(CLIENT).u16(0).bytes())
    }

    /** Anmeldungen sind ungesichert, gehen also gelegentlich verloren. Doppelte sind für die Uhr harmlos. */
    private fun register(service: Int, attempt: Int = 1) {
        waitFor(3000) {
            if (attempt < 4) register(service, attempt + 1) else fail(tr("Die Uhr antwortet nicht auf die Anmeldung.", "The watch does not respond to the sign-on."))
        }
        link.send(Writer().u8(0).u8(REGISTER).u64(CLIENT).u16(service).u8(RELIABLE).bytes())
    }

    /** Eigene Kanäle schließen. Die Verbindung von Garmin Connect bleibt davon unberührt. */
    fun close() {
        timer?.cancel()
        if (over) return
        over = true
        for (channel in open.values) {
            channel.reliable?.close()
            link.send(Writer().u8(0).u8(CLOSE).u64(CLIENT).u16(channel.service).u8(channel.handle).bytes())
        }
        open.clear()
    }

    /** Abonniert genau die [wanted] Echtzeit-Dienste und beendet die übrigen. */
    fun realtime(wanted: Set<RealtimeService>) {
        if (over || stage != Stage.HOLD) return
        for ((key, channel) in open.entries.map { it.key to it.value }) {
            val service = RealtimeService.of(channel.service) ?: continue
            if (service in wanted) continue
            open.remove(key)
            channel.reliable?.close()
            link.send(Writer().u8(0).u8(CLOSE).u64(CLIENT).u16(channel.service).u8(channel.handle).bytes())
        }
        realtimeWanted = wanted
        for (service in wanted) subscribe(service, 1)
    }

    private var realtimeWanted = emptySet<RealtimeService>()
    private val refused = HashSet<RealtimeService>()

    private fun subscribe(service: RealtimeService, attempt: Int) {
        if (over || service !in realtimeWanted || service in refused || open.values.any { it.service == service.id }) return
        if (attempt > 3) return listener.log("${service.title}: keine Antwort der Uhr")
        link.send(Writer().u8(0).u8(REGISTER).u64(CLIENT).u16(service.id).u8(0).bytes())
        clock.after(3000) { subscribe(service, attempt + 1) }
    }

    private fun realtimeRegistered(service: RealtimeService, status: Int, r: Reader) {
        if (status != 0) {
            refused += service
            return listener.log("${service.title}: von der Uhr abgelehnt (Status $status)")
        }
        if (open.values.any { it.service == service.id }) return
        val handle = r.u8()
        val receive: (ByteArray) -> Unit = { listener.realtime(service, it) }
        val reliable = if (r.left > 0 && r.u8() != 0) ReliableChannel(handle, link::payload, clock, link::send, receive) else null
        val channel = Open(service.id, handle, reliable, receive)
        if (service !in realtimeWanted) { // inzwischen abbestellt
            reliable?.close()
            link.send(Writer().u8(0).u8(CLOSE).u64(CLIENT).u16(service.id).u8(handle).bytes())
            return
        }
        listener.log("${service.title}: Echtzeit auf Kanal %02x".format(handle))
        open[if (reliable != null) 0x80 or (handle and 7) else handle] = channel
    }

    fun received(packet: ByteArray) {
        if (over || packet.isEmpty()) return
        try {
            val first = packet[0].toInt() and 0xFF
            if (first == 0) return management(Reader(packet.copyOfRange(1, packet.size)))
            // Garmin Connect teilt sich die Funkverbindung mit uns; seine Pakete gehen uns nichts an.
            val reliable = if (first and 0x80 != 0) open[0x80 or (first shr 4 and 7)]?.reliable else null
            if (reliable != null) return reliable.packet(packet)
            val channel = open[first]
            if (channel != null && channel.reliable == null) return channel.receive(packet.copyOfRange(1, packet.size))
            if (foreign.add(if (first and 0x80 != 0) first and 0xF0 else first)) {
                listener.log("Pakete einer anderen App auf Kanal %02x, übersprungen".format(first))
            }
        } catch (e: RuntimeException) {
            listener.log("Unlesbares Paket ${packet.hex()}: $e")
        }
    }

    private fun management(r: Reader) {
        val type = r.u8()
        if (r.u64() != CLIENT) return
        when (type) {
            CLOSE_ALL + 1 -> if (open.isEmpty()) register(GFDI)
            REGISTER + 1 -> registered(r.u16(), r.u8(), r)
            CLOSE + 1 -> {
                val service = r.u16()
                val handle = r.u8()
                val key = open.entries.firstOrNull { it.value.service == service && it.value.handle == handle }?.key ?: return
                open.remove(key)?.reliable?.close()
                listener.log("Uhr schließt Kanal %02x (Dienst %04x)".format(handle, service))
                if (RealtimeService.of(service) != null) return
                if (service == GFDI) fail(tr("Die Uhr hat die Verbindung zur App beendet.", "The watch ended the connection to the app.")) else streamDone()
            }
            else -> listener.log("Verwaltung, Typ $type")
        }
    }

    private fun registered(service: Int, status: Int, r: Reader) {
        RealtimeService.of(service)?.let { return realtimeRegistered(it, status, r) }
        if (status == IN_USE && r.left >= 2 && service == GFDI && switches < 4) {
            val free = r.u16()
            switches++
            listener.log("Kanal belegt, die Uhr nennt %04x als frei".format(free))
            timer?.cancel()
            link.switchTo(free) { ok -> if (ok) register(service) else fail(tr("Der freie Kanal %04x fehlt auf der Uhr.", "The free channel %04x is missing on the watch.").format(free)) }
            return
        }
        if (status != 0) return fail(when (status) {
            1 -> tr("Die Uhr kennt den Dienst %04x nicht.", "The watch does not know service %04x.").format(service)
            2 -> tr("Die Uhr verlangt erst eine Freigabe.", "The watch asks for permission first.")
            IN_USE -> tr("Der Kanal ist durch eine andere App belegt, vermutlich Garmin Connect.", "The channel is taken by another app, probably Garmin Connect.")
            else -> tr("Die Uhr lehnt die Anmeldung ab (Status $status).", "The watch rejects the sign-on (status $status).")
        })
        if (open.values.any { it.service == service }) return // Antwort auf eine wiederholte Anmeldung
        val handle = r.u8()
        val isReliable = r.left > 0 && r.u8() != 0
        listener.log("Dienst %04x offen auf Kanal %02x, gesichert: %s".format(service, handle, isReliable))
        val receive: (ByteArray) -> Unit = if (service == GFDI) cobs::feed else ::streamData
        val channel = if (isReliable) ReliableChannel(handle, link::payload, clock, link::send, receive) else null
        // Gesicherte Pakete nennen nur die unteren drei Bit; die Uhr meldet z. B. 04 oder 86.
        val key = if (isReliable) 0x80 or (handle and 7) else handle
        open[key] = Open(service, handle, channel, receive)
        if (service == GFDI) {
            stage = Stage.GREET
            // Einer zweiten App stellt sich die Uhr womöglich nicht noch einmal vor.
            waitFor(10_000) { listener.log("Keine Begrüßung, frage trotzdem nach Dateien"); requestList() }
        } else {
            write(key, Writer().u8(0).u8(0).u16(streamHandle).u16(0).bytes())
            waitFor(20_000) { fail(tr("Die Uhr beginnt die Übertragung nicht.", "The watch does not start the transfer.")) }
        }
    }

    private fun write(key: Int, data: ByteArray) {
        val channel = open[key] ?: return
        if (channel.reliable != null) return channel.reliable.write(data)
        val size = link.payload - 1
        for (i in data.indices step size) {
            link.send(byteArrayOf(channel.handle.toByte()) + data.copyOfRange(i, minOf(i + size, data.size)))
        }
    }

    // --- Nachrichten --------------------------------------------------------------------------

    private fun sendMessage(type: Int, body: ByteArray) {
        check(type in READ_ONLY) { "Befehl $type ist in dieser App gesperrt" }
        val key = open.entries.firstOrNull { it.value.service == GFDI }?.key ?: return
        val message = Writer().u16(body.size + 6).u16(type).raw(body).bytes()
        write(key, Cobs.encode(Writer().raw(message).u16(crc16(message)).bytes()))
    }

    private fun reply(type: Int, status: Int = ACK, more: ByteArray = ByteArray(0)) =
        sendMessage(RESPONSE, Writer().u16(type).u8(status).raw(more).bytes())

    private fun message(bytes: ByteArray) {
        if (over) return
        if (bytes.size < 6 || Reader(bytes).u16() != bytes.size ||
            crc16(bytes, bytes.size - 2) != Reader(bytes.copyOfRange(bytes.size - 2, bytes.size)).u16()
        ) {
            listener.log("Beschädigte Nachricht verworfen: ${bytes.hex()}")
            return
        }
        val r = Reader(bytes.copyOfRange(2, bytes.size - 2))
        var type = r.u16()
        if (type and 0x8000 != 0) type = (type and 0xFF) + 5000
        when (type) {
            DEVICE_INFORMATION -> deviceInformation(r)
            CONFIGURATION -> configuration(r)
            AUTH_NEGOTIATION -> {
                val unknown = r.u8()
                val flags = r.u32()
                listener.log("Uhr fragt nach Verschlüsselung (Merkmale %08x)".format(flags))
                reply(type, more = Writer().u8(0).u8(unknown).u32(flags).bytes())
            }
            RESPONSE -> response(r)
            FILE_DATA -> oldData(r)
            PROTOBUF_REQUEST, PROTOBUF_RESPONSE -> protobuf(type, r)
            else -> {
                listener.log("Nachricht $type nicht benötigt (${r.left} Byte)")
                reply(type, UNSUPPORTED)
            }
        }
    }

    private fun deviceInformation(r: Reader) {
        val protocol = r.u16()
        val product = r.u16()
        r.u32() // Seriennummer, gehört nicht ins Protokoll
        val software = r.u16()
        val packet = r.u16()
        r.text()
        val name = r.text()
        listener.log("Uhr: $name, Produkt $product, Software %.2f, Protokoll $protocol, Nachricht max. $packet".format(software / 100.0))
        reply(DEVICE_INFORMATION, more = Writer()
            .u16(150).u16(0xFFFF).u32(0xFFFFFFFFL).u16(7791).u16(0xFFFF)
            .text(phone.name).text(phone.maker).text(phone.model)
            .u8(if (protocol / 100 == 1) 1 else 0).bytes())
        if (stage == Stage.GREET) waitFor(10_000) { listener.log("Keine Fähigkeiten gemeldet, frage trotzdem"); requestList() }
    }

    private fun configuration(r: Reader) {
        val abilities = r.raw(r.u8())
        fun has(bit: Int) = abilities.getOrNull(bit / 8)?.let { it.toInt() shr (bit % 8) and 1 == 1 } ?: false
        syncByList = has(ABILITY_FILE_LIST)
        listener.log("Fähigkeiten ${abilities.hex()}, neue Dateiliste: $syncByList")
        reply(CONFIGURATION)
        val ours = ByteArray(16)
        for (bit in OUR_ABILITIES) ours[bit / 8] = (ours[bit / 8].toInt() or (1 shl bit % 8)).toByte()
        sendMessage(CONFIGURATION, Writer().u8(ours.size).raw(ours).bytes())
        if (stage != Stage.GREET) return
        greeted = true
        waitFor(1500) { requestList() }
    }

    private fun response(r: Reader) {
        val type = r.u16()
        val status = r.u8()
        when {
            type == DOWNLOAD_REQUEST -> oldStarted(status, r)
            type == PROTOBUF_REQUEST && status == ACK && r.left >= 8 -> {
                r.raw(7)
                val code = r.u8()
                if (code != 0) listener.log("Uhr versteht die Dateianfrage nicht (Code $code)")
            }
            status != ACK -> listener.log("Uhr lehnt Nachricht $type ab (Status $status) ${r.raw().hex()}")
        }
    }

    // --- Dateiliste ---------------------------------------------------------------------------

    private fun requestList() {
        if (onlyGreet) {
            timer?.cancel()
            stage = Stage.HOLD
            listener.log("Sitzung mit der Uhr steht")
            listener.ready()
            return
        }
        stage = Stage.LIST
        if (!greeted) syncByList = true // unbekannt: erst das neue Verfahren versuchen
        if (syncByList) requestPage(null) else requestDirectory()
    }

    private fun requestPage(session: Long?) {
        waitFor(15_000) { listFailed("Keine Antwort auf die Dateiliste") }
        // Ohne Ausschluss kommen auch Läufe, die Garmin Connect schon abgeholt hat.
        sendFileService(ProtoWriter().message(ITEM_LIST_REQUEST) {
            if (session != null) int(1, session)
            int(7, 0) // Änderungszeit mitliefern
        }.done())
    }

    private fun listFailed(reason: String) {
        listener.log("$reason; versuche das ältere Verfahren")
        syncByList = false
        found.clear()
        requestDirectory()
    }

    private fun listPage(list: ProtoMessage) {
        val status = list.long(1) ?: 0
        if (status != 0L) return listFailed("Dateiliste abgelehnt (Status $status)")
        val items = list.messages(4).map { ProtoMessage(it) }
        for (item in items) {
            val data = item.message(2) ?: continue
            val key = data.long(3)
            val name = data.text(2)?.ifEmpty { null } ?: key?.let { typeNames[it] } ?: continue
            if (key != null) typeNames[key] = name
            if (!name.equals(ACTIVITY_NAME, ignoreCase = true)) continue
            val uid = item.message(1) ?: continue
            found += WatchFile(WatchFile.time(uid.long(1) ?: 0, item.long(7)), item.long(3) ?: 0, item = item)
        }
        pages++
        val session = list.long(2)
        listener.log("Dateiliste Seite $pages: ${items.size} Einträge, bisher ${found.size} Aktivitäten")
        if (session != null && items.isNotEmpty() && pages < 100) requestPage(session)
        else listed("Arten auf der Uhr: ${typeNames.values.toSortedSet().joinToString()}")
    }

    private fun requestDirectory() = startOld(0) { bytes ->
        // Kopf und Einträge sind je 16 Byte lang.
        for (i in 0 until bytes.size / 16) {
            val r = Reader(bytes.copyOfRange(i * 16, i * 16 + 16))
            val index = r.u16()
            val type = r.u8()
            val subtype = r.u8()
            r.raw(4)
            val size = r.u32()
            if (type == 128 && subtype == 4) found += WatchFile(WatchFile.time(r.u32()), size, index = index)
        }
        listed("Verzeichnis mit ${bytes.size / 16} Einträgen")
    }

    private fun listed(note: String) {
        listener.log("$note. ${found.size} Aktivitäten")
        stage = Stage.LOAD
        waitFor(60_000) { fail(tr("Die Auswahl der Läufe dauert zu lange.", "Selecting the runs takes too long.")) }
        listener.listed(found.toList()) { files ->
            if (over || queue.isNotEmpty() || current != null) return@listed
            queue += files
            loadNext()
        }
    }

    private fun loadNext() {
        timer?.cancel()
        val file = queue.removeFirstOrNull()
        current = file
        if (file == null) {
            close()
            listener.finished()
        } else if (file.item != null) requestItem(file) else startOld(file.index) { loaded(it) }
    }

    private fun loaded(bytes: ByteArray) {
        val file = current ?: return
        listener.log("${bytes.size / 1024} KB geladen")
        listener.loaded(file, bytes)
        loadNext()
    }

    /** Eine einzelne Datei, die nicht zu bekommen ist, soll die übrigen nicht aufhalten. */
    private fun skip(reason: String) {
        listener.log(reason)
        if (stage == Stage.LOAD) loadNext() else fail(reason)
    }

    // --- Neues Verfahren: eigener Kanal je Datei -----------------------------------------------

    private var streamHandle = 0

    private fun sendFileService(service: ByteArray) {
        val fields = ProtoMessage(service).numbers
        check(fields.all { it in READ_ONLY_SERVICES }) { "Dateibefehl $fields ist in dieser App gesperrt" }
        val smart = ProtoWriter().bytes(FILE_SERVICE, service).done()
        val id = requestId++ and 0xFFFF
        sendMessage(PROTOBUF_REQUEST, Writer().u16(id).u32(0).u32(smart.size.toLong()).u32(smart.size.toLong()).raw(smart).bytes())
    }

    private fun requestItem(file: WatchFile) {
        val item = file.item!!
        val uid = item.message(1)!!
        waitFor(20_000) { fail(tr("Die Uhr antwortet nicht auf die Dateianfrage.", "The watch does not respond to the file request.")) }
        sendFileService(ProtoWriter().message(PULL_REQUEST) {
            message(1) {
                message(1) { fixed64(1, uid.long(1) ?: 0); fixed64(2, uid.long(2) ?: 0) }
                message(2) { bytes(2, ACTIVITY_NAME.toByteArray()) }
                int(3, file.size)
            }
            int(2, 24) // Priorität
            int(3, 0) // Übertragung über einen eigenen Kanal
            int(4, 0) // von Anfang an
            int(5, 15) // komprimiert
        }.done())
    }

    private fun protobuf(type: Int, r: Reader) {
        val id = r.u16()
        val offset = r.u32()
        val total = r.u32()
        val data = r.raw(r.u32().coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        fun answer(code: Int) = reply(type, ACK, Writer().u16(id).u32(offset).u8(if (code == 0) 0 else 1).u8(code).bytes())
        val key = type shl 16 or id
        val part = if (offset == 0L) ByteArrayOutputStream().also { parts[key] = it } else parts[key]
        if (part == null || part.size().toLong() != offset || total > 1_000_000) return answer(102)
        part.write(data, 0, data.size)
        if (part.size() < total) return answer(0)
        parts.remove(key)
        val smart = ProtoMessage(part.toByteArray())
        val service = smart.message(FILE_SERVICE)
        if (service == null) {
            listener.log("Anfrage an Dienst ${smart.numbers} nicht benötigt")
            return answer(201)
        }
        if (offset == 0L) reply(type) else answer(0)
        when {
            service.raw(ITEM_LIST_RESPONSE) != null -> if (stage == Stage.LIST) listPage(service.message(ITEM_LIST_RESPONSE)!!)
            service.raw(PULL_RESPONSE) != null -> pullAnswer(service.message(PULL_RESPONSE)!!)
            service.raw(TRANSFER_STATUS_REQUEST) != null -> {
                val body = ProtoWriter().bytes(FILE_SERVICE,
                    ProtoWriter().message(TRANSFER_STATUS_RESPONSE) { int(1, 1) }.done()).done()
                sendMessage(PROTOBUF_RESPONSE, Writer().u16(id).u32(0).u32(body.size.toLong()).u32(body.size.toLong()).raw(body).bytes())
                val request = service.message(TRANSFER_STATUS_REQUEST)!!
                request.long(3)?.let { listener.log("Uhr meldet Übertragungsproblem $it") }
            }
            else -> listener.log("Dateidienst ${service.numbers} nicht benötigt")
        }
    }

    private fun pullAnswer(answer: ProtoMessage) {
        val result = answer.long(1) ?: 0
        if (current == null) return
        if (result != 0L) return skip(tr("Die Uhr gibt die Datei nicht frei (Ergebnis $result).", "The watch does not release the file (result $result)."))
        streamHandle = (answer.long(3) ?: 0).toInt()
        stream.reset()
        streamStarted = false
        register(FILE_TRANSFER)
    }

    private fun streamData(data: ByteArray) {
        waitFor(15_000) { streamDone() }
        if (!streamStarted) {
            if (data.size < 3 || data.take(3).any { it.toInt() != 0 }) return fail(tr("Unerwarteter Beginn der Übertragung: ${data.hex()}", "Unexpected start of the transfer: ${data.hex()}"))
            streamStarted = true
            stream.write(data, 3, data.size - 3)
        } else stream.write(data, 0, data.size)
    }

    private fun streamDone() {
        // Schließt die Uhr den Kanal nicht selbst, übernimmt das die App.
        open.entries.firstOrNull { it.value.service == FILE_TRANSFER }?.let { (key, channel) ->
            open.remove(key)
            channel.reliable?.close()
            link.send(Writer().u8(0).u8(CLOSE).u64(CLIENT).u16(FILE_TRANSFER).u8(channel.handle).bytes())
        }
        val packed = stream.toByteArray()
        loaded(inflate(packed) ?: return skip(tr("Die Datei kam unvollständig an (${packed.size} Byte).", "The file arrived incomplete (${packed.size} bytes).")))
    }

    private fun inflate(packed: ByteArray): ByteArray? {
        if (packed.size > 12 && String(packed, 8, 4) == ".FIT") return packed
        val inflater = Inflater()
        return try {
            inflater.setInput(packed)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16_384)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0) return null
                out.write(buffer, 0, n)
                if (out.size() > MAX_FILE) return null
            }
            out.toByteArray()
        } catch (e: java.util.zip.DataFormatException) {
            null
        } finally {
            inflater.end()
        }
    }

    // --- Älteres Verfahren: Datei in nummerierten Stücken ---------------------------------------

    private fun startOld(index: Int, done: (ByteArray) -> Unit) {
        oldDownload = OldDownload(index, done)
        waitFor(20_000) { fail(tr("Die Uhr antwortet nicht auf die Anfrage nach Datei $index.", "The watch does not respond to the request for file $index.")) }
        sendMessage(DOWNLOAD_REQUEST, Writer().u16(index).u32(0).u8(1).u16(0).u32(0).u8(0).bytes())
    }

    private fun oldStarted(status: Int, r: Reader) {
        val download = oldDownload ?: return
        val result = if (status == ACK) r.u8() else -1
        if (result != 0) return skip(tr("Die Uhr gibt Datei ${download.index} nicht frei (Status $status, Ergebnis $result).", "The watch does not release file ${download.index} (status $status, result $result)."))
        download.size = r.u32()
        if (download.size > MAX_FILE) return skip(tr("Datei ${download.index} ist unerwartet groß.", "File ${download.index} is unexpectedly large."))
        listener.log("Datei ${download.index}: ${download.size} Byte")
        if (download.size == 0L) oldFinished(download)
    }

    private fun oldData(r: Reader) {
        val download = oldDownload ?: return
        r.u8()
        val crc = r.u16()
        val offset = r.u32()
        val data = r.raw()
        fun answer(result: Int) = reply(FILE_DATA, more = Writer().u8(result).u32(download.data.size().toLong()).bytes())
        if (offset != download.data.size().toLong()) return answer(4)
        val sum = crc16(data, start = download.crc)
        if (sum != crc) return answer(3)
        download.crc = sum
        download.data.write(data, 0, data.size)
        answer(0)
        waitFor(15_000) { fail(tr("Die Übertragung ist stehen geblieben.", "The transfer has stalled.")) }
        if (download.size >= 0 && download.data.size() >= download.size) oldFinished(download)
    }

    private fun oldFinished(download: OldDownload) {
        oldDownload = null
        download.done(download.data.toByteArray())
    }

    // --- Ablauf --------------------------------------------------------------------------------

    private fun fail(reason: String) {
        if (over) return
        close()
        listener.failed(reason)
    }

    private fun waitFor(ms: Long, action: () -> Unit) {
        timer?.cancel()
        timer = clock.after(ms) { if (!over) action() }
    }

    internal companion object {
        /** Kennnummer dieser App. Garmin Connect nutzt 1, Gadgetbridge 2. */
        const val CLIENT = 0x4C61756674616B74L
        const val GFDI = 1
        const val FILE_TRANSFER = 0x2018
        const val REGISTER = 0
        const val CLOSE = 2
        const val CLOSE_ALL = 5
        const val RELIABLE = 2
        const val IN_USE = 3
        const val ACK = 0
        const val UNSUPPORTED = 2

        const val RESPONSE = 5000
        const val DOWNLOAD_REQUEST = 5002
        const val FILE_DATA = 5004
        const val DEVICE_INFORMATION = 5024
        const val PROTOBUF_REQUEST = 5043
        const val PROTOBUF_RESPONSE = 5044
        const val CONFIGURATION = 5050
        const val AUTH_NEGOTIATION = 5101
        val READ_ONLY = setOf(RESPONSE, DOWNLOAD_REQUEST, PROTOBUF_REQUEST, PROTOBUF_RESPONSE, CONFIGURATION)

        const val FILE_SERVICE = 43
        const val PULL_REQUEST = 1
        const val PULL_RESPONSE = 2
        const val TRANSFER_STATUS_REQUEST = 5
        const val ITEM_LIST_REQUEST = 9
        const val ITEM_LIST_RESPONSE = 10
        const val TRANSFER_STATUS_RESPONSE = 21
        val READ_ONLY_SERVICES = setOf(PULL_REQUEST, ITEM_LIST_REQUEST, TRANSFER_STATUS_RESPONSE)

        const val ABILITY_FILE_LIST = 90
        /** Dateiabgleich, Abgleich auf Wunsch des Handys, Mehrkanalbetrieb, neue Dateiliste. */
        val OUR_ABILITIES = listOf(3, 5, 76, ABILITY_FILE_LIST)
        const val ACTIVITY_NAME = "FIT_TYPE_4"
        const val MAX_FILE = 50_000_000
    }
}
