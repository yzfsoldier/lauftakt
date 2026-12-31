package de.lauftakt.test.watch

/**
 * Stellt fest, ob die Uhr Tempo und Schrittfrequenz auch über den genormten Laufsensor-Dienst von
 * Bluetooth sendet. Den dürfen mehrere Apps zugleich nutzen, auch neben Garmin Connect.
 * Ins Protokoll kommt nur, was vorhanden ist, nicht die Werte selbst.
 */
class SensorProbe(private val log: (String) -> Unit) {
    class Running(val speedMs: Double, val cadence: Int, val stepM: Double?, val distanceM: Double?)

    private var running = 0
    private var heart = 0

    fun running(packet: ByteArray) {
        val values = parse(packet) ?: return log("Laufsensor: unlesbar, ${packet.size} Byte")
        if (++running in REPORTED) {
            fun has(there: Boolean) = if (there) "ja" else "nein"
            log("Laufsensor: Paket $running, Tempo ${has(values.speedMs > 0)}, Schrittfrequenz ${has(values.cadence > 0)}, " +
                "Schrittlänge ${has(values.stepM != null)}, Distanz ${has(values.distanceM != null)}")
        }
    }

    fun heart(packet: ByteArray) {
        if (++heart in REPORTED) log("Pulssensor: Paket $heart, ${packet.size} Byte")
    }

    companion object {
        private val REPORTED = setOf(1, 2, 5, 10, 30, 60, 120, 300)

        /** Aufbau laut Bluetooth-Norm „RSC Measurement“. */
        fun parse(packet: ByteArray): Running? {
            if (packet.size < 4) return null
            val r = Reader(packet)
            val flags = r.u8()
            val speed = r.u16() / 256.0
            val cadence = r.u8()
            val step = flags and 1 != 0
            val distance = flags and 2 != 0
            if (r.left < (if (step) 2 else 0) + (if (distance) 4 else 0)) return null
            return Running(speed, cadence, if (step) r.u16() / 100.0 else null, if (distance) r.u32() / 10.0 else null)
        }
    }
}
