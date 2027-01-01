package de.lauftakt

import android.content.Context
import de.lauftakt.history.RunRepository
import de.lauftakt.rating.RatingStore
import de.lauftakt.rating.RunRating
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class FileMigrationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val files get() = context.filesDir
    private val cache get() = context.cacheDir
    private val run = RunSamples.file(900, 1_000_000)

    /** Alter und neuer Name; der Inhalt ist jeweils der alte Name, außer bei Lauf und Bewertung. */
    private val names = mapOf(
        "laeufe/lauftakt_2026-12-28_10-00-00.csv" to "runs/lauftakt_2026-12-28_10-00-00.csv", "laeufe/import_5.csv" to "runs/import_5.csv",
        "laeufe/bewertung_1000000.json" to "runs/rating_1000000.json", "laeufe/bericht_1000000.json" to "runs/report_1000000.json",
        "laeufe/wetter_1000000.json" to "runs/weather_1000000.json", "laeufe/orte.json" to "runs/places.json", "laeufe/schuhe.json" to "runs/shoes.json",
        "laeufe/von_der_uhr.txt" to "runs/from_watch.txt", "laeufe/uebernommen.txt" to "runs/adopted.txt", "laeufe/bericht.offen" to "runs/report.pending",
        "sicherung/vor-abgleich.zip" to "backup/before-sync.zip", "profil/7.jpg" to "profile/7.jpg", "hochgeladen.json" to "synced.json", "absturz.txt" to "crash.txt",
    )

    private fun content(old: String) = when {
        "lauftakt_" in old -> run
        "bewertung_" in old -> RunRating(7, note = "Beine schwer").toJson()
        else -> old
    }

    private fun all() = files.walk().filter { it.isFile }.associate { it.relativeTo(files).path to it.readText() }
    private val expected get() = names.entries.associate { (old, new) -> new to content(old) }

    @Before fun fill() {
        files.listFiles()!!.forEach { it.deleteRecursively() }
        cache.listFiles()!!.forEach { it.deleteRecursively() }
        for (old in names.keys) File(files, old).apply { parentFile!!.mkdirs() }.writeText(content(old))
        File(files, "laeufe/bewertung_1000000.json").setLastModified(1_700_000_000_000)
        File(cache, "karte").mkdirs()
    }

    @Test fun everythingKeepsItsContent() {
        FileMigration.run(context)
        assertEquals(expected, all())
        assertEquals(setOf("runs", "backup", "profile", "synced.json", "crash.txt"), files.list()!!.toSet())
        assertTrue(File(cache, "map").exists() && !File(cache, "karte").exists())
        assertEquals("der Abgleich vergleicht danach", 1_700_000_000_000, File(files, "runs/rating_1000000.json").lastModified())
        FileMigration.run(context)
        assertEquals("beim nächsten Start bleibt alles", expected, all())

        val directory = RunRepository.directory(context)
        assertEquals(listOf(1_000_000L), RunRepository(context.contentResolver, directory).load(null).map { it.id })
        RatingStore.load(directory)
        assertEquals("Beine schwer", RatingStore.ratings[1_000_000]?.note)
    }

    @Test fun continuesAfterEveryInterruption() {
        val steps = FileMigration.moves(files, cache).onEach { (from, to) -> FileMigration.move(from, to) }.count()
        assertTrue("$steps", steps >= 14)
        for (done in 0 until steps) {
            fill()
            FileMigration.moves(files, cache).take(done).forEach { (from, to) -> FileMigration.move(from, to) }
            FileMigration.run(context)
            assertEquals("nach $done Schritten abgebrochen", expected, all())
        }
    }

    @Test fun nothingIsOverwritten() {
        File(files, "runs").mkdirs()
        File(files, "runs/neu.csv").writeText("neu")
        File(files, "runs/import_5.csv").writeText("anders")
        FileMigration.run(context)
        assertEquals("neu", File(files, "runs/neu.csv").readText())
        assertEquals("anders", File(files, "runs/import_5.csv").readText())
        assertEquals("laeufe/import_5.csv", File(files, "laeufe/import_5.csv").readText())
        assertEquals(run, File(files, "runs/lauftakt_2026-12-28_10-00-00.csv").readText())
    }

    @Test fun failureStopsTheStart() {
        assertThrows(IOException::class.java) { FileMigration.move(File(files, "laeufe"), File(files, "fehlt/runs")) }
        assertTrue(File(files, "laeufe/import_5.csv").exists())
    }

    @Test fun settingsMoveToo() {
        context.getSharedPreferences("einstellungen", 0).edit().putInt("tempo", 330).putString("ziel", "10 km").putBoolean("ansagen", false).putLong("ziel_geaendert", 5).commit()
        FileMigration.run(context)
        val settings = Settings(context)
        assertEquals(330, settings.paceSeconds())
        assertEquals("10 km", settings.goal())
        assertFalse(settings.speech())
        assertEquals(5, context.getSharedPreferences("settings", 0).getLong("ziel_geaendert", 0))
        assertTrue(context.getSharedPreferences("einstellungen", 0).all.isEmpty())
        settings.saveGoal("Halbmarathon")
        FileMigration.run(context)
        assertEquals("Halbmarathon", Settings(context).goal())
    }
}
