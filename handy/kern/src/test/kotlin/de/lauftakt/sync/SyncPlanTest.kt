package de.lauftakt.sync

import de.lauftakt.sync.Known.DeletedHere
import de.lauftakt.sync.Known.Gone
import de.lauftakt.sync.Known.Same
import de.lauftakt.sync.Step.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SyncPlanTest {
    @get:Rule val folder = TemporaryFolder()

    private fun here(hash: String, rating: String? = null, at: Long = 0) = LocalRun(1, hash, rating, at)
    private fun there(hash: String, rating: String? = null, at: Long = 0) = RemoteRun(hash, rating, at)

    private fun steps(local: LocalRun?, remote: RemoteRun?, known: Known? = null, deleted: Boolean = false): List<Step> = SyncPlan.of(
        listOfNotNull(local), RemoteState("anna", if (remote == null) emptyMap() else mapOf(1L to remote), if (deleted) setOf(1) else emptySet()),
        if (known == null) emptyMap() else mapOf(1L to known),
    ).singleOrNull()?.steps ?: emptyList()

    @Test fun runsOnOneSideAreTransferred() {
        assertEquals(listOf(UPLOAD_NEW), steps(here("a"), null))
        assertEquals(listOf(UPLOAD_NEW, SEND_RATING), steps(here("a", "x"), null))
        assertEquals(listOf(DOWNLOAD_NEW), steps(null, there("a")))
        assertEquals(listOf(DOWNLOAD_NEW, TAKE_RATING), steps(null, there("a", "x")))
        assertEquals(emptyList<Step>(), steps(here("a", "x"), there("a", "x")))
    }

    @Test fun missingAloneNeverDeletes() {
        assertEquals("Server zurückgesetzt", listOf(UPLOAD_NEW), steps(here("a"), null, Same("a", null)))
        assertEquals("Datei auf dem Handy verschwunden", listOf(DOWNLOAD_NEW), steps(null, there("a"), Same("a", null)))
    }

    @Test fun deletionsFollowTheirMark() {
        assertEquals(listOf(DELETE_THERE), steps(null, there("a"), DeletedHere))
        assertEquals(listOf(DELETE_HERE), steps(here("a"), null, Same("a", null), deleted = true))
        assertEquals(listOf(DELETE_HERE), steps(here("a"), null, null, deleted = true))
        assertEquals(emptyList<Step>(), steps(null, null, Gone, deleted = true))
        assertEquals("im Web wiederhergestellt", listOf(DOWNLOAD_NEW), steps(null, there("a"), Gone))
        for (known in listOf(Gone, DeletedHere)) {
            assertEquals("hier wieder eingelesen", listOf(RESTORE, SEND_RATING), steps(here("a", "x"), null, known, deleted = true))
        }
        assertEquals("eingelesen, bevor der Server vom Löschen wusste", emptyList<Step>(), steps(here("a"), there("a"), DeletedHere))
    }

    @Test fun changedRecordings() {
        assertEquals("die Uhr hat ergänzt", listOf(UPLOAD_CHANGED), steps(here("b"), there("a"), Same("a", null)))
        assertEquals("der Server hat ergänzt", listOf(DOWNLOAD_CHANGED), steps(here("a"), there("b"), Same("a", null)))
        assertEquals("beide: der Server entscheidet", listOf(UPLOAD_CHANGED), steps(here("b"), there("c"), Same("a", null)))
        assertEquals(listOf(UPLOAD_CHANGED), steps(here("a"), there("b")))
    }

    @Test fun ratingsFollowTheSideThatChanged() {
        fun rating(here: String?, there: String?, last: String?, hereAt: Long = 0, thereAt: Long = 0) =
            steps(here("a", here, hereAt), there("a", there, thereAt), Same("a", last)).singleOrNull()
        assertEquals(SEND_RATING, rating("y", "x", "x"))
        assertEquals(SEND_RATING, rating(null, "x", "x"))
        assertEquals(TAKE_RATING, rating("x", "y", "x", hereAt = 9))
        assertEquals(TAKE_RATING, rating("x", null, "x"))
        assertEquals("spätere gewinnt", SEND_RATING, rating("y", "z", "x", 2, 1))
        assertEquals("spätere gewinnt", TAKE_RATING, rating("y", "z", "x", 1, 2))
        assertEquals("Vorhandenes geht vor", TAKE_RATING, rating(null, "z", "x"))
        assertEquals("Vorhandenes geht vor", SEND_RATING, rating("y", null, "x"))
        assertEquals("erster Abgleich", listOf(TAKE_RATING), steps(here("a"), there("a", "x")))
    }

    @Test fun oldestFirst() {
        val plan = SyncPlan.of(listOf(LocalRun(3, "a", null), LocalRun(1, "a", null)), RemoteState("anna", mapOf(2L to there("a")), setOf(0)), emptyMap())
        assertEquals(listOf(0L, 1L, 2L, 3L), plan.map { it.id })
    }

    @Test fun memorySurvivesAndRespectsDeletions() {
        val file = folder.root.resolve("stand.json")
        val memory = SyncMemory(file)
        memory.update(1, null, Same("a", "\"ä\""))
        memory.update(2, null, Gone)
        val before = memory.all()[1]
        memory.deletedHere(1)
        memory.update(1, before, Same("b", null))
        assertEquals(mapOf(1L to DeletedHere, 2L to Gone), SyncMemory(file).all())
        memory.update(1, DeletedHere, Same("a", "\"ä\""))
        memory.save()
        assertEquals(Same("a", "\"ä\""), SyncMemory(file).all()[1])
        // So schrieb es App 0.34.
        file.writeText("""{"5":{"csv":"h","bewertung":"{}"},"6":{"csv":"i"}}""")
        assertEquals(mapOf(5L to Same("h", "{}"), 6L to Same("i", null)), SyncMemory(file).all())
        for (bad in listOf("", "{", """{"x":{"csv":"a"}}""", """{"1":3}""")) { file.writeText(bad); assertTrue(bad, SyncMemory(file).all().isEmpty()) }
    }

    @Test fun addressesNeedHttps() {
        for (good in listOf("lauf.example.de", " https://Lauf.example.de/ ", "https://lauf.example.de/account?x=1")) {
            assertEquals(good, "https://lauf.example.de", ServerClient.normalizeAddress(good))
        }
        assertEquals("https://lauf.example.de:8443", ServerClient.normalizeAddress("lauf.example.de:8443"))
        for (bad in listOf("", "http://lauf.example.de", "ftp://x", "a b", "https://", "https://a@b.de")) assertNull(bad, ServerClient.normalizeAddress(bad))
    }
}
