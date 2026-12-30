package de.lauftakt.test

import de.lauftakt.test.history.RunParser
import de.lauftakt.test.rating.Feeling
import de.lauftakt.test.rating.RatingStore
import de.lauftakt.test.rating.RunRating
import de.lauftakt.test.report.ReportRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RatingTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun ratingSurvivesRestartAndEmptyOneIsRemoved() {
        val ratings = listOf(RunRating(1), RunRating(feeling = Feeling.VERY_BAD), RunRating(10, Feeling.VERY_GOOD, "ä \"b\"\nc"))
        ratings.forEachIndexed { i, rating -> RatingStore.save(folder.root, i + 1L, rating) }
        RatingStore.load(folder.root)
        assertEquals(ratings, listOf(1L, 2L, 3L).map { RatingStore.ratings[it] })
        RatingStore.save(folder.root, 1, RunRating(note = "  "))
        RatingStore.delete(folder.root, 2)
        RatingStore.load(folder.root)
        assertEquals(setOf(3L), RatingStore.ratings.keys)
        RatingStore.delete(folder.root, 3)
        assertTrue(folder.root.list()!!.isEmpty())
    }

    @Test fun damagedFilesAreIgnored() {
        assertNull(RunRating.fromJson("kaputt"))
        assertNull(RunRating.fromJson("{}"))
        assertEquals(RunRating(note = "x"), RunRating.fromJson("""{"anstrengung":11,"gefuehl":6,"notiz":"x"}"""))
        assertNull(RatingStore.runId("lauftakt_a.csv"))
        assertEquals(5L, RatingStore.runId(RatingStore.file(folder.root, 5).name))
    }

    @Test fun reportReceivesOnlyGivenRatings() {
        val run = RunParser.parse(sequenceOf(RunParserTest.HEADER) + RunParserTest.run(3000) { 3.0 })!!
        fun current(rating: RunRating?) = JSONObject(
            ReportRequest.data(run, null, "", ratings = rating?.let { mapOf(run.id to it) } ?: emptyMap()),
        ).getJSONObject("aktueller_lauf")
        val full = current(RunRating(7, Feeling.GOOD, "Beine schwer"))
        assertEquals("7 von 10 (anstrengend)", full.getString("anstrengung"))
        assertEquals("Gut", full.getString("gefuehl"))
        assertEquals("Beine schwer", full.getString("notiz"))
        for (key in listOf("anstrengung", "gefuehl", "notiz")) assertFalse(current(null).has(key))
        assertFalse(current(RunRating(7)).has("notiz"))
    }
}
