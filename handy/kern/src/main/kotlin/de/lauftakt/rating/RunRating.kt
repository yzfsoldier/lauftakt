package de.lauftakt.rating

import de.lauftakt.tr
import org.json.JSONException
import org.json.JSONObject

enum class Feeling(private val de: String, private val en: String, val symbol: String) {
    VERY_BAD("Sehr schlecht", "Very bad", "😫"),
    BAD("Schlecht", "Bad", "🙁"),
    OKAY("Okay", "Okay", "😐"),
    GOOD("Gut", "Good", "🙂"),
    VERY_GOOD("Sehr gut", "Very good", "😄");

    val label: String get() = tr(de, en)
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
        /** Datensicherungen bis App 0.44 und Server 0.16 nennen sie noch bewertung_. */
        private val FILE = Regex("(?:rating|bewertung)_(\\d+)\\.json")

        /** Name in Datensicherungen und auf dem Handy. */
        fun fileName(runId: Long) = "rating_$runId.json"

        /** Kennung des Laufs, wenn [name] zu einer Bewertung gehört. */
        fun runId(name: String): Long? = FILE.matchEntire(name)?.groupValues?.get(1)?.toLongOrNull()

        const val MAX_EFFORT = 10
        const val MAX_NOTE = 1000

        fun effortLabel(effort: Int) = when (effort) {
            in 1..2 -> tr("sehr leicht", "very easy")
            in 3..4 -> tr("leicht", "easy")
            in 5..6 -> tr("mittel", "moderate")
            in 7..8 -> tr("anstrengend", "hard")
            9 -> tr("sehr anstrengend", "very hard")
            else -> tr("maximal", "maximal")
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
