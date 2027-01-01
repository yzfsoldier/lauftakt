package de.lauftakt.shoes

import de.lauftakt.tr
import de.lauftakt.sync.SharedSetting
import org.json.JSONException
import org.json.JSONObject

data class Shoe(val id: String, val model: String, val size: String = "", /** Schon vor Lauftakt gelaufen. */ val startM: Int = 0) {
    val label: String get() = if (size.isEmpty()) model else tr("$model, Größe $size", "$model, size $size")

    companion object {
        const val MAX_MODEL = 60
        const val MAX_SIZE = 12
        const val MAX_START_M = 99_999_000

        /** Meter aus einer Eingabe in km wie „412,5“, leer heißt 0. Null bei Unsinn. */
        fun parseKm(text: String): Int? {
            if (text.isBlank()) return 0
            val match = Regex("(\\d{1,5})(?:[.,](\\d{1,2}))?").matchEntire(text.trim()) ?: return null
            return match.groupValues[1].toInt() * 1000 + match.groupValues[2].padEnd(2, '0').toInt() * 10
        }
    }
}

/**
 * Alle Schuhe eines Nutzers samt Zuordnung der Läufe, unveränderlich. Besteht aus einzelnen Einträgen, von denen beim
 * Abgleich je der spätere gilt:
 * - schuh/KENNUNG: der Schuh als JSON, leer heißt gelöscht
 * - aktiv/ZEITPUNKT: Kennung des Schuhs, der für Läufe ab dann gilt, leer heißt keiner
 * - lauf/KENNUNG: von Hand gewählter Schuh eines Laufs oder [NONE]
 *
 * Kilometer stehen nirgends, sie ergeben sich aus den Läufen. So bleiben sie richtig, wenn Läufe später dazukommen oder verschwinden.
 */
class ShoeBox(val entries: Map<String, SharedSetting> = emptyMap()) {
    private val byId: Map<String, Shoe> = entries.mapNotNull { (key, it) -> if (key.startsWith(SHOE)) shoe(key.removePrefix(SHOE), it.value) else null }.associateBy { it.id }
    private val activations = entries.filterKeys { it.startsWith(ACTIVE) }.map { (key, it) -> key.removePrefix(ACTIVE).toLong() to it.value }.sortedByDescending { it.first }

    /** Der aktive zuerst, dann nach Modell. */
    val shoes: List<Shoe> get() = byId.values.sortedWith(compareBy({ it.id != active?.id }, { it.model.lowercase() }, { it.size }, { it.id }))

    val active: Shoe? get() = activations.firstOrNull()?.let { byId[it.second] }

    operator fun get(id: String): Shoe? = byId[id]

    /** Schuh des Laufs, der zu [runId] begann. */
    fun of(runId: Long): Shoe? = byId[entries[RUN + runId]?.value ?: activations.firstOrNull { it.first <= runId }?.second]

    /** Gesamte Strecke je Schuh in Metern samt dem, was er schon vorher hatte. [runs]: Beginn und Strecke jedes Laufs. */
    fun distances(runs: Iterable<Pair<Long, Int>>): Map<String, Int> {
        val sums = byId.mapValuesTo(mutableMapOf()) { it.value.startM }
        for ((id, distanceM) in runs) of(id)?.let { sums[it.id] = sums.getValue(it.id) + distanceM }
        return sums
    }

    /** Legt den Schuh an oder ändert ihn. [active] gilt für Läufe ab [now]. */
    fun save(shoe: Shoe, active: Boolean, now: Long): ShoeBox {
        val json = JSONObject().put("modell", shoe.model).put("groesse", shoe.size).put("startM", shoe.startM).toString()
        val saved = with(SHOE + shoe.id, json, now)
        return if (active == (saved.active?.id == shoe.id)) saved else saved.with("$ACTIVE$now", if (active) shoe.id else "", now)
    }

    fun delete(id: String, now: Long): ShoeBox = with(SHOE + id, "", now)

    /** Ordnet einen Lauf von Hand zu, null heißt ohne Schuh. */
    fun assign(runId: Long, shoe: String?, now: Long): ShoeBox = with("$RUN$runId", shoe ?: NONE, now)

    /** Übernimmt, was in [other] später geändert wurde. Ungültiges fällt weg. */
    fun merge(other: Map<String, SharedSetting>): ShoeBox =
        ShoeBox(entries + other.filter { (key, it) -> valid(key, it.value) && entries[key].let { old -> old == null || it.at > old.at } })

    private fun with(key: String, value: String, now: Long): ShoeBox {
        require(valid(key, value)) { "Ungültig: $key" }
        // Auch gegen einen Eintrag eines Geräts, dessen Uhr vorgeht, soll die Änderung gelten.
        return ShoeBox(entries + (key to SharedSetting(value, maxOf(now, (entries[key]?.at ?: 0) + 1))))
    }

    fun toJson(): String = JSONObject().apply { for ((key, it) in entries) put(key, JSONObject().put("value", it.value).put("at", it.at)) }.toString()

    companion object {
        /** Name in Datensicherungen und auf dem Handy. */
        const val FILE = "shoes.json"

        /** Datensicherungen bis App 0.44 und Server 0.16 haben noch den deutschen Namen. */
        fun isFile(name: String) = name == FILE || name == "schuhe.json"

        const val NONE = "-"
        private const val SHOE = "schuh/"
        private const val ACTIVE = "aktiv/"
        private const val RUN = "lauf/"
        private val KEY = Regex("$SHOE[A-Za-z0-9-]{1,40}|(?:$ACTIVE|$RUN)\\d{1,15}")
        private val ID = Regex("[A-Za-z0-9-]{1,40}")

        fun runKey(runId: Long) = "$RUN$runId"

        fun valid(key: String, value: String): Boolean = KEY.matches(key) && when {
            key.startsWith(SHOE) -> value.isEmpty() || shoe(key.removePrefix(SHOE), value) != null
            key.startsWith(ACTIVE) -> value.isEmpty() || ID.matches(value)
            else -> ID.matches(value)
        }

        private fun shoe(id: String, json: String): Shoe? = try {
            if (json.isEmpty()) null
            else JSONObject(json).let { Shoe(id, it.getString("modell"), it.optString("groesse"), it.optInt("startM")) }
                .takeIf { it.model.isNotBlank() && it.model.length <= Shoe.MAX_MODEL && it.size.length <= Shoe.MAX_SIZE && it.startM in 0..Shoe.MAX_START_M }
        } catch (e: JSONException) {
            null
        }

        /** Einträge aus [toJson], auch fremde und damit ungeprüfte; null, wenn es kein solches JSON ist. */
        fun parse(json: String): Map<String, SharedSetting>? = try {
            JSONObject(json).let { o -> o.keys().asSequence().associateWith { key -> o.getJSONObject(key).let { SharedSetting(it.getString("value"), it.getLong("at")) } } }
        } catch (e: JSONException) {
            null
        }
    }
}
