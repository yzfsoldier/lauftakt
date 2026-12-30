package de.lauftakt.test.history

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import de.lauftakt.test.rating.RatingStore
import de.lauftakt.test.rating.RunRating
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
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

    private class Cached(val size: Long, val record: RunRecord?)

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
                            val rated = RatingStore.runId(entry.name)
                            if (rated != null) addRating(zip, rated)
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
                    val same = stored(recording).firstOrNull { (_, record) -> sameRun(run, record) }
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

    /** Uhr und Handy starten nie auf die Sekunde gleich, deshalb zählt der gemeinsame Zeitraum. */
    private fun sameRun(run: GarminRun, record: RunRecord): Boolean {
        val end = record.startedAtMs + record.durationMs + record.pausedMs
        val shared = minOf(end, run.endMs) - maxOf(record.startedAtMs, run.startMs)
        return shared > minOf(end - record.startedAtMs, run.endMs - run.startMs) / 2
    }

    /** Ersetzt die Aufzeichnung nur, wenn es derselbe Lauf bleibt und höchstens das fehlende Ende dazukommt. */
    private fun complete(file: File, record: RunRecord, run: GarminRun, temp: File): Boolean {
        temp.writeText(run.complete(file.readLines()) ?: return false)
        val new = temp.useLines(block = RunParser::parse)
        fun plausible(new: Long, old: Long, garmin: Long) = new in old..maxOf(old, garmin + garmin / 50)
        if (new == null || new.id != record.id ||
            !plausible(new.distanceM.toLong(), record.distanceM.toLong(), run.distanceM.toLong()) ||
            !plausible(new.durationMs, record.durationMs, run.durationMs)
        ) {
            throw IOException("Ergänzen würde ${file.name} verändern")
        }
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

    /** Schreibt einen Lauf als CSV in die vom Nutzer gewählte Datei. */
    @Synchronized
    fun export(id: Long, target: Uri, recording: String?) {
        val file = stored(recording).firstOrNull { it.second.id == id }?.first ?: throw IOException("Lauf fehlt")
        create(target).use { output -> file.inputStream().use { it.copyTo(output) } }
    }

    /** Schreibt alle Läufe samt Bewertungen in ein ZIP, das [import] wieder lesen kann. Liefert ihre Anzahl. */
    @Synchronized
    fun exportAll(target: Uri, recording: String?): Int {
        adoptDownloads()
        val runs = stored(recording)
        ZipOutputStream(create(target)).use { zip ->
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
            }
        }
        return runs.size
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
        Cached(size, file.useLines(block = RunParser::parse))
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
        val list = File(directory, "uebernommen.txt")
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

    private fun open(uri: Uri) = resolver.openInputStream(uri) ?: throw IOException("Datei nicht lesbar")

    private fun create(uri: Uri) = resolver.openOutputStream(uri, "wt") ?: throw IOException("Datei nicht beschreibbar")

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
                if (total > MAX_BYTES) throw IOException("Datei zu groß")
                output.write(buffer, 0, n)
            }
        }
    }

    private fun moveInto(temp: File, name: String) {
        if (!temp.renameTo(File(directory, name))) throw IOException("$name konnte nicht gespeichert werden")
    }

    companion object {
        private const val TAG = "Lauftakt"
        /** Ein Lauf von einer Stunde belegt rund 0,3 MB. */
        private const val MAX_BYTES = 20_000_000L
        private val NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

        @JvmStatic
        fun directory(context: Context) = File(context.filesDir, "laeufe")

        @Volatile private var shared: RunRepository? = null

        /** Gemeinsam für Oberfläche und Abruf im Hintergrund, damit sie sich nicht in die Quere kommen. */
        fun shared(context: Context): RunRepository = shared ?: synchronized(this) {
            shared ?: RunRepository(context.applicationContext.contentResolver, directory(context)).also { shared = it }
        }

        fun exportName(run: RunRecord): String =
            "lauftakt_${Instant.ofEpochMilli(run.startedAtMs).atZone(ZoneId.systemDefault()).format(NAME)}.csv"
    }
}
