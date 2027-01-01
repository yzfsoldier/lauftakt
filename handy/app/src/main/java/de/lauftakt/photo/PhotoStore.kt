package de.lauftakt.photo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max

/** Bewahrt die Bilder zu den Läufen in einem Ordner neben ihnen auf. Blockiert. */
object PhotoStore {
    /** Bilder nach Kennung des Laufs, Stand nach dem letzten [load]. */
    @Volatile var photos: Map<Long, List<Photo>> = emptyMap()
        private set

    /** Beschreibungen, ebenso; Bilder ohne fehlen. */
    @Volatile var captions: Map<Photo, String> = emptyMap()
        private set

    private var open: Pair<File, PhotoFolder>? = null

    /** Immer derselbe, damit Abgleich und Oberfläche nicht aneinander vorbei schreiben. */
    @Synchronized
    fun folder(directory: File): PhotoFolder = open?.takeIf { it.first == directory }?.second ?: PhotoFolder(File(directory, "photos")).also { open = directory to it }

    fun load(directory: File) {
        photos = folder(directory).all().groupBy { it.run }
        captions = folder(directory).captions().mapValues { it.value.value }.filterValues { it.isNotEmpty() }
    }

    /** Verkleinert und neu gespeichert: Angaben wie der Aufnahmeort bleiben in der Galerie. Null, wenn unlesbar. */
    fun prepare(context: Context, picture: Uri): ByteArray? = try {
        val source = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, picture)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = Photo.MAX_SIDE.toFloat() / max(info.size.width, info.size.height)
            if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        }
        // Durchsichtige Stellen würden im JPEG schwarz.
        val target = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        Canvas(target).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, 0f, 0f, null)
        }
        ByteArrayOutputStream().also { target.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        null
    }

    /** Wie unten, aus dem Speicher. */
    fun bitmap(jpeg: ByteArray, side: Int): Bitmap? = shrunk(side) { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, it) }

    private fun shrunk(side: Int, decode: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= side) sample *= 2
        return decode(BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** Auf ungefähr [side] Pixel verkleinert, das spart bei Vorschaubildern viel Speicher. */
    fun bitmap(directory: File, photo: Photo, side: Int): Bitmap? {
        val path = folder(directory).file(photo).path
        return shrunk(side) { BitmapFactory.decodeFile(path, it) }
    }
}
