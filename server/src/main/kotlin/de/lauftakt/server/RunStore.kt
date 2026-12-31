package de.lauftakt.server

import de.lauftakt.history.FitFile
import de.lauftakt.history.GarminRun
import de.lauftakt.history.RunParser
import de.lauftakt.history.RunRecord
import de.lauftakt.rating.RunRating
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.Connection
import java.time.Clock
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipInputStream
import kotlin.concurrent.withLock

/** Kennzahlen eines Laufs für Listen und Statistik, damit dafür nicht jede Datei gelesen werden muss. */
@Serializable
data class RunSummary(
    val startedAtMs: Long, val distanceM: Int, val durationMs: Long, val pausedMs: Long, val heartRate: Int?, val ascentM: Int?,
    val onTarget: Float?, val bestTimes: Map<Int, Int>, val hasRoute: Boolean,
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
        const val VERSION = 2

        fun of(run: RunRecord) = RunSummary(
            run.startedAtMs, run.distanceM, run.durationMs, run.pausedMs, run.heartRate, run.ascentM, run.onTarget, run.bestTimes,
            run.points.count { it.latitude != null && it.longitude != null } > 1,
        )
    }
}

class StoredRun(val summary: RunSummary, val rating: RunRating?, /** Stammt allein aus einer FIT-Datei, die App hat ihn nicht aufgezeichnet. */ val fromGarmin: Boolean)

@Serializable
data class ImportResult(
    val added: Int = 0, val completed: Int = 0, val known: Int = 0, val unreadable: Int = 0, val otherSports: Int = 0, val ratings: Int = 0,
)

/**
 * Läufe aller Nutzer. Das Original ist die CSV-Datei der App, je Nutzer in einem eigenen Ordner; die
 * Datenbank enthält nur, was sich daraus berechnen lässt, und die Bewertungen.
 */
class RunStore(private val db: Database, private val directory: Path, private val clock: Clock = Clock.systemUTC()) {
    /** Je Nutzer ein Import zur Zeit, sonst könnten doppelte Läufe entstehen. */
    private val locks = ConcurrentHashMap<Long, ReentrantLock>()

    /** Neueste zuerst. */
    fun list(userId: Long): List<StoredRun> = db.transaction { stored(userId) }

