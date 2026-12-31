package de.lauftakt.test.rating

import org.json.JSONException
import org.json.JSONObject

enum class Feeling(val label: String, val symbol: String) {
    VERY_BAD("Sehr schlecht", "😫"),
    BAD("Schlecht", "🙁"),
    OKAY("Okay", "😐"),
    GOOD("Gut", "🙂"),
    VERY_GOOD("Sehr gut", "😄"),
}

/** Eigene Einschätzung des Läufers; jede Angabe ist freiwillig. */
data class RunRating(
    /** 1–10 */
    val effort: Int? = null,
    val feeling: Feeling? = null,
    val note: String = "",
) {
    val isEmpty: Boolean get() = effort == null && feeling == null && note.isBlank()

    fun toJson(): String = JSONObject()
        .putOpt("anstrengung", effort)
        // 1–5 statt des Namens, damit Umbenennungen im Code alte Dateien nicht unlesbar machen.
        .putOpt("gefuehl", feeling?.let { it.ordinal + 1 })
        .put("notiz", note)
        .toString()

    companion object {
        const val MAX_EFFORT = 10
        const val MAX_NOTE = 1000

        fun effortLabel(effort: Int) = when (effort) {
            in 1..2 -> "sehr leicht"
            in 3..4 -> "leicht"
            in 5..6 -> "mittel"
            in 7..8 -> "anstrengend"
            9 -> "sehr anstrengend"
            else -> "maximal"
        }

        /** Null, wenn die Datei nichts Brauchbares enthält. */
        fun fromJson(json: String): RunRating? = try {
            val o = JSONObject(json)
            RunRating(
                o.optInt("anstrengung").takeIf { it in 1..MAX_EFFORT },
                Feeling.entries.getOrNull(o.optInt("gefuehl") - 1),
                o.optString("notiz").take(MAX_NOTE),
            ).takeUnless { it.isEmpty }
        } catch (e: JSONException) {
            null
        }
    }
}
