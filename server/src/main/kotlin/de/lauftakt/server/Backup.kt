package de.lauftakt.server

import de.lauftakt.tr
import org.slf4j.LoggerFactory
import org.sqlite.SQLiteConfig
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.PosixFilePermissions
import java.sql.Connection
import java.sql.SQLException
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

/**
 * Geprüfte Kopien der Datenbank unter `backup/`. Die Aufzeichnungen unter `runs/` sind nicht enthalten: Sie ändern
 * sich kaum und gehören mit dem ganzen Datenordner an einen anderen Ort gesichert.
 */
class Backup(private val db: Database, private val data: Path, private val clock: Clock = Clock.systemDefaultZone()) {
    /** Legt nachts eine Kopie an und holt sie nach, wenn der Server da aus war. Beliebig oft aufrufbar. */
    fun createIfDue(): Path? {
        val now = clock.instant().atZone(clock.zone)
        val night = now.with(HOUR).let { if (it.isAfter(now)) it.minusDays(1) else it }
        val last = last(data)
        return if (last != null && last >= night.toInstant().toEpochMilli()) null else create()
    }

    /** Eine Kopie je Tag; ältere als die letzten [KEEP] verschwinden erst, wenn die neue geprüft ist. */
    fun create(): Path {
        val folder = folder(data)
        val file = folder.resolve("$DAILY${LocalDate.now(clock)}.db")
        val temp = folder.resolve("new.tmp")
        try {
            db.copyTo(temp)
            check(temp)
            Files.setLastModifiedTime(temp, FileTime.from(clock.instant()))
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
        daily(data).dropLast(KEEP).forEach(Files::delete)
        log.info("Datenbank gesichert: {}", file)
        return file
    }

    companion object {
        private val log = LoggerFactory.getLogger(Backup::class.java)
        private val HOUR = LocalTime.of(3, 0)
        private const val DAILY = "lauftakt-"
        const val KEEP = 14

        fun folder(data: Path): Path {
            val folder = data.resolve(DataFolder.BACKUP)
            if (Files.notExists(folder)) {
                Files.createDirectories(folder)
                if (posix(folder)) Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"))
            }
            return folder
        }

        /** Alle Kopien, auch die vor Umstellungen, älteste zuerst. */
        fun all(data: Path): List<Path> = data.resolve(DataFolder.BACKUP).toFile().listFiles { file -> file.isFile && file.name.endsWith(".db") }.orEmpty()
            .sortedBy { it.lastModified() }.map { it.toPath() }

        private fun daily(data: Path) = all(data).filter { it.fileName.toString().startsWith(DAILY) }.sortedBy { it.fileName.toString() }

        /** Wann die letzte nächtliche Kopie entstand. */
        fun last(data: Path): Long? = daily(data).maxOfOrNull { Files.getLastModifiedTime(it).toMillis() }

        /** Wirft [IOException], wenn die Datei keine heile Datenbank dieses Servers ist. */
        fun check(file: Path) = open(file) {}

        /** Öffnet eine Kopie, prüft sie und schließt sie wieder. */
        fun <T> open(file: Path, block: Connection.() -> T): T = try {
            SQLiteConfig().createConnection("jdbc:sqlite:$file").use { copy ->
                val problems = copy.query("PRAGMA integrity_check") { it.getString(1) }
                if (problems != listOf("ok")) throw IOException(tr("${file.fileName} ist beschädigt.", "${file.fileName} is damaged."))
                if (copy.query("PRAGMA foreign_key_check") {}.isNotEmpty()) throw IOException(tr("${file.fileName} ist unvollständig.", "${file.fileName} is incomplete."))
                val version = copy.query("PRAGMA user_version") { it.getInt(1) }.single()
                if (version == 0) throw IOException(tr("${file.fileName} enthält keine Lauftakt-Daten.", "${file.fileName} contains no Lauftakt data."))
                if (version > Database.MIGRATIONS.size) throw IOException(tr("${file.fileName} stammt von einer neueren Version des Servers.", "${file.fileName} comes from a newer version of the server."))
                copy.block()
            }
        } catch (e: SQLException) {
            throw IOException(tr("${file.fileName} ist nicht lesbar oder beschädigt.", "${file.fileName} cannot be read or is damaged."), e)
        }

        /** Vollständige Kopie mit Rechten nur für diesen Nutzer. */
        internal fun copy(source: Connection, target: Path) {
            Files.deleteIfExists(target)
            // SQLite füllt eine leere Datei und lässt ihre Rechte, wie sie sind.
            if (posix(target)) Files.createFile(target, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
            source.update("VACUUM INTO ?", target.toString())
        }

        internal fun posix(file: Path) = "posix" in file.fileSystem.supportedFileAttributeViews()
    }
}
