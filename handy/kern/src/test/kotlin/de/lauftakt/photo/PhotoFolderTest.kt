package de.lauftakt.photo

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class PhotoFolderTest {
    @get:Rule val temp = TemporaryFolder()
    private val folder by lazy { PhotoFolder(temp.root.resolve("photos")) }
    private fun jpeg(content: Int) = byteArrayOf(-1, 0xd8.toByte(), content.toByte(), -1, 0xd9.toByte())

    @Test fun picturesKeepTheirOrderAndAppearOnce() {
        assertEquals(emptyList<Photo>(), folder.all())
        val first = folder.add(1000, jpeg(1), 50)
        val second = folder.add(1000, jpeg(2), 50)
        assertEquals("dasselbe noch einmal", first, folder.add(1000, jpeg(1), 99))
        folder.add(10, jpeg(1), 60)
        assertEquals(listOf(first, second), folder.of(1000))
        assertArrayEquals(jpeg(2), folder.read(second))
        assertEquals(first, Photo.parse(first.fileName))
        for (i in 3..Photo.MAX_PER_RUN) folder.add(1000, jpeg(i), 50)
        assertThrows(IOException::class.java) { folder.add(1000, jpeg(99), 50) }
    }

    @Test fun deletedPicturesStayDeleted() {
        val photo = folder.add(1000, jpeg(1), 50)
        assertTrue(folder.delete(photo))
        assertFalse(folder.delete(photo))
        assertEquals(setOf(photo), folder.deleted())
        assertFalse(folder.put(photo, jpeg(1)))
        assertNull(folder.read(photo))
        // Mit dem Lauf verschwinden auch die Löschmarken, ein zurückgeholter bekommt seine Bilder wieder.
        folder.forget(1000)
        assertTrue(folder.put(photo, jpeg(1)))
        folder.move(1000, 2000)
        assertEquals(listOf(photo.copy(run = 2000)), folder.all())
    }

    @Test fun namesCannotLeaveTheFolder() {
        for (bad in listOf("../../etc/passwd", "1-0123456789abcdef/..", "", "1-0123456789ABCDEF", "1-0123456789abcde")) assertNull(bad, Photo.of(1, bad))
        assertNull(Photo.parse("photo_1_1-0123456789abcdef.deleted"))
        assertFalse(Photo.isJpeg("<svg/>".toByteArray()))
        assertFalse("abgebrochen", Photo.isJpeg(jpeg(1).copyOf(4)))
    }
}
