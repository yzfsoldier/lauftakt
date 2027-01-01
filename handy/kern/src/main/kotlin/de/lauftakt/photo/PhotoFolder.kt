package de.lauftakt.photo

import de.lauftakt.sync.SharedSetting
import de.lauftakt.tr
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Ein Bild zum Lauf [run]. [id] besteht aus Zeitpunkt des Hinzufügens und Prüfsumme, so ist sie auf allen Geräten gleich. */
data class Photo(val run: Long, val id: String) {
    /** Auch in Datensicherungen. */
    val fileName get() = "photo_${run}_$id.jpg"

    companion object {
        /** Längste Seite in Pixeln; Web und App verkleinern vorher. */
        const val MAX_SIDE = 2048
        const val MAX_BYTES = 6 * 1024 * 1024
        const val MAX_PER_RUN = 20
        const val MAX_CAPTION = 200
        /** Beschreibungen nach Dateinamen des Bilds, im Ordner und in Datensicherungen. */
        const val CAPTIONS = "captions.json"
        private val FILE = Regex("""photo_(\d{1,15})_(\d{1,15}-[0-9a-f]{16})\.(jpg|deleted)""")

        fun of(run: Long, id: String): Photo? = parse("photo_${run}_$id.jpg")
        fun parse(fileName: String): Photo? = FILE.matchEntire(fileName)?.takeIf { it.groupValues[3] == "jpg" }?.let { Photo(it.groupValues[1].toLong(), it.groupValues[2]) }

        /** Vollständiges JPEG, nicht nur nach dem Namen. */
        fun isJpeg(bytes: ByteArray) = bytes.size in 4..MAX_BYTES && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() &&
            bytes[bytes.size - 2] == 0xff.toByte() && bytes[bytes.size - 1] == 0xd9.toByte()

        /** Beschreibung in einer Zeile; null, wenn sie zu lang ist. */
        fun cleanCaption(text: String): String? = text.replace(Regex("[\\s\\p{Cc}]+"), " ").trim().takeIf { it.length <= MAX_CAPTION }
        fun longCaption() = tr("Die Beschreibung darf höchstens $MAX_CAPTION Zeichen haben.", "The description can have at most $MAX_CAPTION characters.")
        fun tooMany() = tr("Zu einem Lauf passen höchstens $MAX_PER_RUN Bilder.", "A run can have at most $MAX_PER_RUN pictures.")
    }
}

/**
 * Bilder eines Nutzers als einzelne Dateien in [folder]. Von einem gelöschten bleibt eine leere Datei als Löschmarke,
 * damit es beim Abgleich nicht von der anderen Seite zurückkommt.
 */
class PhotoFolder(private val folder: File) {
    private fun names() = folder.list().orEmpty()

    /** Alle Bilder, je Lauf das älteste zuerst. */
    fun all(): List<Photo> = names().mapNotNull(Photo::parse).sortedWith(compareBy({ it.run }, { it.id.substringBefore('-').toLong() }, { it.id }))

    fun of(run: Long): List<Photo> = all().filter { it.run == run }

    fun deleted(): Set<Photo> = names().filter { it.endsWith(MARK) }.mapNotNullTo(mutableSetOf()) { Photo.parse(it.removeSuffix(MARK) + ".jpg") }

    /** Null, wenn es das Bild nicht gibt. */
    fun read(photo: Photo): ByteArray? = file(photo).takeIf(File::exists)?.readBytes()

    fun file(photo: Photo) = File(folder, photo.fileName)

    /** Nimmt ein neues Bild auf. Dasselbe Bild hat ein Lauf nur einmal. */
    @Synchronized
    @Throws(IOException::class)
    fun add(run: Long, jpeg: ByteArray, now: Long): Photo {
        val hash = MessageDigest.getInstance("SHA-256").digest(jpeg).joinToString("") { "%02x".format(it) }.take(16)
        val there = of(run)
        there.find { it.id.endsWith("-$hash") }?.let { return it }
        if (there.size >= Photo.MAX_PER_RUN) throw IOException(Photo.tooMany())
        // Mehrere auf einmal hinzugefügte sollen ihre Reihenfolge behalten.
        val at = maxOf(now, (there.lastOrNull()?.id?.substringBefore('-')?.toLong() ?: 0) + 1)
        return Photo(run, "$at-$hash").also { write(it, jpeg) }
    }

    /** Übernimmt ein Bild von der anderen Seite oder aus einer Datensicherung. False, wenn es schon da oder gelöscht ist. */
    @Synchronized
    @Throws(IOException::class)
    fun put(photo: Photo, jpeg: ByteArray): Boolean {
        if (file(photo).exists() || mark(photo).exists()) return false
        write(photo, jpeg)
        return true
    }

