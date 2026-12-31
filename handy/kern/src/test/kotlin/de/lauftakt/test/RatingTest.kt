package de.lauftakt.test

import de.lauftakt.test.history.RunParser
import de.lauftakt.test.rating.Feeling
import de.lauftakt.test.rating.RunRating
import de.lauftakt.test.report.ReportRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.ZoneId

class RatingTest {
    @Test fun reportReceivesOnlyGivenRatings() {
        val run = RunParser.parse(sequenceOf(RunSamples.HEADER) + RunSamples.run(3000) { 3.0 })!!
        fun current(rating: RunRating?) = JSONObject(
            ReportRequest.data(ZoneId.systemDefault(), run, null, "", ratings = rating?.let { mapOf(run.id to it) } ?: emptyMap()),
        ).getJSONObject("aktueller_lauf")
        val full = current(RunRating(7, Feeling.GOOD, "Beine schwer"))
        assertEquals("7 von 10 (anstrengend)", full.getString("anstrengung"))
        assertEquals("Gut", full.getString("gefuehl"))
        assertEquals("Beine schwer", full.getString("notiz"))
        for (key in listOf("anstrengung", "gefuehl", "notiz")) assertFalse(current(null).has(key))
        assertFalse(current(RunRating(7)).has("notiz"))
    }
}
