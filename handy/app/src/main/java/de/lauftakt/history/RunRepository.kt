package de.lauftakt.history

import de.lauftakt.tr
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import de.lauftakt.photo.Photo
import de.lauftakt.photo.PhotoFolder
import de.lauftakt.photo.PhotoStore
import de.lauftakt.place.RunName
import de.lauftakt.shoes.ShoeStore
import de.lauftakt.sync.SharedSetting
import de.lauftakt.shoes.ShoeBox
import de.lauftakt.rating.RatingStore
import de.lauftakt.rating.RunRating
import de.lauftakt.sync.Syncer
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.stream.Collectors
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Speichert die Läufe als CSV-Dateien im privaten Speicher der App. Nach außen gelangen sie
 * nur, wenn der Nutzer sie exportiert.
 *
 * Alle Methoden lesen oder schreiben Dateien und gehören nicht auf den Main-Thread.
 */
class RunRepository(private val resolver: ContentResolver, private val directory: File) {
    data class ImportResult(
        val added: Int, val known: Int, val unreadable: Int,
        /** Vorhandene Läufe, denen eine Garmin-Datei fehlende Werte geliefert hat. */
        val completed: Int = 0,
        /** Andere Sportarten */
        val otherSports: Int = 0,
    )

    private class Cached(val size: Long, val record: RunRecord?, file: File) {
        val hash by lazy { Syncer.sha256(file.readBytes()) }
    }

    private val cache = mutableMapOf<String, Cached>()

    /** Neueste zuerst. [recording] ist die Datei, in die gerade geschrieben wird. */
    @Synchronized
    fun load(recording: String?): List<RunRecord> {
        adoptDownloads()
        return stored(recording).map { it.second }.sortedByDescending { it.startedAtMs }
    }