    /** Null, wenn dieser Nutzer den Lauf nicht hat. */
    fun load(userId: Long, id: Long): Pair<RunRecord, RunRating?>? {
        val rating = db.transaction { query("SELECT rating FROM runs WHERE user_id = ? AND id = ?", userId, id) { listOf(it.getString(1)) }.singleOrNull() }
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

    /** Liest CSV-Dateien und Datensicherungen der App sowie FIT-Dateien von Garmin, auch im ZIP. */
    fun import(userId: Long, file: Path): ImportResult = importing(userId) {
        BufferedInputStream(Files.newInputStream(file)).use { input ->
            if (!isZip(input)) add(input) else addAll(ZipInputStream(input))
        }
    }

    /** Nimmt eine einzelne Aufzeichnung der App auf, nach denselben Regeln wie [import]. */
    fun upload(userId: Long, csv: InputStream): ImportResult {
        // Vor der Sperre lesen, damit eine langsame Verbindung nichts aufhält.
        val bytes = csv.readNBytes(MAX_BYTES + 1)
        return importing(userId) { add(bytes.inputStream()) }
    }

    private fun importing(userId: Long, block: Import.() -> Unit): ImportResult = locks.computeIfAbsent(userId) { ReentrantLock() }.withLock {
        // Das Konto kann gelöscht worden sein, während der Import wartete.
        if (db.transaction { query("SELECT 1 FROM users WHERE id = ?", userId) {}.isEmpty() }) throw InvalidInput("Dieses Konto gibt es nicht mehr.")
        Import(userId).apply(block).finish()
    }

    /** Womit die App vergleicht, was sie noch hochladen muss. */
    fun states(userId: Long): List<SyncRun> = db.transaction {
        query("SELECT id, csv_hash, rating FROM runs WHERE user_id = ? ORDER BY id", userId) { SyncRun(it.getLong(1), it.getString(2), it.getString(3)) }
    }

    /** Ersetzt die Bewertung, null entfernt sie. False, wenn dieser Nutzer den Lauf nicht hat. */
    fun rate(userId: Long, id: Long, json: String?): Boolean {
        val rating = json?.let { RunRating.fromJson(it) ?: throw InvalidInput("Diese Bewertung ist nicht lesbar.") }
        return db.transaction { update("UPDATE runs SET rating = ? WHERE user_id = ? AND id = ?", rating?.toJson(), userId, id) > 0 }
    }

    /** Löscht das Konto mit [deleteAccount] und danach seine Läufe. Ein Import desselben Nutzers wartet so lange. */
    fun remove(userId: Long, deleteAccount: () -> Unit) = locks.computeIfAbsent(userId) { ReentrantLock() }.withLock {
        deleteAccount()
        val folder = folder(userId).toFile()
        if (!folder.deleteRecursively() && folder.exists()) throw IOException("Der Ordner $folder ließ sich nicht ganz löschen")
    }

    /** Belegter Speicher in Bytes. */
    fun size(userId: Long): Long = folder(userId).toFile().listFiles()?.sumOf { it.length() } ?: 0

    fun freeSpace(): Long = Files.getFileStore(directory).usableSpace

    /** Nimmt Dateien einzeln auf und zählt, was daraus wurde. Verhält sich wie der Import der App. */
    private inner class Import(private val userId: Long) {
        private val runs = list(userId).associateByTo(mutableMapOf()) { it.summary.startedAtMs }
        private val ratings = mutableMapOf<Long, RunRating>()
        private var result = ImportResult()

        fun addAll(zip: ZipInputStream) {
            var files = 0
            var bytes = 0L
            try {
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    if (++files > MAX_FILES || bytes > MAX_UNPACKED) throw InvalidInput("Das ZIP enthält zu viele oder zu große Dateien.")
                    val rated = RATING_FILE.matchEntire(entry.name.substringAfterLast('/'))?.groupValues?.get(1)?.toLongOrNull()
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
            val known = runs[record.id]
            if (known != null) {
                // Eine spätere Datensicherung kann denselben Lauf enthalten, inzwischen von der Uhr ergänzt.
                val better = record.distanceM >= known.summary.distanceM && record.durationMs >= known.summary.durationMs &&
                    filled(csv) > filled(readCsv(userId, record.id))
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
            // Eine schon vorhandene Bewertung hat Vorrang, wie in der App.
            val added = db.transaction {
                ratings.entries.sumOf { (id, rating) ->
                    update("UPDATE runs SET rating = ? WHERE user_id = ? AND id = ? AND rating IS NULL", rating.toJson(), userId, id)
                }
            }
            return result.copy(ratings = added)
        }

        private fun parse(csv: String): RunRecord =
            RunParser.parse(csv.lineSequence())?.takeIf { it.startedAtMs in 1..LATEST } ?: throw IOException("Keine Aufzeichnung")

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
                update("UPDATE runs SET rating = ? WHERE user_id = ? AND id = ?", old.rating?.toJson(), userId, record.id)
                update("DELETE FROM runs WHERE user_id = ? AND id = ?", userId, oldId)
            }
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

    private fun Connection.stored(userId: Long) =
        query("SELECT summary, rating, from_garmin FROM runs WHERE user_id = ? ORDER BY id DESC", userId) {
            StoredRun(Json.decodeFromString(it.getString(1)), it.getString(2)?.let(RunRating::fromJson), it.getInt(3) != 0)
        }

    private fun Connection.insert(userId: Long, record: RunRecord, hash: String, fromGarmin: Boolean) = update(
        """INSERT INTO runs (user_id, id, summary, summary_version, from_garmin, imported_at, csv_hash) VALUES (?, ?, ?, ?, ?, ?, ?)
           ON CONFLICT (user_id, id) DO UPDATE SET summary = excluded.summary, summary_version = excluded.summary_version, from_garmin = excluded.from_garmin, csv_hash = excluded.csv_hash""",
        userId, record.id, json(record), RunSummary.VERSION, if (fromGarmin) 1 else 0, clock.millis(), hash,
    )

    private fun json(record: RunRecord) = Json.encodeToString(RunSummary.serializer(), RunSummary.of(record))

    private fun folder(userId: Long) = directory.resolve("laeufe").resolve("$userId")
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
        /** So groß darf eine hochgeladene Datei sein. */
        const val MAX_UPLOAD = 200L * 1024 * 1024
        const val MAX_BYTES = 20_000_000
        private const val MAX_UNPACKED = 4_000_000_000L
        private const val MAX_FILES = 50_000
        private const val MAX_RATING = 64 * 1024
        private val LATEST = Instant.parse("2100-01-01T00:00:00Z").toEpochMilli()
        /** Wie RatingStore in der App. */
        private val RATING_FILE = Regex("bewertung_(\\d+)\\.json")
        private val log = LoggerFactory.getLogger(RunStore::class.java)
    }
}
