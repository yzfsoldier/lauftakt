package de.lauftakt.test.report

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Von einem Sprachmodell geschriebene Auswertung eines Laufs. */
data class RunReport(
    val text: String,
    val suggestions: List<Suggestion>,
    val model: String,
    /** Zahlen aus dem Bericht, die nicht in den gesendeten Daten stehen. */
    val unknownNumbers: List<String>,
) {
    data class Suggestion(val text: String, val reason: String)

    fun toJson(): String = JSONObject()
        .put("bericht", text)
        .put("vorschlaege", JSONArray(suggestions.map { JSONObject().put("vorschlag", it.text).put("begruendung", it.reason) }))
        .put("modell", model)
        .put("unbekannte_zahlen", JSONArray(unknownNumbers))
        .toString()

    companion object {
        private const val MAX_SUGGESTIONS = 2
        private val DATE = Regex("""\b\d{1,2}\.\s?\d{1,2}\.""")
        private val THOUSANDS = Regex("""\b(\d)\.(\d{3})\b""")
        private val NUMBER = Regex("""\d+(?:[:.,]\d+)*""")

        /** Liest die Antwort des Modells; null, wenn sie nicht das verlangte Format hat. */
        fun fromAnswer(answer: String, model: String, sentData: String): RunReport? {
            val report = read(answer)?.copy(model = model) ?: return null
            val written = report.text + " " + report.suggestions.joinToString(" ") { it.reason }
            return report.copy(unknownNumbers = (numbers(written) - numbers(sentData)).sorted())
        }

        fun fromJson(json: String): RunReport? = read(json)?.let { report ->
            val o = JSONObject(json)
            val unknown = o.optJSONArray("unbekannte_zahlen") ?: JSONArray()
            report.copy(model = o.optString("modell"), unknownNumbers = List(unknown.length()) { unknown.getString(it) })
        }

        private fun read(json: String): RunReport? = try {
            val o = JSONObject(json)
            val list = o.getJSONArray("vorschlaege")
            val suggestions = List(list.length()) {
                val s = list.getJSONObject(it)
                Suggestion(s.getString("vorschlag"), s.getString("begruendung"))
            }
            RunReport(o.getString("bericht"), suggestions.take(MAX_SUGGESTIONS), "", emptyList())
                .takeIf { it.text.isNotBlank() }
        } catch (e: JSONException) {
            null
        }

        private fun numbers(text: String): Set<String> =
            NUMBER.findAll(text.replace(DATE, " ").replace(THOUSANDS, "$1$2")).map { it.value }.toSet()
    }
}
