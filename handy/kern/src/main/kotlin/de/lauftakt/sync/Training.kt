package de.lauftakt.sync

/** Eine Einstellung mit dem Zeitpunkt ihrer letzten Änderung; 0 heißt unbekannt. */
data class SharedSetting(val value: String, val at: Long)

/** Einstellungen zum Training, die auf allen Geräten gleich sein sollen. */
object Training {
    /** Ziel in eigenen Worten. */ const val GOAL = "goal"
    /** Zieltempo in Sekunden pro km. */ const val PACE = "pace"
    /** Gewohnte Schrittfrequenz. */ const val CADENCE = "cadence"

    const val MAX_GOAL = 300
    const val MIN_PACE = 210
    const val MAX_PACE = 540
    const val MIN_CADENCE = 145
    const val MAX_CADENCE = 200

    /** Null, wenn es die Einstellung nicht gibt oder der Wert nicht passt. */
    fun clean(name: String, value: String): String? = when (name) {
        GOAL -> value.trim().takeIf { it.length <= MAX_GOAL }
        PACE -> value.toIntOrNull()?.takeIf { it in MIN_PACE..MAX_PACE }?.toString()
        CADENCE -> value.toIntOrNull()?.takeIf { it in MIN_CADENCE..MAX_CADENCE }?.toString()
        else -> null
    }
}