    /** False, wenn es das Bild nicht gab. Die Löschmarke entsteht trotzdem. */
    @Synchronized
    @Throws(IOException::class)
    fun delete(photo: Photo): Boolean {
        folder.mkdirs()
        mark(photo).createNewFile()
        return file(photo).delete().also { keepCaptions { it != photo } }
    }

    /** Entfernt alles zu einem gelöschten Lauf, auch die Löschmarken. */
    @Synchronized
    fun forget(run: Long) {
        names().filter { it.startsWith("photo_${run}_") }.forEach { File(folder, it).delete() }
        keepCaptions { it.run != run }
    }

    /** Der Lauf [from] heißt jetzt [to]. */
    @Synchronized
    fun move(from: Long, to: Long) {
        for (name in names()) if (name.startsWith("photo_${from}_")) File(folder, name).renameTo(File(folder, name.replaceFirst("_${from}_", "_${to}_")))
        if (captionFile.exists()) {
            val old = SharedSetting.parse(captionFile.readText()).orEmpty()
            write(captionFile, SharedSetting.toJson(old.mapKeys { (name, _) -> Photo.parse(name)?.let { if (it.run == from) it.copy(run = to).fileName else name } ?: name }).toByteArray())
        }
    }

    /** Beschreibungen vorhandener Bilder; auch wieder entfernte, dann leer. */
    @Synchronized
    fun captions(): Map<Photo, SharedSetting> = clean(captionFile.takeIf(File::exists)?.let { SharedSetting.parse(it.readText()) }.orEmpty())

    /** Eine leere Beschreibung entfernt die vorhandene. False, wenn es das Bild nicht gibt. */
    @Synchronized
    @Throws(IOException::class)
    fun describe(photo: Photo, text: String, now: Long): Boolean {
        val caption = Photo.cleanCaption(text) ?: throw IOException(Photo.longCaption())
        if (!file(photo).exists()) return false
        val old = captions()
        // Auch gegen einen Eintrag eines Geräts, dessen Uhr vorgeht, soll die Änderung gelten.
        saveCaptions(old + (photo to SharedSetting(caption, maxOf(now, (old[photo]?.at ?: 0) + 1))))
        return true
    }

    /** Übernimmt spätere Änderungen von der anderen Seite oder aus einer Datensicherung. False, wenn sich keine Beschreibung ändert. */
    @Synchronized
    @Throws(IOException::class)
    fun mergeCaptions(entries: Map<String, SharedSetting>): Boolean {
        val old = captions()
        val later = clean(entries).filter { (photo, it) -> it.at > (old[photo]?.at ?: 0) }
        if (later.isNotEmpty()) saveCaptions(old + later)
        return later.any { (photo, it) -> it.value != old[photo]?.value.orEmpty() }
    }

    private val captionFile get() = File(folder, Photo.CAPTIONS)

    private fun clean(entries: Map<String, SharedSetting>): Map<Photo, SharedSetting> = entries.mapNotNull { (name, it) ->
        val caption = Photo.cleanCaption(it.value)
        Photo.parse(name)?.takeIf { photo -> caption != null && file(photo).exists() }?.let { photo -> photo to it.copy(value = caption!!) }
    }.toMap()

    private fun keepCaptions(keep: (Photo) -> Boolean) {
        if (!captionFile.exists()) return
        // Ungefiltert gelesen, denn die Bilder selbst können schon weg sein.
        val old = SharedSetting.parse(captionFile.readText()).orEmpty()
        val kept = old.filterKeys { name -> Photo.parse(name)?.let(keep) == true }
        if (kept.size != old.size) write(captionFile, SharedSetting.toJson(kept).toByteArray())
    }

    private fun saveCaptions(captions: Map<Photo, SharedSetting>) = write(captionFile, captionsJson(captions).toByteArray())

    /** Erst vollständig schreiben, damit ein Abbruch keine halbe Datei hinterlässt. */
    private fun write(file: File, bytes: ByteArray) {
        folder.mkdirs()
        val temp = File(folder, "${file.name}.tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(file)) throw IOException(tr("Bild nicht gespeichert", "Picture not saved"))
    }

    private fun write(photo: Photo, jpeg: ByteArray) = write(file(photo), jpeg)

    private fun mark(photo: Photo) = File(folder, photo.fileName.removeSuffix(".jpg") + MARK)

    companion object {
        private const val MARK = ".deleted"
        fun captionsJson(captions: Map<Photo, SharedSetting>) = SharedSetting.toJson(captions.mapKeys { it.key.fileName })
    }
}
