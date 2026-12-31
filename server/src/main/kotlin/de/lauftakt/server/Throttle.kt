package de.lauftakt.server

import java.time.Clock

/** Begrenzt Versuche je Schlüssel, etwa Name oder Adresse, innerhalb eines Zeitfensters. */
class Throttle(private val limit: Int, private val clock: Clock, private val windowMs: Long = 15 * 60_000L) {
    private class Entry(val since: Long, var count: Int)

    /** Älteste zuerst; die Obergrenze schützt den Speicher vor erfundenen Schlüsseln. */
    private val entries = object : LinkedHashMap<String, Entry>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, Entry>) = size > MAX_KEYS
    }

    /** Zählt den Versuch schon vorher, damit gleichzeitige Anfragen die Grenze nicht umgehen. */
    @Synchronized
    fun allow(key: String): Boolean {
        val now = clock.millis()
        val entry = entries[key]?.takeIf { now - it.since < windowMs }
            ?: Entry(now, 0).also { entries.remove(key); entries[key] = it }
        if (entry.count >= limit) return false
        entry.count++
        return true
    }

    @Synchronized
    fun reset(key: String) {
        entries.remove(key)
    }

    private companion object {
        const val MAX_KEYS = 10_000
    }
}
