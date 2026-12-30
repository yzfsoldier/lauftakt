package de.lauftakt.test.watch

/** Das Wenige von Protocol Buffers, das die Dateiliste braucht. https://protobuf.dev/programming-guides/encoding/ */
class ProtoWriter {
    private val out = Writer()
    private fun varint(value: Long) {
        var v = value
        while (v and 0x7FL.inv() != 0L) { out.u8((v and 0x7F).toInt() or 0x80); v = v ushr 7 }
        out.u8(v.toInt())
    }
    fun int(field: Int, value: Long) = apply { varint(field.toLong() shl 3); varint(value) }
    fun fixed64(field: Int, value: Long) = apply { varint((field.toLong() shl 3) or 1); out.u64(value) }
    fun bytes(field: Int, value: ByteArray) = apply { varint((field.toLong() shl 3) or 2); varint(value.size.toLong()); out.raw(value) }
    fun message(field: Int, build: ProtoWriter.() -> Unit) = bytes(field, ProtoWriter().apply(build).done())
    fun done() = out.bytes()
}

/** Gelesene Nachricht: je Feldnummer alle Werte, als Long oder ByteArray. */
class ProtoMessage(bytes: ByteArray) {
    private val fields = HashMap<Int, MutableList<Any>>()

    init {
        val r = Reader(bytes)
        while (r.left > 0) {
            val key = varint(r)
            val value: Any = when ((key and 7).toInt()) {
                0 -> varint(r)
                1 -> r.u64()
                2 -> r.raw(varint(r).let { require(it in 0..r.left.toLong()); it.toInt() })
                5 -> r.u32()
                else -> throw IllegalArgumentException("Unbekannter Feldtyp")
            }
            fields.getOrPut((key ushr 3).toInt()) { mutableListOf() } += value
        }
    }

    val numbers get() = fields.keys.sorted()
    fun long(field: Int) = fields[field]?.lastOrNull() as? Long
    fun raw(field: Int) = fields[field]?.lastOrNull() as? ByteArray
    fun text(field: Int) = raw(field)?.let { String(it) }
    fun message(field: Int) = raw(field)?.let { ProtoMessage(it) }
    fun messages(field: Int) = fields[field].orEmpty().filterIsInstance<ByteArray>()

    private fun varint(r: Reader): Long {
        var result = 0L
        for (shift in 0 until 64 step 7) {
            val b = r.u8()
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
        }
        throw IllegalArgumentException("Zahl zu lang")
    }
}
