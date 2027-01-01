package de.lauftakt.server

import de.lauftakt.tr
import de.lauftakt.history.FitFile
import de.lauftakt.history.GarminRun
import de.lauftakt.history.RouteLine
import de.lauftakt.history.RunParser
import de.lauftakt.history.RunRecord
import de.lauftakt.place.PlaceClient
import de.lauftakt.rating.RunRating
import de.lauftakt.report.RunReport
import de.lauftakt.sync.SharedSetting
import de.lauftakt.sync.Training
import de.lauftakt.weather.Daylight
import de.lauftakt.weather.Weather
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.Connection
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.concurrent.withLock
import de.lauftakt.photo.Photo
import de.lauftakt.photo.PhotoFolder
import de.lauftakt.place.RunName
import de.lauftakt.shoes.ShoeBox
import java.sql.ResultSet
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

/** Kennzahlen eines Laufs für Listen und Statistik, damit dafür nicht jede Datei gelesen werden muss. */
@Serializable
data class RunSummary(
    val startedAtMs: Long, val distanceM: Int, val durationMs: Long, val pausedMs: Long, val heartRate: Int?, val ascentM: Int?,
    val onTarget: Float?, val bestTimes: Map<Int, Int>, val hasRoute: Boolean,
    /** Gegend des Starts, siehe PlaceClient. */ val cell: String? = null, /** Bei Tageslicht gelaufen. */ val day: Boolean = true,
    /** Strecke für die Karten in Listen, siehe RouteLine; leer ohne. */ val route: String = "",
) {
    /** Ohne Verlauf und Kilometer; das genügt der Statistik und dem Erkennen desselben Laufs. */
    fun toRecord() = RunRecord(
        startedAtMs, distanceM, durationMs, cadence = null, heartRate = heartRate, maxHeartRate = null, ascentM = ascentM, descentM = null,
        calories = null, powerW = null, trainingEffect = null, targetPaceSeconds = null, onTarget = onTarget, tooFast = null,
        points = emptyList(), splits = emptyList(), stretches = emptyList(), firstHalfPace = 0, secondHalfPace = 0, pauses = 0,
        pausedMs = pausedMs, bestTimes = bestTimes,
    )

    companion object {
        /** Erhöhen, wenn sich Felder oder Auswertung ändern; [RunStore.refresh] rechnet dann beim Start alles neu. */
        const val VERSION = 4

        fun of(run: RunRecord) = RunSummary(
            run.startedAtMs, run.distanceM, run.durationMs, run.pausedMs, run.heartRate, run.ascentM, run.onTarget, run.bestTimes,
            run.points.count { it.latitude != null && it.longitude != null } > 1,
            PlaceClient.cell(run), Daylight.during(run), RouteLine.encode(RouteLine.of(run)),
        )
    }
}

class StoredRun(
    val summary: RunSummary, val rating: RunRating?, /** Stammt allein aus einer FIT-Datei, die App hat ihn nicht aufgezeichnet. */ val fromGarmin: Boolean,
    /** Im Papierkorb seit. */ val deletedAt: Long? = null, val ratingAt: Long? = null, val weather: Weather? = null,
    /** Eigener Name, leer ohne. */ val title: SharedSetting = SharedSetting("", 0),
)

@Serializable
data class ImportResult(
    val added: Int = 0, val completed: Int = 0, val known: Int = 0, val unreadable: Int = 0, val otherSports: Int = 0, val ratings: Int = 0,
    /** Liegen im Papierkorb und bleiben dort. */ val trashed: Int = 0,
)

/**
 * Läufe aller Nutzer. Das Original ist die CSV-Datei der App, je Nutzer in einem eigenen Ordner; die
 * Datenbank enthält nur, was sich daraus berechnen lässt, und die Bewertungen.
 */
class RunStore(internal val db: Database, private val directory: Path, private val clock: Clock = Clock.systemUTC()) {
    /** Je Nutzer ein Import zur Zeit, sonst könnten doppelte Läufe entstehen. */
    private val locks = ConcurrentHashMap<Long, ReentrantLock>()

    val shoes = ShoeStore(db, clock)

    /** Neueste zuerst. */
    fun list(userId: Long): List<StoredRun> = db.transaction { stored(userId) }.filter { it.deletedAt == null }

    /** Für den Feed: höchstens [count] Läufe, die vor [before] begannen, neueste zuerst. */
    fun latest(userId: Long, before: Long?, count: Int): List<StoredRun> = db.transaction {
        query(
            """SELECT $STORED FROM runs WHERE user_id = ? AND deleted_at IS NULL AND id < ifnull(?, ${Long.MAX_VALUE})
               AND json_extract(summary, '${'$'}.distanceM') >= $MIN_DISTANCE_M ORDER BY id DESC LIMIT ?""", userId, before, count, read = ::storedRun,
        )
    }

