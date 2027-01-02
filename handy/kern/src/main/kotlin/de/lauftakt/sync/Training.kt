package de.lauftakt.sync

import org.json.JSONException
import org.json.JSONObject

/** Eine Einstellung mit dem Zeitpunkt ihrer letzten Änderung; 0 heißt unbekannt. */
data class SharedSetting(val value: String, val at: Long) {
    companion object {
        fun toJson(entries: Map<String, SharedSetting>): String =
            JSONObject().apply { for ((key, it) in entries) put(key, JSONObject().put("value", it.value).put("at", it.at)) }.toString()

        /** Einträge aus [toJson], auch fremde und damit ungeprüfte; null, wenn es kein solches JSON ist. */
        fun parse(json: String): Map<String, SharedSetting>? = try {
            JSONObject(json).let { o -> o.keys().asSequence().associateWith { key -> o.getJSONObject(key).let { SharedSetting(it.getString("value"), it.getLong("at")) } } }
        } catch (e: JSONException) {
            null
        }
    }
}

/** Einstellungen, die auf allen Geräten gleich sein sollen, vor allem zum Training. */
object Training {
    /** Ziel in eigenen Worten. */ const val GOAL = "goal"
    /** Zieltempo in Sekunden pro km. */ const val PACE = "pace"
    /** Gewohnte Schrittfrequenz. */ const val CADENCE = "cadence"
    /** Dunkle Karte, [ON] oder [OFF]. Server vor 0.31 lehnen sie ab. */ const val DARK_MAP = "darkMap"

    const val ON = "on"
    const val OFF = "off"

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
        DARK_MAP -> value.takeIf { it == ON || it == OFF }
        else -> null
    }
}
