package de.lauftakt.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UploadPlanTest {
    private fun local(id: Long, hash: String, rating: String? = null) = LocalRun(id, hash, rating)
    private fun plan(local: LocalRun?, remote: RemoteRun?, last: LocalRun? = null) =
        UploadPlan.of(listOfNotNull(local), if (remote == null) emptyMap() else mapOf(1L to remote), Uploaded(if (last == null) emptyMap() else mapOf(1L to last)))
            .map { "${if (it.isNew) "neu " else ""}${if (it.csv) "csv " else ""}${if (it.rating) "bewertung" else ""}".trim() }.singleOrNull()

    @Test fun recordingsAreSentWhenMissingOrChangedHere() {
        assertEquals("neu csv", plan(local(1, "a"), null))
        assertEquals("schon einmal geschickt, dort aber verschwunden", "neu csv", plan(local(1, "a"), null, local(1, "a")))
        assertNull("aus der Datensicherung", plan(local(1, "a"), RemoteRun("a", null)))
        assertEquals("csv", plan(local(1, "a"), RemoteRun("b", null)))
        assertNull("der Server hat ihn ergänzt", plan(local(1, "a"), RemoteRun("b", null), local(1, "a")))
        assertEquals("die Uhr hat ihn hier ergänzt", "csv", plan(local(1, "c"), RemoteRun("a", null), local(1, "a")))
        assertNull("nur auf dem Server", plan(null, RemoteRun("a", null), local(1, "a")))
    }

    @Test fun ratingsFollowThePhoneButAreNeverLostByAccident() {
        assertEquals("neu csv bewertung", plan(local(1, "a", "x"), null))
        assertEquals("bewertung", plan(local(1, "a", "x"), RemoteRun("a", null)))
        assertNull(plan(local(1, "a", "x"), RemoteRun("a", "x")))
        assertEquals("bewertung", plan(local(1, "a", "y"), RemoteRun("a", "x"), local(1, "a", "x")))
        assertNull("nur der Server kennt eine", plan(local(1, "a"), RemoteRun("a", "x")))
        assertEquals("hier gelöscht", "bewertung", plan(local(1, "a"), RemoteRun("a", "x"), local(1, "a", "x")))
        assertNull("dort später geändert", plan(local(1, "a", "x"), RemoteRun("a", "z"), local(1, "a", "x")))
    }

    @Test fun oldestFirst() =
        assertEquals(listOf(1L, 2L, 3L), UploadPlan.of(listOf(local(3, "a"), local(1, "a"), local(2, "a")), emptyMap(), Uploaded()).map { it.run.id })

    @Test fun listSurvivesStorage() {
        val list = Uploaded(mapOf(1L to local(1, "a", """{"notiz":"\"ä\""}"""), 2L to local(2, "b")))
        list.keep(setOf(1, 2))
        val read = Uploaded.fromJson(list.toJson())
        assertEquals(list[1], read[1])
        assertEquals(list[2], read[2])
        for (bad in listOf("", "{", "[]", """{"x":{"csv":"a"}}""", """{"1":3}""")) assertNull(bad, Uploaded.fromJson(bad)[1])
    }

    @Test fun addressesNeedHttps() {
        for (good in listOf("lauf.example.de", " https://Lauf.example.de/ ", "https://lauf.example.de/konto?x=1")) {
            assertEquals(good, "https://lauf.example.de", ServerClient.normalizeAddress(good))
        }
        assertEquals("https://lauf.example.de:8443", ServerClient.normalizeAddress("lauf.example.de:8443"))
        for (bad in listOf("", "http://lauf.example.de", "ftp://x", "a b", "https://", "https://a@b.de")) assertNull(bad, ServerClient.normalizeAddress(bad))
    }
}