    /**
     * Liest CSV-Dateien, ZIP-Backups und Garmins FIT-Dateien, auch im ZIP. Vorhandene Läufe
     * erkennt sie am Startzeitpunkt, bei Garmin am überlappenden Zeitraum.
     */
    @Synchronized
    fun import(uris: List<Uri>, recording: String?): ImportResult {
        val tally = Tally(recording)
        for (uri in uris) {
            try {
                BufferedInputStream(open(uri)).use { input ->
                    if (!isZip(input)) tally.add(input)
                    else ZipInputStream(input).let { zip ->
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            val rated = RunRating.runId(entry.name)
                            val photo = Photo.parse(entry.name)
                            if (photo != null) tally.addPhoto(zip, photo)
                            else if (entry.name == Photo.CAPTIONS) addSettings(zip) { PhotoStore.folder(directory).mergeCaptions(it) }
                            else if (entry.name == ShoeBox.FILE) addSettings(zip) { ShoeStore.merge(directory, it) }
                            else if (entry.name == RunName.FILE) addSettings(zip) { NameStore.merge(directory, it) }
                            else if (rated != null) addRating(zip, rated)
                            else if (!entry.isDirectory) tally.add(zip)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Import fehlgeschlagen", e)
                tally.unreadable++
            }
        }
        return tally.result()
    }

    /** Übernimmt eine FIT-Datei, die direkt von der Uhr kommt. */
    @Synchronized
    fun importFit(bytes: ByteArray, recording: String?): ImportResult =
        Tally(recording).apply { add(bytes.inputStream()) }.result()

    /** Nimmt Dateien einzeln auf und zählt, was daraus wurde. */
    private inner class Tally(private val recording: String?) {
        private val ids = load(recording).mapTo(mutableSetOf()) { it.id }
        private var added = 0
        private var known = 0
        private var completed = 0
        private var otherSports = 0
        var unreadable = 0

        fun result() = ImportResult(added, known, unreadable, completed, otherSports)

        /** Kommt in Datensicherungen nach seinem Lauf. */
        fun addPhoto(input: InputStream, photo: Photo) {
            val temp = File(directory, "import.tmp")
            try {
                copy(input, temp)
                val jpeg = temp.readBytes()
                if (!Photo.isJpeg(jpeg)) unreadable++ else if (photo.run in ids) PhotoStore.folder(directory).put(photo, jpeg)
            } finally {
                temp.delete()
            }
        }

        fun add(input: InputStream) {
            val temp = File(directory, "import.tmp")
            try {
                copy(input, temp)
                if (isFit(temp)) {
                    val run = try {
                        GarminRun.read(temp.readBytes())
                    } catch (e: GarminRun.NotARun) {
                        otherSports++
                        return
                    } catch (e: IOException) {
                        Log.w(TAG, "FIT-Datei nicht lesbar", e)
                        unreadable++
                        return
                    }
                    val same = stored(recording).firstOrNull { (_, record) -> run.isSame(record) }
                    if (same != null) {
                        if (complete(same.first, same.second, run, temp)) completed++ else known++
                        return
                    }
                    temp.writeText(run.toCsv())
                }
                val record = temp.useLines(block = RunParser::parse)
                when {
                    record == null -> unreadable++
                    !ids.add(record.id) -> known++
                    else -> {
                        moveInto(temp, "import_${record.id}.csv")
                        added++
                    }
                }
            } finally {
                temp.delete()
            }
        }
    }

    private fun complete(file: File, record: RunRecord, run: GarminRun, temp: File): Boolean {
        temp.writeText(run.completeSafely(file.readLines(), record) ?: return false)
        moveInto(temp, file.name)
        return true
    }

    /** Eine schon vorhandene Bewertung in der App hat Vorrang vor der aus dem Backup. */
    private fun addRating(input: InputStream, runId: Long) {
        if (RatingStore.file(directory, runId).exists()) return
        val temp = File(directory, "import.tmp")
        try {
            copy(input, temp)
            RunRating.fromJson(temp.readText())?.let { RatingStore.save(directory, runId, it) }
        } finally {
            temp.delete()
        }
    }

    private fun addSettings(input: InputStream, merge: (Map<String, SharedSetting>) -> Unit) {
        val temp = File(directory, "import.tmp")
        try {
            copy(input, temp)
            SharedSetting.parse(temp.readText())?.let(merge)
        } finally {
            temp.delete()
        }
    }

    /** Schreibt einen Lauf als CSV in die vom Nutzer gewählte Datei. */
    @Synchronized
    fun export(id: Long, target: Uri, recording: String?) {
        val file = stored(recording).firstOrNull { it.second.id == id }?.first ?: throw IOException(tr("Lauf fehlt", "Run is missing"))
        create(target).use { output -> file.inputStream().use { it.copyTo(output) } }
    }

    /** Schreibt alle Läufe samt Bewertungen in ein ZIP, das [import] wieder lesen kann. Liefert ihre Anzahl. */
    @Synchronized
    fun exportAll(target: Uri, recording: String?): Int = exportAll(create(target), recording)

    @Synchronized
    fun exportAll(target: OutputStream, recording: String?): Int = ZipOutputStream(target).use { zip ->
        adoptDownloads()
        val runs = stored(recording)
        val photos = PhotoStore.folder(directory).all().groupBy { it.run }
        for ((file, record) in runs) {
            zip.putNextEntry(ZipEntry(exportName(record)))
            file.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            val rating = RatingStore.file(directory, record.id)
            if (rating.exists()) {
                zip.putNextEntry(ZipEntry(rating.name))
                rating.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            for (photo in photos[record.id].orEmpty()) {
                zip.putNextEntry(ZipEntry(photo.fileName))
                PhotoStore.folder(directory).file(photo).inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        // Nach allen Bildern, denn beim Import zählen nur Beschreibungen vorhandener.
        val captions = PhotoStore.folder(directory).captions()
        if (captions.isNotEmpty()) {
            zip.putNextEntry(ZipEntry(Photo.CAPTIONS))
            zip.write(PhotoFolder.captionsJson(captions).toByteArray())
            zip.closeEntry()
        }
        val names = NameStore.read(directory)
        if (names.isNotEmpty()) {
            zip.putNextEntry(ZipEntry(RunName.FILE))
            zip.write(NameStore.toJson(names).toByteArray())
            zip.closeEntry()
        }
        val shoes = ShoeStore.read(directory)
        if (shoes.entries.isNotEmpty()) {
            zip.putNextEntry(ZipEntry(ShoeBox.FILE))
            zip.write(shoes.toJson().toByteArray())
            zip.closeEntry()
        }
        runs.size
    }

    /** Prüfsummen der CSV-Dateien nach Kennung des Laufs. */
    @Synchronized
    fun hashes(recording: String?): Map<Long, String> =
        stored(recording).asReversed().associate { (file, record) -> record.id to cache.getValue(file.name).hash }

    /** Die CSV-Datei eines Laufs; null, wenn es ihn nicht mehr gibt. */
    @Synchronized
    fun csv(id: Long, recording: String?): ByteArray? = stored(recording).firstOrNull { it.second.id == id }?.first?.readBytes()

    /**
     * Speichert eine Fassung vom Server. [expected] ist die Prüfsumme der hiesigen, die sie ersetzen darf, oder null,
     * wenn es hier keine gibt. False, wenn sich das inzwischen geändert hat.
     */
    @Synchronized
    fun put(id: Long, csv: ByteArray, expected: String?, recording: String?): Boolean {
        if (RunParser.parse(csv.decodeToString().lineSequence())?.id != id) throw IOException(tr("Der Server hat einen anderen Lauf geschickt", "The server sent a different run"))
        directory.mkdirs()
        val file = stored(recording).firstOrNull { it.second.id == id }?.first
        if (file?.let { cache.getValue(it.name).hash } != expected) return false
        val name = file?.name ?: "import_$id.csv"
        val temp = File(directory, "server.tmp")
        temp.writeBytes(csv)
        moveInto(temp, name)
        // Die Größe allein verrät die Änderung nicht immer.
        cache -= name
        return true
    }

    @Synchronized
    fun delete(id: Long, recording: String?) {
        stored(recording).filter { it.second.id == id }.forEach { it.first.delete() }
    }

    private fun stored(recording: String?): List<Pair<File, RunRecord>> {
        val files = directory.listFiles { f -> f.name.endsWith(".csv") && f.name != recording }.orEmpty()
        // Nach dem App-Start sind alle Dateien neu; parallel bleibt das auch bei vielen Läufen flott.
        val fresh = files.filter { cache[it.name]?.size != it.length() }.parallelStream()
            .map { it.name to read(it) }.collect(Collectors.toList())
        for ((name, entry) in fresh) if (entry != null) cache[name] = entry
        return files.mapNotNull { file -> cache[file.name]?.record?.let { file to it } }
    }

    private fun read(file: File): Cached? = try {
        val size = file.length()
        Cached(size, file.useLines(block = RunParser::parse), file)
    } catch (e: IOException) {
        Log.w(TAG, "${file.name} nicht lesbar", e)
        null
    }

    /**
     * App 0.9 und älter speicherten unter Download/Lauftakt. Jede dieser Dateien wird einmal
     * übernommen; die Liste verhindert, dass ein gelöschter Lauf von dort zurückkommt.
     */
    private fun adoptDownloads() {
        directory.mkdirs()
        val list = File(directory, "adopted.txt")
        val done = if (list.exists()) list.readLines().toSet() else emptySet()
        for ((uri, name) in downloads()) {
            if (name in done) continue
            val temp = File(directory, "download.tmp")
            try {
                open(uri).use { copy(it, temp) }
                moveInto(temp, name)
                list.appendText("$name\n")
            } catch (e: Exception) {
                Log.w(TAG, "$name nicht übernommen", e)
            } finally {
                temp.delete()
            }
        }
    }

    /** Android zeigt der App hier nur Dateien, die sie selbst angelegt hat. */
    private fun downloads(): List<Pair<Uri, String>> {
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val found = mutableListOf<Pair<Uri, String>>()
        resolver.query(
            collection, arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME),
            "${MediaStore.Downloads.RELATIVE_PATH} = ? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE ?",
            arrayOf("${Environment.DIRECTORY_DOWNLOADS}/Lauftakt/", "lauftakt%.csv"), null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                found += ContentUris.withAppendedId(collection, cursor.getLong(0)) to File(cursor.getString(1)).name
            }
        }
        return found
    }

    private fun open(uri: Uri) = resolver.openInputStream(uri) ?: throw IOException(tr("Datei nicht lesbar", "File cannot be read"))

    private fun create(uri: Uri) = resolver.openOutputStream(uri, "wt") ?: throw IOException(tr("Datei nicht beschreibbar", "File cannot be written"))

    private fun isFit(file: File) = file.inputStream().use { input ->
        val start = ByteArray(12)
        var n = 0
        while (n < start.size) n += input.read(start, n, start.size - n).takeIf { it > 0 } ?: break
        n == start.size && FitFile.isFit(start)
    }

    private fun isZip(input: InputStream): Boolean {
        input.mark(2)
        val zip = input.read() == 'P'.code && input.read() == 'K'.code
        input.reset()
        return zip
    }

    /** Schließt [input] nicht, weil im ZIP noch weitere Läufe folgen können. */
    private fun copy(input: InputStream, target: File) {
        target.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > MAX_BYTES) throw IOException(tr("Datei zu groß", "File too large"))
                output.write(buffer, 0, n)
            }
        }
    }

    private fun moveInto(temp: File, name: String) {
        if (!temp.renameTo(File(directory, name))) throw IOException(tr("$name konnte nicht gespeichert werden", "$name could not be saved"))
    }

    companion object {
        private const val TAG = "Lauftakt"
        /** Ein Lauf von einer Stunde belegt rund 0,3 MB. */
        private const val MAX_BYTES = 20_000_000L
        private val NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

        @JvmStatic
        fun directory(context: Context) = File(context.filesDir, "runs")

        /** Nur Tests setzen das zurück, weil dort jeder ein eigenes Verzeichnis hat. */
        @Volatile internal var shared: RunRepository? = null

        /** Gemeinsam für Oberfläche und Abruf im Hintergrund, damit sie sich nicht in die Quere kommen. */
        fun shared(context: Context): RunRepository = shared ?: synchronized(this) {
            shared ?: RunRepository(context.applicationContext.contentResolver, directory(context)).also { shared = it }
        }

        fun exportName(run: RunRecord): String =
            "lauftakt_${Instant.ofEpochMilli(run.startedAtMs).atZone(ZoneId.systemDefault()).format(NAME)}.csv"
    }
}