    /** Zuletzt Gelöschtes zuerst. */
    fun trash(userId: Long): List<StoredRun> = db.transaction { stored(userId) }.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }

    fun find(userId: Long, id: Long): StoredRun? = db.transaction { stored(userId, id) }.singleOrNull()?.takeIf { it.deletedAt == null }

    /** Null, wenn dieser Nutzer den Lauf nicht hat. */
    fun load(userId: Long, id: Long): Pair<RunRecord, RunRating?>? {
        val rating = db.transaction { query("SELECT rating FROM runs WHERE user_id = ? AND id = ? AND deleted_at IS NULL", userId, id) { listOf(it.getString(1)) }.singleOrNull() }
            ?: return null
        val record = RunParser.parse(readCsv(userId, id).lineSequence()) ?: throw IOException("Lauf $id ist nicht auswertbar")
        return record to rating.single()?.let(RunRating::fromJson)
    }

    /** Berechnet Kennzahlen neu, die eine ältere Version des Servers gespeichert hat. */
    fun refresh() {
        val old = db.transaction { query("SELECT user_id, id FROM runs WHERE summary_version <> ?", RunSummary.VERSION) { it.getLong(1) to it.getLong(2) } }
        if (old.isEmpty()) return
        log.info("Berechne {} Läufe neu", old.size)
        for ((userId, id) in old) {
            try {
                val csv = readCsv(userId, id)
                val record = RunParser.parse(csv.lineSequence()) ?: throw IOException("nicht auswertbar")
                db.transaction {
                    update(
                        "UPDATE runs SET summary = ?, summary_version = ?, csv_hash = ? WHERE user_id = ? AND id = ?",
                        json(record), RunSummary.VERSION, Accounts.digest(csv), userId, id,
                    )
                }
            } catch (e: IOException) {
                log.warn("Lauf {} von Nutzer {} nicht neu berechnet", id, userId, e)
            }
        }
    }

    class Reconciled(val added: Int, val dropped: Int)

    /** Gleicht nach dem Wiederherstellen die Datenbank an die Dateien an, denn die können neuer sein als die Kopie. */
    fun reconcile(): Reconciled {
        var added = 0
        var dropped = 0
        for (userId in db.transaction { query("SELECT id FROM users") { it.getLong(1) } }) locked(userId) {
            val known = db.transaction { query("SELECT id, csv_hash FROM runs WHERE user_id = ?", userId) { it.getLong(1) to it.getString(2) } }.toMap()
            val files = folder(userId).toFile().list().orEmpty().mapNotNull { CSV_FILE.matchEntire(it)?.groupValues?.get(1)?.toLongOrNull() }.toSet()
            for (id in files) try {
                val csv = readCsv(userId, id)
                val hash = Accounts.digest(csv)
                if (hash == known[id]) continue
                val record = RunParser.parse(csv.lineSequence())?.takeIf { it.id == id } ?: throw IOException("nicht auswertbar")
                val garmin = readFit(userId, id)?.let { GarminRun.read(it).toCsv() == csv } ?: false
                db.transaction { insert(userId, record, hash, garmin) }
                if (id !in known) added++
            } catch (e: IOException) {
                log.warn("Lauf {} von Nutzer {} nicht aus der Datei ergänzt", id, userId, e)
            }
            // Ohne Löschmarke, damit ein Handy, das den Lauf noch hat, ihn wieder hochlädt statt ihn zu löschen.
            for (id in known.keys - files) dropped += db.transaction { update("DELETE FROM runs WHERE user_id = ? AND id = ?", userId, id) }
        }
        return Reconciled(added, dropped)
    }

    /** Liest CSV-Dateien und Datensicherungen der App sowie FIT-Dateien von Garmin, auch im ZIP. */
    fun import(userId: Long, file: Path): ImportResult = importing(userId) {
        BufferedInputStream(Files.newInputStream(file)).use { input ->
            if (!isZip(input)) add(input) else addAll(ZipInputStream(input))
        }
    }

    /**
     * Nimmt eine einzelne Aufzeichnung der App auf, nach denselben Regeln wie [import]. Was gelöscht ist, bleibt es,
     * außer der Nutzer hat den Lauf auf dem Handy bewusst wieder eingelesen ([restore]).
     */
    fun upload(userId: Long, csv: InputStream, restore: Boolean = false): ImportResult {
        // Vor der Sperre lesen, damit eine langsame Verbindung nichts aufhält.
        val bytes = csv.readNBytes(MAX_BYTES + 1)
        return importing(userId, fromApp = true, restore) { add(bytes.inputStream()) }
    }

    private fun importing(userId: Long, fromApp: Boolean = false, restore: Boolean = false, block: Import.() -> Unit): ImportResult = locked(userId) {
        // Das Konto kann gelöscht worden sein, während der Import wartete.
        if (db.transaction { query("SELECT 1 FROM users WHERE id = ?", userId) {}.isEmpty() }) throw InvalidInput(tr("Dieses Konto gibt es nicht mehr.", "This account no longer exists."))
        Import(userId, fromApp, restore).apply(block).finish()
    }

    private fun <T> locked(userId: Long, block: () -> T): T = locks.computeIfAbsent(userId) { ReentrantLock() }.withLock(block)

    /** Die CSV-Datei; null, wenn dieser Nutzer den Lauf nicht hat. */
    fun csv(userId: Long, id: Long): ByteArray? = locked(userId) {
        val there = db.transaction { query("SELECT 1 FROM runs WHERE user_id = ? AND id = ? AND deleted_at IS NULL", userId, id) {}.isNotEmpty() }
        if (there) read(csvFile(userId, id)) else null
    }

    /** Schreibt alle Läufe samt Bewertungen in ein ZIP wie die Datensicherung der App. Beide Seiten können es importieren. */
    fun export(userId: Long, zone: ZoneId, output: OutputStream) {
        val missing = mutableListOf<String>()
        ZipOutputStream(output).use { zip ->
            fun add(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            val names = mutableSetOf<String>()
            val listed = mutableSetOf<Long>()
            for (run in list(userId)) {
                val id = run.summary.startedAtMs
                listed += id
                // Bei der Umstellung auf Winterzeit gibt es eine Stunde zweimal.
                val name = exportName(id, zone).let { if (names.add(it)) it else it.replace(".csv", "_$id.csv") }
                try {
                    add(name, csv(userId, id) ?: continue)
                } catch (e: NoSuchFileException) {
                    log.warn("Lauf {} von Nutzer {} fehlt beim Export", id, userId)
                    missing += name
                }
                run.rating?.let { add(RunRating.fileName(id), it.toJson().toByteArray()) }
                // Nach seinem Lauf, denn zu unbekannten Läufen nimmt der Import keine Bilder an.
                for (photo in photoFolder(userId).of(id)) photoFolder(userId).read(photo)?.let { add(photo.fileName, it) }
            }
            val captions = photoFolder(userId).captions().filterKeys { it.run in listed }
            if (captions.isNotEmpty()) add(Photo.CAPTIONS, PhotoFolder.captionsJson(captions).toByteArray())
            val titles = list(userId).filter { it.title.at > 0 }.associate { "${it.summary.startedAtMs}" to it.title }
            if (titles.isNotEmpty()) add(RunName.FILE, SharedSetting.toJson(titles).toByteArray())
            shoes.box(userId).takeIf { it.entries.isNotEmpty() }?.let { add(ShoeBox.FILE, it.toJson().toByteArray()) }
            // Eine unvollständige Sicherung soll auffallen.
            if (missing.isNotEmpty()) add("MISSING_RUNS.txt", missing.joinToString("\n", tr("Diese Aufzeichnungen fehlen auf dem Server:\n", "These recordings are missing on the server:\n")).toByteArray())
        }
    }

    /** Legt den Lauf in den Papierkorb. False, wenn dieser Nutzer ihn nicht hat. */
    fun delete(userId: Long, id: Long): Boolean = locked(userId) {
        db.transaction {
            // Ein geteilter Link soll nicht wieder gelten, nur weil der Lauf aus dem Papierkorb zurückkommt.
            update("DELETE FROM shares WHERE user_id = ? AND run_id = ?", userId, id)
            update("UPDATE runs SET deleted_at = ? WHERE user_id = ? AND id = ? AND deleted_at IS NULL", clock.millis(), userId, id) > 0
        }
    }

    /** Holt den Lauf aus dem Papierkorb. */
    fun restore(userId: Long, id: Long): Boolean = locked(userId) { db.transaction { restore(userId, id) } }

    private fun Connection.restore(userId: Long, id: Long) =
        update("UPDATE runs SET deleted_at = NULL WHERE user_id = ? AND id = ? AND deleted_at IS NOT NULL", userId, id) > 0

    /** Löscht endgültig, aber nur aus dem Papierkorb. Die Löschmarke bleibt, damit auch lange ausgeschaltete Geräte folgen. */
    fun purge(userId: Long, id: Long): Boolean = locked(userId) {
        val gone = db.transaction {
            (update("DELETE FROM runs WHERE user_id = ? AND id = ? AND deleted_at IS NOT NULL", userId, id) > 0).also { if (it) markRemoved(userId, id) }
        }
        if (gone) deleteFiles(userId, id)
        gone
    }

    /** Leert, was seit [KEEP] im Papierkorb liegt, und entfernt ebenso alte unterlegene Fassungen. */
    fun purgeOld() {
        val limit = clock.millis() - KEEP.toMillis()
        val old = db.transaction { query("SELECT user_id, id FROM runs WHERE deleted_at < ?", limit) { it.getLong(1) to it.getLong(2) } }
        for ((userId, id) in old) purge(userId, id)
        if (old.isNotEmpty()) log.info("{} Läufe endgültig aus dem Papierkorb gelöscht", old.size)
        db.transaction { update("DELETE FROM places WHERE cell NOT IN (SELECT $CELL FROM runs WHERE $CELL IS NOT NULL)") }
        directory.resolve(DataFolder.RUNS).toFile().listFiles().orEmpty().flatMap { it.resolve(DataFolder.CONFLICTS).listFiles().orEmpty().toList() }
            .filter { it.lastModified() < limit }.forEach { it.delete() }
    }

    private fun Connection.markRemoved(userId: Long, id: Long) = update("INSERT OR IGNORE INTO removed (user_id, id) VALUES (?, ?)", userId, id)

    private fun deleteFiles(userId: Long, id: Long) {
        Files.deleteIfExists(csvFile(userId, id))
        Files.deleteIfExists(fitFile(userId, id))
        photoFolder(userId).forget(id)
        folder(userId).resolve(DataFolder.CONFLICTS).toFile().listFiles { file -> file.name.startsWith("$id.") }.orEmpty().forEach { it.delete() }
    }

    private fun photoFolder(userId: Long) = PhotoFolder(folder(userId).resolve(DataFolder.PHOTOS).toFile())

    private fun has(userId: Long, id: Long) = db.transaction { query("SELECT 1 FROM runs WHERE user_id = ? AND id = ? AND deleted_at IS NULL", userId, id) {}.isNotEmpty() }

    /** Kennungen der Bilder eines Laufs, das älteste zuerst. */
    fun photos(userId: Long, id: Long): List<String> = photoFolder(userId).of(id).map { it.id }

    /** Dasselbe mit Beschreibungen. */
    fun photoAnswers(userId: Long, id: Long): List<PhotoAnswer> = photoFolder(userId).let { folder ->
        val captions = folder.captions()
        folder.of(id).map { PhotoAnswer(it.id, captions[it]?.value.orEmpty()) }
    }

    /** Beschreibungen nach Dateinamen, für den Abgleich. */
    fun captions(userId: Long): Map<String, SharedSetting> = photoFolder(userId).captions().mapKeys { it.key.fileName }

    /** False, wenn dieser Nutzer das Bild nicht hat. */
    fun describePhoto(userId: Long, photo: Photo, caption: String): Boolean = locked(userId) {
        if (Photo.cleanCaption(caption) == null) throw InvalidInput(Photo.longCaption())
        has(userId, photo.run) && photoFolder(userId).describe(photo, caption, clock.millis())
    }

    /** Eine vorgehende Uhr soll nicht dauerhaft gewinnen. */
    fun mergeCaptions(userId: Long, captions: Map<String, SharedSetting>) {
        locked(userId) { photoFolder(userId).mergeCaptions(captions.mapValues { it.value.copy(at = minOf(it.value.at, clock.millis())) }) }
    }

    /** Dateinamen aller Bilder und aller gelöschten, für den Abgleich. */
    fun photoStates(userId: Long): Pair<List<String>, List<String>> = photoFolder(userId).let { it.all().map(Photo::fileName) to it.deleted().map(Photo::fileName) }

    /** Null, wenn dieser Nutzer den Lauf oder das Bild nicht hat. */
    fun photo(userId: Long, photo: Photo): ByteArray? = if (has(userId, photo.run)) photoFolder(userId).read(photo) else null

    /** Liefert danach alle Bilder; null, wenn dieser Nutzer den Lauf nicht hat. */
    fun addPhoto(userId: Long, id: Long, jpeg: ByteArray): List<String>? = locked(userId) {
        if (!has(userId, id)) return@locked null
        if (photos(userId, id).size >= Photo.MAX_PER_RUN) throw InvalidInput(Photo.tooMany())
        photoFolder(userId).add(id, jpeg, clock.millis())
        photos(userId, id)
    }

    /** Nimmt ein Bild vom Handy. Ein hier gelöschtes bleibt gelöscht. Beide Seiten zusammen dürfen etwas mehr haben, damit keines verloren geht. */
    fun putPhoto(userId: Long, photo: Photo, jpeg: ByteArray): Boolean = locked(userId) {
        if (!has(userId, photo.run)) return@locked false
        if (photos(userId, photo.run).size >= 5 * Photo.MAX_PER_RUN) throw InvalidInput(Photo.tooMany())
        photoFolder(userId).put(photo, jpeg)
        true
    }

    /** False, wenn dieser Nutzer das Bild nicht hat. */
    fun deletePhoto(userId: Long, photo: Photo): Boolean = locked(userId) { has(userId, photo.run) && photoFolder(userId).delete(photo) }

    /** Womit die App vergleicht, was sie noch hochladen muss. */
    fun states(userId: Long): List<SyncRun> = db.transaction {
        query("SELECT id, csv_hash, rating, rating_at, weather, report_at, title, title_at FROM runs WHERE user_id = ? AND deleted_at IS NULL ORDER BY id", userId) {
            SyncRun(it.getLong(1), it.getString(2), it.getString(3), it.getLong(4), it.getString(5), it.getLong(6), it.getString(7), it.getLong(8))
        }
    }

    /** Läufe, die auch auf den Geräten verschwinden sollen. */
    fun deleted(userId: Long): List<Long> = db.transaction {
        query("SELECT id FROM runs WHERE user_id = ? AND deleted_at IS NOT NULL UNION SELECT id FROM removed WHERE user_id = ?", userId, userId) { it.getLong(1) }
    }

    /** Ersetzt die Bewertung, null entfernt sie. False, wenn dieser Nutzer den Lauf nicht hat. */
    fun rate(userId: Long, id: Long, json: String?, changedAt: Long? = null): Boolean {
        val rating = json?.let { RunRating.fromJson(it) ?: throw InvalidInput(tr("Diese Bewertung ist nicht lesbar.", "This rating cannot be read.")) }
        return db.transaction {
            // Eine vorgehende Uhr soll nicht dauerhaft gewinnen.
            val at = minOf(changedAt ?: Long.MAX_VALUE, clock.millis())
            update("UPDATE runs SET rating = ?, rating_at = ? WHERE user_id = ? AND id = ? AND deleted_at IS NULL", rating?.toJson(), at, userId, id) > 0
        }
    }

    /** Gibt dem Lauf einen eigenen Namen, ein leerer entfernt ihn. Von einem Gerät ([changedAt]) gilt nur die spätere Änderung. */
    fun rename(userId: Long, id: Long, name: String, changedAt: Long? = null): Boolean {
        val title = RunName.clean(name) ?: throw InvalidInput(tr("Der Name darf höchstens ${RunName.MAX} Zeichen haben.", "The name can have at most ${RunName.MAX} characters."))
        return db.transaction {
            if (changedAt == null) update("UPDATE runs SET title = ?, title_at = max(?, title_at + 1) WHERE user_id = ? AND id = ?", title, clock.millis(), userId, id)
            else takeTitle(userId, id, SharedSetting(title, changedAt))
            query("SELECT 1 FROM runs WHERE user_id = ? AND id = ? AND deleted_at IS NULL", userId, id) {}.isNotEmpty()
        }
    }

    /** Eine vorgehende Uhr soll nicht dauerhaft gewinnen. */
    private fun Connection.takeTitle(userId: Long, id: Long, title: SharedSetting) {
        val at = minOf(title.at, clock.millis())
        update("UPDATE runs SET title = ?, title_at = ? WHERE user_id = ? AND id = ? AND title_at < ?", title.value, at, userId, id, at)
    }

    /** Gegenden aller Läufe, deren Ortsname noch fehlt. */
    fun unknownCells(): List<String> = db.transaction {
        query("SELECT DISTINCT $CELL AS cell FROM runs WHERE deleted_at IS NULL AND $CELL IS NOT NULL AND $CELL NOT IN (SELECT cell FROM places)") { it.getString(1) }
    }

    fun savePlace(cell: String, name: String) {
        db.transaction { update("INSERT OR REPLACE INTO places (cell, name) VALUES (?, ?)", cell, name) }
    }

    /** Ortsnamen zu den Läufen dieses Nutzers. */
    fun places(userId: Long): Map<String, String> = db.transaction {
        query("SELECT cell, name FROM places WHERE cell IN (SELECT $CELL FROM runs WHERE user_id = ? AND deleted_at IS NULL)", userId) { it.getString(1) to it.getString(2) }.toMap()
    }

    /** Nutzer und Kennung aller Läufe mit Position, zu denen das Wetter fehlt; neueste zuerst. */
    fun withoutWeather(): List<Pair<Long, Long>> = db.transaction {
        query("SELECT user_id, id FROM runs WHERE weather IS NULL AND deleted_at IS NULL AND $CELL IS NOT NULL ORDER BY id DESC") { it.getLong(1) to it.getLong(2) }
    }

    fun saveWeather(userId: Long, id: Long, weather: Weather) {
        db.transaction { update("UPDATE runs SET weather = ? WHERE user_id = ? AND id = ?", weather.toJson(), userId, id) }
    }

    /** JSON von RunReport und wann er entstand. */
    fun report(userId: Long, id: Long): Pair<String, Long>? = db.transaction {
        query("SELECT report, report_at FROM runs WHERE user_id = ? AND id = ? AND deleted_at IS NULL AND report IS NOT NULL", userId, id) { it.getString(1) to it.getLong(2) }.singleOrNull()
    }

    /** Speichert einen hier erstellten Bericht. Er gilt als neuer, auch wenn die Uhr eines Geräts vorgeht. */
    fun addReport(userId: Long, id: Long, report: RunReport) {
        db.transaction {
            update("UPDATE runs SET report = ?, report_at = max(?, ifnull(report_at, 0) + 1000) WHERE user_id = ? AND id = ?", report.toJson(), clock.millis(), userId, id)
        }
    }

    /** Übernimmt einen Bericht vom Handy, außer der vorhandene ist neuer. False, wenn dieser Nutzer den Lauf nicht hat. */
    fun putReport(userId: Long, id: Long, json: String, at: Long): Boolean {
        val report = json.takeIf { it.length <= MAX_REPORT }?.let(RunReport::fromJson)
        if (report == null || at !in 1..LATEST) throw InvalidInput(tr("Dieser Bericht ist nicht lesbar.", "This report cannot be read."))
        return db.transaction {
            update("UPDATE runs SET report = ?, report_at = ? WHERE user_id = ? AND id = ? AND ifnull(report_at, 0) < ?", report.toJson(), at, userId, id, at)
            query("SELECT 1 FROM runs WHERE user_id = ? AND id = ? AND deleted_at IS NULL", userId, id) {}.isNotEmpty()
        }
    }

    /** Einstellungen nach ihrem Namen in [Training]. */
    fun training(userId: Long): Map<String, SharedSetting> = db.transaction {
        query("SELECT name, value, changed_at FROM training WHERE user_id = ?", userId) { it.getString(1) to SharedSetting(it.getString(2), it.getLong(3)) }.toMap()
    }

    /** Je Einstellung gewinnt die spätere Änderung. */
    fun saveTraining(userId: Long, settings: Map<String, SharedSetting>) {
        val clean = settings.map { (name, it) -> Triple(name, Training.clean(name, it.value) ?: throw InvalidInput(tr("Diese Einstellung ist nicht gültig.", "This setting is not valid.")), it.at) }
        db.transaction {
            for ((name, value, at) in clean) update(
                """INSERT INTO training (user_id, name, value, changed_at) VALUES (?, ?, ?, ?) ON CONFLICT (user_id, name)
                   DO UPDATE SET value = excluded.value, changed_at = excluded.changed_at WHERE excluded.changed_at >= training.changed_at""",
                // Eine vorgehende Uhr soll nicht dauerhaft gewinnen.
                userId, name, value, minOf(at, clock.millis()),
            )
        }
    }

    /** Löscht das Konto mit [deleteAccount] und danach seine Läufe. Ein Import desselben Nutzers wartet so lange. */
    fun remove(userId: Long, deleteAccount: () -> Unit) = locked(userId) {
        deleteAccount()
        val folder = folder(userId).toFile()
        if (!folder.deleteRecursively() && folder.exists()) throw IOException("Der Ordner $folder ließ sich nicht ganz löschen")
    }

    /** Belegter Speicher in Bytes. */
    fun size(userId: Long): Long = folder(userId).toFile().walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun freeSpace(): Long = Files.getFileStore(directory).usableSpace

    /** Nimmt Dateien einzeln auf und zählt, was daraus wurde. Verhält sich wie der Import der App. */
    private inner class Import(private val userId: Long, private val fromApp: Boolean, private val restore: Boolean) {
        private val runs = list(userId).associateByTo(mutableMapOf()) { it.summary.startedAtMs }
        private val trash = trash(userId).associateByTo(mutableMapOf()) { it.summary.startedAtMs }
        private val ratings = mutableMapOf<Long, RunRating>()
        private var titles = emptyMap<String, SharedSetting>()
        private var captions = emptyMap<String, SharedSetting>()
        private var result = ImportResult()

        fun addAll(zip: ZipInputStream) {
            var files = 0
            var bytes = 0L
            try {
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    if (++files > MAX_FILES || bytes > MAX_UNPACKED) throw InvalidInput(tr("Das ZIP enthält zu viele oder zu große Dateien.", "The ZIP contains too many files or files that are too large."))
                    if (entry.name == ShoeBox.FILE) {
                        SharedSetting.parse(zip.readNBytes(MAX_SHOES).decodeToString())?.let { shoes.merge(userId, it) }
                        continue
                    }
                    if (entry.name == Photo.CAPTIONS) {
                        SharedSetting.parse(zip.readNBytes(MAX_NAMES).decodeToString())?.let { captions = it }
                        continue
                    }
                    if (entry.name == RunName.FILE) {
                        SharedSetting.parse(zip.readNBytes(MAX_NAMES).decodeToString())?.let { titles = it }
                        continue
                    }
                    val photo = Photo.parse(entry.name.substringAfterLast('/'))
                    if (photo != null) {
                        bytes += addPhoto(photo, zip)
                        continue
                    }
                    val rated = RunRating.runId(entry.name.substringAfterLast('/'))
                    if (rated == null) bytes += add(zip)
                    else RunRating.fromJson(zip.readNBytes(MAX_RATING).decodeToString())?.let { ratings[rated] = it }
                }
            } catch (e: IOException) {
                unreadable(e)
            } catch (e: IllegalArgumentException) {
                unreadable(e) // Dateinamen in unbekannter Kodierung
            }
        }

        /** Liefert die Größe des Gelesenen. */
        private fun addPhoto(photo: Photo, input: InputStream): Int {
            val bytes = input.readNBytes(Photo.MAX_BYTES + 1)
            if (photo.run !in runs) return bytes.size
            try {
                checkPhoto(bytes)
                photoFolder(userId).put(photo, bytes)
            } catch (e: InvalidInput) {
                result = result.copy(unreadable = result.unreadable + 1)
            }
            return bytes.size
        }

        /** Liefert die Größe des Gelesenen. */
        fun add(input: InputStream): Int {
            val bytes = input.readNBytes(MAX_BYTES + 1)
            if (bytes.size > MAX_BYTES) {
                result = result.copy(unreadable = result.unreadable + 1)
                return bytes.size
            }
            try {
                if (bytes.size >= 12 && FitFile.isFit(bytes.copyOf(12))) addFit(bytes) else addCsv(bytes.decodeToString())
            } catch (e: GarminRun.NotARun) {
                result = result.copy(otherSports = result.otherSports + 1)
            } catch (e: IOException) {
                unreadable(e)
            }
            return bytes.size
        }

        private fun addFit(bytes: ByteArray) {
            val garmin = GarminRun.read(bytes)
            val same = runs.values.firstOrNull { garmin.isSame(it.summary.toRecord()) }
            if (same == null) {
                if (trash.values.any { garmin.isSame(it.summary.toRecord()) }) return trashed()
                val csv = garmin.toCsv()
                save(csv, parse(csv), bytes, fromGarmin = true)
                result = result.copy(added = result.added + 1)
                return
            }
            val record = same.summary.toRecord()
            val completed = if (same.fromGarmin) null else garmin.completeSafely(rows(readCsv(userId, record.id)), record)
            if (completed == null) {
                result = result.copy(known = result.known + 1)
            } else {
                save(completed, parse(completed), bytes, fromGarmin = false)
                result = result.copy(completed = result.completed + 1)
            }
        }

        private fun addCsv(csv: String) {
            val record = parse(csv)
            val deleted = trash[record.id]
            when {
                deleted != null && !restore -> return trashed()
                deleted != null -> {
                    db.transaction { restore(userId, record.id) }
                    trash -= record.id
                    runs[record.id] = deleted
                }
                // Im Web ist der Import eine bewusste Entscheidung, ein Gerät kennt vielleicht nur das Löschen noch nicht.
                fromApp && !restore && db.transaction { isRemoved(userId, record.id) } -> return trashed()
            }
            val known = runs[record.id]
            if (known != null) {
                // Eine spätere Datensicherung kann denselben Lauf enthalten, inzwischen von der Uhr ergänzt.
                val better = record.distanceM >= known.summary.distanceM && record.durationMs >= known.summary.durationMs &&
                    filled(csv) > filled(readCsv(userId, record.id))
                if (fromApp) keepOther(record.id, csv, better)
                if (better) save(csv, record, null, fromGarmin = false)
                result = if (better) result.copy(completed = result.completed + 1) else result.copy(known = result.known + 1)
                return
            }
            // Denselben Lauf gibt es vielleicht schon aus einer FIT-Datei, dort mit etwas anderem Beginn.
            val garmin = runs.values.filter { it.fromGarmin }.firstNotNullOfOrNull { run ->
                readFit(userId, run.summary.startedAtMs)?.let(GarminRun::read)?.takeIf { it.isSame(record) }?.let { run to it }
            }
            if (garmin == null) {
                save(csv, record, null, fromGarmin = false)
                result = result.copy(added = result.added + 1)
                return
            }
            val (old, fit) = garmin
            val completed = try { fit.completeSafely(rows(csv), record) } catch (e: IOException) { null } ?: csv
            replace(old, completed, parse(completed))
            result = result.copy(completed = result.completed + 1)
        }

        fun finish(): ImportResult {
            if (captions.isNotEmpty()) mergeCaptions(userId, captions)
            // Eine schon vorhandene Bewertung hat Vorrang, wie in der App.
            val added = db.transaction {
                for ((id, title) in titles) {
                    takeTitle(userId, id.toLongOrNull() ?: continue, title.copy(value = RunName.clean(title.value) ?: continue))
                }
                ratings.entries.sumOf { (id, rating) ->
                    update("UPDATE runs SET rating = ? WHERE user_id = ? AND id = ? AND rating IS NULL", rating.toJson(), userId, id)
                }
            }
            return result.copy(ratings = added)
        }

        private fun trashed() {
            result = result.copy(trashed = result.trashed + 1)
        }

        /** Hebt bei zwei Fassungen desselben Laufs die unterlegene eine Weile auf. */
        private fun keepOther(id: Long, csv: String, better: Boolean) {
            val current = readCsv(userId, id)
            if (csv == current) return
            val loser = if (better) current else csv
            write(folder(userId).resolve(DataFolder.CONFLICTS).resolve("$id.${Accounts.digest(loser).take(12)}.csv.gz"), loser.toByteArray())
        }

        private fun parse(csv: String): RunRecord =
            RunParser.parse(csv.lineSequence())?.takeIf { it.startedAtMs in 1..LATEST } ?: throw IOException(tr("Keine Aufzeichnung", "Not a recording"))

        private fun save(csv: String, record: RunRecord, fit: ByteArray?, fromGarmin: Boolean) {
            write(csvFile(userId, record.id), csv.toByteArray())
            if (fit != null) write(fitFile(userId, record.id), fit)
            db.transaction { insert(userId, record, Accounts.digest(csv), fromGarmin) }
            runs[record.id] = StoredRun(RunSummary.of(record), null, fromGarmin)
        }

        /** Die Aufzeichnung der App tritt an die Stelle des Laufs, der nur aus der FIT-Datei stammte. */
        private fun replace(old: StoredRun, csv: String, record: RunRecord) {
            val oldId = old.summary.startedAtMs
            write(csvFile(userId, record.id), csv.toByteArray())
            write(fitFile(userId, record.id), readFit(userId, oldId)!!)
            db.transaction {
                insert(userId, record, Accounts.digest(csv), fromGarmin = false)
                update(
                    """UPDATE runs SET (rating, rating_at, weather, report, report_at, title, title_at) =
                       (SELECT rating, rating_at, weather, report, report_at, title, title_at FROM runs WHERE user_id = ? AND id = ?) WHERE user_id = ? AND id = ?""",
                    userId, oldId, userId, record.id,
                )
                update("UPDATE shares SET run_id = ? WHERE user_id = ? AND run_id = ?", record.id, userId, oldId)
                update("UPDATE OR IGNORE likes SET run_id = ? WHERE owner_id = ? AND run_id = ?", record.id, userId, oldId)
                update("UPDATE OR IGNORE shoes SET name = ? WHERE user_id = ? AND name = ?", ShoeBox.runKey(record.id), userId, ShoeBox.runKey(oldId))
                update("DELETE FROM runs WHERE user_id = ? AND id = ?", userId, oldId)
                // Auch Geräte, die ihn schon geholt haben, sollen das Doppel loswerden.
                markRemoved(userId, oldId)
            }
            photoFolder(userId).move(oldId, record.id)
            Files.deleteIfExists(csvFile(userId, oldId))
            Files.deleteIfExists(fitFile(userId, oldId))
            runs -= oldId
            runs[record.id] = StoredRun(RunSummary.of(record), old.rating, fromGarmin = false)
        }

        private fun unreadable(e: Exception) {
            // Ohne Dateinamen und Inhalt, beides kann Persönliches verraten.
            log.info("Datei beim Import nicht lesbar: {}", e.javaClass.simpleName)
            result = result.copy(unreadable = result.unreadable + 1)
        }
    }

    private fun Connection.stored(userId: Long, id: Long? = null) =
        query("SELECT $STORED FROM runs WHERE user_id = ? AND id = ifnull(?, id) ORDER BY id DESC", userId, id, read = ::storedRun)

    private fun storedRun(row: ResultSet) = StoredRun(
        Json.decodeFromString(row.getString(1)), row.getString(2)?.let(RunRating::fromJson), row.getInt(3) != 0,
        row.getLong(4).takeUnless { _ -> row.wasNull() }, row.getLong(5).takeUnless { _ -> row.wasNull() },
        row.getString(6)?.let(Weather::fromJson), SharedSetting(row.getString(7), row.getLong(8)),
    )

    private fun Connection.isRemoved(userId: Long, id: Long) = query("SELECT 1 FROM removed WHERE user_id = ? AND id = ?", userId, id) {}.isNotEmpty()

    private fun Connection.insert(userId: Long, record: RunRecord, hash: String, fromGarmin: Boolean) {
        update("DELETE FROM removed WHERE user_id = ? AND id = ?", userId, record.id)
        update(
            """INSERT INTO runs (user_id, id, summary, summary_version, from_garmin, imported_at, csv_hash) VALUES (?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT (user_id, id) DO UPDATE SET summary = excluded.summary, summary_version = excluded.summary_version, from_garmin = excluded.from_garmin, csv_hash = excluded.csv_hash""",
            userId, record.id, json(record), RunSummary.VERSION, if (fromGarmin) 1 else 0, clock.millis(), hash,
        )
    }

    private fun json(record: RunRecord) = Json.encodeToString(RunSummary.serializer(), RunSummary.of(record))

    private fun folder(userId: Long) = directory.resolve(DataFolder.RUNS).resolve("$userId")
    private fun csvFile(userId: Long, id: Long) = folder(userId).resolve("$id.csv.gz")
    private fun fitFile(userId: Long, id: Long) = folder(userId).resolve("$id.fit.gz")

    private fun readCsv(userId: Long, id: Long) = read(csvFile(userId, id)).decodeToString()
    private fun readFit(userId: Long, id: Long) = fitFile(userId, id).takeIf(Files::exists)?.let(::read)
    private fun read(file: Path) = GZIPInputStream(Files.newInputStream(file)).use { it.readBytes() }

    /** Erst vollständig schreiben, damit ein Abbruch die vorhandene Datei nicht zerstört. */
    private fun write(file: Path, bytes: ByteArray) {
        Files.createDirectories(file.parent)
        val temp = file.resolveSibling("${file.fileName}.tmp")
        GZIPOutputStream(Files.newOutputStream(temp)).use { it.write(bytes) }
        Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun isZip(input: BufferedInputStream): Boolean {
        input.mark(2)
        return (input.read() == 'P'.code && input.read() == 'K'.code).also { input.reset() }
    }

    /** Ohne die leere Zeile hinter dem letzten Umbruch. */
    private fun rows(csv: String) = csv.trimEnd().lines()

    /** Zahl der ausgefüllten Felder. */
    private fun filled(csv: String) = csv.lineSequence().sumOf { line -> line.split(',').count { it.isNotEmpty() } }

    companion object {
        /** Kürzere Aufzeichnungen sind meist Tests; im Feed und bei Freunden fehlen sie. */
        const val MIN_DISTANCE_M = 200
        /** Spalten für [storedRun]. */
        private const val STORED = "summary, rating, from_garmin, deleted_at, rating_at, weather, title, title_at"
        /** So groß darf eine hochgeladene Datei sein. */
        const val MAX_UPLOAD = 1024L * 1024 * 1024
        /** So lange liegt Gelöschtes im Papierkorb. */
        val KEEP: Duration = Duration.ofDays(30)
        /** Unterordner für unterlegene Fassungen. */
        const val MAX_BYTES = 20_000_000
        private const val MAX_UNPACKED = 4_000_000_000L
        private const val MAX_FILES = 50_000
        private const val MAX_REPORT = 30_000
        /** Gegend aus den Kennzahlen. */
        private const val CELL = "json_extract(summary, '$.cell')"
        private const val MAX_RATING = 64 * 1024
        private const val MAX_SHOES = 4_000_000
        private const val MAX_NAMES = 8_000_000
        private val LATEST = Instant.parse("2100-01-01T00:00:00Z").toEpochMilli()
        /** Wie RatingStore in der App. */
        private val EXPORT_NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

        /** Wie in der App. */
        fun exportName(id: Long, zone: ZoneId) = "lauftakt_${Instant.ofEpochMilli(id).atZone(zone).format(EXPORT_NAME)}.csv"

        private val CSV_FILE = Regex("""(\d+)\.csv\.gz""")
        private val log = LoggerFactory.getLogger(RunStore::class.java)
    }
}
