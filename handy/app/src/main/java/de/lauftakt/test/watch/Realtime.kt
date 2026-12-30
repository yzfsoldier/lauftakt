package de.lauftakt.test.watch

/** Echtzeit-Dienste, die die Uhr selbst anbietet, auch ohne Datenfeld und ohne geöffnete Aktivität. */
enum class RealtimeService(val id: Int, val title: String) {
    HEART_RATE(6, "Puls"), STEPS(7, "Schritte"), RESPIRATION(21, "Atemfrequenz");

    companion object {
        fun of(id: Int) = entries.firstOrNull { it.id == id }
    }
}

/** Zuletzt gemeldete Werte; null, solange die Uhr nichts Brauchbares geschickt hat. */
data class RealtimeValues(
    val heartRate: Int? = null, val restingHeartRate: Int? = null,
    val steps: Long? = null, val stepGoal: Long? = null, val breaths: Int? = null,
) {
    /** Unverändert, wenn das Paket zu kurz ist. */
    fun with(service: RealtimeService, data: ByteArray): RealtimeValues {
        val r = Reader(data)
        return when (service) {
            RealtimeService.HEART_RATE -> {
                if (r.left < 3) return this
                r.u8() // Art der Messung
                fun pulse() = r.u8().takeIf { it in 1..254 }
                copy(heartRate = pulse(), restingHeartRate = pulse())
            }
            RealtimeService.STEPS ->
                if (r.left < 8) this else copy(steps = r.u32(), stepGoal = r.u32().takeIf { it > 0 })
            // Unbekannt meldet die Uhr als negative Zahl.
            RealtimeService.RESPIRATION ->
                if (r.left < 1) this else copy(breaths = r.u8().takeIf { it in 1..127 })
        }
    }
}
