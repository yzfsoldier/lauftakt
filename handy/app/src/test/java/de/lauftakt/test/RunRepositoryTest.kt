package de.lauftakt.test

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import de.lauftakt.test.history.RunRepository
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RunRepositoryTest {
    /** Steht für Androids Dateiverzeichnis: id, Name, Größe. */
    class Files : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) =
            MatrixCursor(p!!).apply { rows.forEach { addRow(it) } }
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    }

    @Test fun loadsRunsAndSkipsCurrentAndUnreadableFiles() {
        Robolectric.setupContentProvider(Files::class.java, "media")
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        fun put(id: Long, name: String, content: String?) {
            rows += arrayOf(id, name, content?.length ?: 5)
            val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
            shadowOf(resolver).registerInputStreamSupplier(uri) {
                content?.byteInputStream() ?: throw IllegalStateException("weg")
            }
        }
        val csv = (sequenceOf(RunParserTest.HEADER) + RunParserTest.run(900) { 3.0 }).joinToString("\n")
        rows.clear()
        put(1, "lauftakt_a.csv", csv)
        put(2, "lauftakt_b.csv", csv)
        put(3, "lauftakt_c.csv", null)
        val repository = RunRepository(resolver)
        assertEquals(listOf(1L), repository.load("lauftakt_b.csv").map { it.id })
        assertEquals(setOf(1L, 2L), repository.load(null).map { it.id }.toSet())
    }

    private companion object {
        val rows = mutableListOf<Array<Any>>()
    }
}
