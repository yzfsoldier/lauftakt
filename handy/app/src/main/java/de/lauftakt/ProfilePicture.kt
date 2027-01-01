package de.lauftakt

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.min

/** Bereitet das Profilbild zum Hochladen vor und hält das vom Server auf dem Handy. Blockiert. */
internal object ProfilePicture {
    /** Wie Pictures.SIZE im Server. */
    private const val SIZE = 512

    /** Quadratisch aus der Mitte und neu gespeichert: Angaben wie der Aufnahmeort verlassen das Handy nicht. Null, wenn unlesbar. */
    fun prepare(context: Context, picture: Uri): ByteArray? = try {
        val source = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, picture)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            // Große Fotos gleich kleiner laden, das spart viel Speicher.
            val scale = SIZE.toFloat() / min(info.size.width, info.size.height)
            if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(SIZE), (info.size.height * scale).toInt().coerceAtLeast(SIZE))
        }
        val side = min(source.width, source.height)
        val left = (source.width - side) / 2
        val top = (source.height - side) / 2
        val target = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        Canvas(target).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, Rect(left, top, left + side, top + side), Rect(0, 0, SIZE, SIZE), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        ByteArrayOutputStream().also { target.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        null
    }

    fun load(context: Context, version: Long): Bitmap? = file(context, version).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    /** Ersetzt ältere Bilder. Null, wenn [image] unlesbar ist. */
    fun store(context: Context, version: Long, image: ByteArray): Bitmap? {
        val bitmap = BitmapFactory.decodeByteArray(image, 0, image.size) ?: return null
        clear(context)
        folder(context).mkdirs()
        file(context, version).writeBytes(image)
        return bitmap
    }

    fun clear(context: Context) {
        folder(context).deleteRecursively()
    }

    private fun folder(context: Context) = File(context.filesDir, "profile")
    private fun file(context: Context, version: Long) = File(folder(context), "$version.jpg")
}
