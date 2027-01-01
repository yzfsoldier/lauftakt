package de.lauftakt

import de.lauftakt.history.NameStore
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import de.lauftakt.shoes.ShoeStore
import de.lauftakt.shoes.Shoe
import de.lauftakt.history.RunRepository
import de.lauftakt.rating.Feeling
import de.lauftakt.rating.RatingStore
import de.lauftakt.rating.RunRating
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RunRepositoryTest {
    /** Steht für Androids Download-Verzeichnis: id und Name. */
    class Downloads : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) =
            MatrixCursor(p!!).apply { files.forEach { (id, name) -> addRow(arrayOf(id, name)) } }
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    }

    @get:Rule val folder = TemporaryFolder()
    private val resolver get() = RuntimeEnvironment.getApplication().contentResolver
    private val directory get() = File(folder.root, "runs")

    @Before fun setUp() {
        files.clear()
        Robolectric.setupContentProvider(Downloads::class.java, "media")
    }

    private fun repository() = RunRepository(resolver, directory)

    private fun content(uri: Uri, bytes: ByteArray?) = shadowOf(resolver).registerInputStreamSupplier(uri) {
        bytes?.inputStream() ?: throw IllegalStateException("weg")
    }

    private fun download(id: Long, name: String, text: String?) {
        files[id] = name
        content(ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id), text?.toByteArray())
    }

    private fun picked(name: String, bytes: ByteArray): Uri =
        Uri.parse("content://dokumente/$name").also { content(it, bytes) }

    @Test fun oldDownloadsAreAdoptedAndSurviveCleanup() {
        download(1, "lauftakt_a.csv", RunSamples.file(900, 1000))
        download(2, "lauftakt_b.csv", RunSamples.file(800, 2000))
        download(3, "lauftakt_c.csv", null)
        assertEquals(listOf(2000L, 1000L), repository().load(null).map { it.id })
        files.clear()
        assertEquals(listOf(2000L, 1000L), repository().load(null).map { it.id })
    }

    @Test fun currentRecordingIsHidden() {
        directory.mkdirs()
        File(directory, "lauftakt_jetzt.csv").writeText(RunSamples.file(900, 1000))
        assertTrue(repository().load("lauftakt_jetzt.csv").isEmpty())
        assertEquals(1, repository().load(null).size)
    }

    @Test fun importSkipsKnownAndForeignFiles() {
        download(1, "lauftakt_a.csv", RunSamples.file(900, 1000))
        val repository = repository()
        val uris = listOf(
            picked("a (1).csv", RunSamples.file(900, 1000).toByteArray()),
            picked("neu.csv", RunSamples.file(700, 5000).toByteArray()),
            picked("foto.jpg", "kein Lauf".toByteArray()),
        )
        assertEquals(RunRepository.ImportResult(1, 1, 1), repository.import(uris, null))
        assertEquals(RunRepository.ImportResult(0, 2, 1), repository.import(uris, null))
        assertEquals(listOf(5000L, 1000L), repository().load(null).map { it.id })
        assertTrue(directory.list()!!.none { it.endsWith(".tmp") })
    }

    @Test fun backupRestoresAllRunsAfterReinstall() {
        download(1, "lauftakt_a.csv", RunSamples.file(900, 1000))
        download(2, "lauftakt_b.csv", RunSamples.file(800, 2000))
        val before = repository().load(null)
        val target = Uri.parse("content://dokumente/backup.zip")
        val zip = ByteArrayOutputStream()
        shadowOf(resolver).registerOutputStream(target, zip)
        assertEquals(2, repository().exportAll(target, null))

        files.clear()
        directory.deleteRecursively()
        val backup = picked("backup2.zip", zip.toByteArray())
        assertEquals(RunRepository.ImportResult(2, 0, 0), repository().import(listOf(backup), null))
        assertEquals(before, repository().load(null))
    }

    @Test fun backupContainsShoes() {
        download(1, "lauftakt_a.csv", RunSamples.file(900, 1000))
        repository().load(null)
        ShoeStore.change(directory) { box, now -> box.save(Shoe("s", "Pegasus", "43", 5000), true, now) }
        val before = ShoeStore.read(directory).entries
        val target = Uri.parse("content://dokumente/backup.zip")
        val zip = ByteArrayOutputStream()
        shadowOf(resolver).registerOutputStream(target, zip)
        assertEquals(1, repository().exportAll(target, null))
        files.clear()
        directory.deleteRecursively()
        assertEquals(RunRepository.ImportResult(1, 0, 0), repository().import(listOf(picked("backup2.zip", zip.toByteArray())), null))
        assertEquals(before, ShoeStore.read(directory).entries)
    }

    @Test fun backupContainsRatings() {
        download(1, "lauftakt_a.csv", RunSamples.file(900, 1000))
        val before = repository().load(null)
        val rating = RunRating(8, Feeling.BAD, "Müde\nund \"Seitenstechen\"")
        RatingStore.save(directory, 1000, rating)
        NameStore.rename(directory, 1000, "Erster „Halber“")
        val jpeg = byteArrayOf(-1, 0xd8.toByte(), 7, -1, 0xd9.toByte())
        val photo = de.lauftakt.photo.PhotoStore.folder(directory).add(1000, jpeg, 5)
        de.lauftakt.photo.PhotoStore.folder(directory).describe(photo, "Siegerfoto", 6)
        val target = Uri.parse("content://dokumente/backup.zip")
        val zip = ByteArrayOutputStream()
        shadowOf(resolver).registerOutputStream(target, zip)
        assertEquals("Bewertungen zählen nicht als Läufe", 1, repository().exportAll(target, null))

        files.clear()
        directory.deleteRecursively()
        val backup = picked("backup2.zip", zip.toByteArray())
        assertEquals(RunRepository.ImportResult(1, 0, 0), repository().import(listOf(backup), null))
        assertEquals(before, repository().load(null))
        RatingStore.load(directory)
        assertEquals(mapOf(1000L to rating), RatingStore.ratings)
        NameStore.load(directory)
        assertEquals(mapOf(1000L to "Erster „Halber“"), NameStore.names)
        assertEquals(listOf(photo), de.lauftakt.photo.PhotoStore.folder(directory).all())
        assertEquals("Siegerfoto", de.lauftakt.photo.PhotoStore.folder(directory).captions()[photo]?.value)

        // Eine neuere Bewertung in der App bleibt beim erneuten Import erhalten.
        RatingStore.save(directory, 1000, RunRating(effort = 3))
        assertEquals(RunRepository.ImportResult(0, 1, 0), repository().import(listOf(backup), null))
        RatingStore.load(directory)
        assertEquals(RunRating(effort = 3), RatingStore.ratings[1000])
        RatingStore.delete(directory, 1000)
    }

    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        java.util.zip.ZipOutputStream(out).use { zip ->
            for ((name, bytes) in files) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(bytes)
            }
        }
    }.toByteArray()

    @Test fun fileFromWatchCompletesRecording() {
        directory.mkdirs()
        val csv = de.lauftakt.history.GarminRun.read(FitSamples.fit()).toCsv().trim().lines()
        File(directory, "lauftakt_a.csv").writeText(csv.filterIndexed { i, _ -> i < 100 || i > 160 }.joinToString("\n", postfix = "\n"))
        val repository = repository()
        val before = repository.load(null).single()
        assertEquals(RunRepository.ImportResult(0, 0, 0, 1), repository.importFit(FitSamples.fit(form = true), null))
        val after = repository.load(null).single()
        assertEquals(before.id to before.distanceM, after.id to after.distanceM)
        assertEquals(272, after.contactMs!!)
        assertEquals(RunRepository.ImportResult(0, 1, 0), repository.importFit(FitSamples.fit(form = true), null))
    }

    @Test fun onlyNewFilesAndKnownRunsAreFetched() {
        directory.mkdirs()
        File(directory, "lauftakt_a.csv").writeText(RunSamples.file(900, 2_000_000_000_000))
        val runs = repository().load(null)
        fun file(seconds: Long) = de.lauftakt.watch.WatchFile(seconds, 1)
        val known = file(2_000_000_100)
        val old = file(1_900_000_000)
        val new = file(2_100_000_000)
        val done = file(2_100_000_500)
        assertEquals(listOf(known, new), WatchFetcher.choose(listOf(new, done, old, known), setOf(done.key), runs, 2_050_000_000))
    }

    @Test fun garminZipIsImportedOnce() {
        val fit = FitSamples.fit()
        val uris = listOf(picked("1.zip", zip("1_ACTIVITY.fit" to fit)), picked("rad.fit", FitSamples.fit(sport = 2)),
            picked("kaputt.fit", fit.copyOf(fit.size - 40)))
        assertEquals(RunRepository.ImportResult(1, 0, 1, 0, 1), repository().import(uris, null))
        assertEquals(RunRepository.ImportResult(0, 1, 1, 0, 1), repository().import(uris, null))
        assertEquals(listOf(FitSamples.START_MS), repository().load(null).map { it.id })
        assertTrue(directory.list()!!.none { it.endsWith(".tmp") })
    }

    @Test fun garminCompletesOwnRecording() {
        // Die App beginnt 3 s später als die Uhr und kennt weder Puls noch GPS.
        val own = (sequenceOf(RunSamples.HEADER) + RunSamples.run(1791, FitSamples.START_MS + 3000) { 3.0 })
            .joinToString("\n") { it.split(",").take(17).joinToString(",") }
        download(1, "lauftakt_a.csv", own)
        val repository = repository()
        val before = repository.load(null).single()
        assertEquals(null, before.points.first().latitude)
        RatingStore.save(directory, before.id, RunRating(5))
        val uri = picked("1.fit", FitSamples.fit())
        assertEquals(RunRepository.ImportResult(0, 0, 0, 1), repository.import(listOf(uri), null))
        val after = repository().load(null).single()
        assertEquals(before.id, after.id)
        assertEquals(before.distanceM, after.distanceM)
        assertEquals(before.durationMs, after.durationMs)
        assertEquals(before.targetPaceSeconds, after.targetPaceSeconds)
        assertEquals(before.onTarget, after.onTarget)
        assertEquals(150, after.heartRate)
        assertEquals(12, after.ascentM)
        assertEquals(52.5, after.points.first().latitude!!, 0.001)
        assertTrue(RatingStore.file(directory, after.id).exists())
        assertEquals(RunRepository.ImportResult(0, 1, 0), repository().import(listOf(uri), null))
        RatingStore.delete(directory, before.id)
    }

    @Test fun singleExportIsUnchangedCsv() {
        val text = RunSamples.file(900, 1000)
        download(1, "lauftakt_a.csv", text)
        val repository = repository()
        repository.load(null)
        val target = Uri.parse("content://dokumente/lauf.csv")
        val out = ByteArrayOutputStream()
        shadowOf(resolver).registerOutputStream(target, out)
        repository.export(1000, target, null)
        assertEquals(text, out.toString())
    }

    @Test fun deletedRunDoesNotReturnFromDownloads() {
        download(1, "lauftakt_a.csv", RunSamples.file(900, 1000))
        download(2, "lauftakt_b.csv", RunSamples.file(800, 2000))
        val repository = repository()
        repository.load(null)
        repository.delete(1000, null)
        assertEquals("Dateien des Nutzers bleiben", 2, files.size)
        assertEquals(listOf(2000L), repository.load(null).map { it.id })
        assertEquals(listOf(2000L), repository().load(null).map { it.id })
    }

    private companion object {
        val files = java.util.concurrent.ConcurrentSkipListMap<Long, String>()
    }
}
