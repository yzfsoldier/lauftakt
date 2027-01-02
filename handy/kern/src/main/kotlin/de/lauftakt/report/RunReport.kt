package de.lauftakt.report

import de.lauftakt.Lang
import de.lauftakt.Language
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Von einem Sprachmodell geschriebene Auswertung eines Laufs. Texte können **fette** Stellen enthalten. */
data class RunReport(
    /** Gesamteindruck in einem Satz; leer bei Berichten aus App 0.13. */
    val summary: String,
    val points: List<Point>,
    val suggestions: List<Suggestion>,
    val model: String,
    /** Zahlen aus dem Bericht, die nicht in den gesendeten Daten stehen. */
    val unknownNumbers: List<String>,
) {
    data class Point(val title: String, val text: String)

    data class Suggestion(val text: String, val reason: String)

    fun toJson(): String = JSONObject()
        .put("fazit", summary)
        .put("punkte", JSONArray(points.map { JSONObject().put("titel", it.title).put("text", it.text) }))
        .put("vorschlaege", JSONArray(suggestions.map { JSONObject().put("vorschlag", it.text).put("begruendung", it.reason) }))
        .put("modell", model)
        .put("unbekannte_zahlen", JSONArray(unknownNumbers))
        .toString()

    companion object {
        private const val MAX_SUGGESTIONS = 2
        private const val MAX_POINTS = 3
        private val DATE = Regex("""\b\d{1,2}\.\s?\d{1,2}\.""")
        private val THOUSANDS = Regex("""\b(\d)\.(\d{3})\b""")
        private val THOUSANDS_ENGLISH = Regex("""\b(\d),(\d{3})\b""")
        private val NUMBER = Regex("""\d+(?:[:.,]\d+)*""")

        /** Liest die Antwort des Modells; null, wenn sie nicht das verlangte Format hat. */
        fun fromAnswer(answer: String, model: String, sentData: String): RunReport? {
            // Manche Modelle setzen Text oder ``` um das JSON.
            val json = answer.substring(answer.indexOf('{').coerceAtLeast(0), (answer.lastIndexOf('}') + 1).coerceAtLeast(answer.indexOf('{').coerceAtLeast(0)))
            val report = read(json, "")?.copy(model = model) ?: return null
            val written = (listOf(report.summary) + report.points.map { it.text } + report.suggestions.map { it.reason })
                .joinToString(" ")
            return report.copy(unknownNumbers = (numbers(written) - numbers(sentData)).sorted())
        }

        fun fromJson(json: String): RunReport? = read(json, readOld(json))?.let { report ->
            val o = JSONObject(json)
            val unknown = o.optJSONArray("unbekannte_zahlen") ?: JSONArray()
            report.copy(model = o.optString("modell"), unknownNumbers = List(unknown.length()) { unknown.getString(it) })
        }

        /** App 0.13 speicherte einen einzigen Fließtext unter "bericht". */
        private fun readOld(json: String) = try {
            JSONObject(json).optString("bericht")
        } catch (e: JSONException) {
            ""
        }

        private fun read(json: String, old: String): RunReport? = try {
            val o = JSONObject(json)
            val list = o.getJSONArray("vorschlaege")
            val suggestions = List(list.length()) {
                val s = list.getJSONObject(it)
                Suggestion(s.getString("vorschlag"), s.getString("begruendung"))
            }
            val points = if (old.isNotBlank()) listOf(Point("", old)) else o.getJSONArray("punkte").let { array ->
                List(array.length()) {
                    val p = array.getJSONObject(it)
                    Point(p.getString("titel").replace("**", "").trim().trimEnd(':'), p.getString("text"))
                }
            }
            val summary = if (old.isNotBlank()) "" else o.getString("fazit").replace("**", "").trim()
            RunReport(summary, points.take(MAX_POINTS), suggestions.take(MAX_SUGGESTIONS), "", emptyList())
                .takeIf { old.isNotBlank() || summary.isNotEmpty() && points.isNotEmpty() }
        } catch (e: JSONException) {
            null
        }

        /** Punkt und Komma bedeuten im Englischen das Gegenteil, und ein Datum sieht dort anders aus. */
        private fun numbers(text: String): Set<String> = NUMBER.findAll(
            if (Lang.current == Language.ENGLISH) text.replace(THOUSANDS_ENGLISH, "$1$2") else text.replace(DATE, " ").replace(THOUSANDS, "$1$2"),
        ).map { it.value }.toSet()
    }
}
