package de.lauftakt.server

import de.lauftakt.tr
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Spielt eine Kopie der Datenbank zurück. Der Befehl merkt sie nur vor ([request]); getauscht wird beim nächsten Start,
 * bevor jemand die Datenbank öffnet. So geht es auch, wenn der Server gerade läuft oder gar nicht mehr startet.
 * Bricht etwas ab, macht der nächste Start dort weiter.
 */
class Restoration private constructor(private val data: Path, private val name: String) {
    /** Nach dem Öffnen der neuen Datenbank. Liefert, was sich an den Läufen geändert hat. */
    fun finish(db: Database, runs: RunStore): RunStore.Reconciled {
        db.transaction {
            // Sonst gälten abgemeldete Geräte, beendete Freigaben, alte Links und Einladungen wieder. Die App zeigt nach dem Anmelden erst eine Vorschau.
            for (table in listOf("sessions", "mail_tokens", "invites", "shares")) update("DELETE FROM $table")
            // Was in der Kopie schon lange im Papierkorb lag, kann inzwischen wieder zurückgeholt worden sein.
            update("UPDATE runs SET deleted_at = ? WHERE deleted_at IS NOT NULL", System.currentTimeMillis())
        }
        val result = runs.reconcile()
        db.transaction { update("INSERT INTO admin_log (at, actor, action) VALUES (?, ?, ?)", System.currentTimeMillis(), "Befehl im Container", "Datenbank aus $name wiederhergestellt") }
        Files.delete(marker(data))
        log.info("Datenbank aus {} wiederhergestellt. Aus den Dateien ergänzt: {} Läufe, ohne Datei entfernt: {}", name, result.added, result.dropped)
        return result
    }

    companion object {
        private val log = LoggerFactory.getLogger(Restoration::class.java)
        private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss").withZone(ZoneOffset.UTC)
        private fun marker(data: Path) = data.resolve("wiederherstellen.txt")

        /** Prüft die Kopie [name] und merkt sie für den nächsten Start vor. */
        fun request(data: Path, name: String) {
            val file = Backup.all(data).find { it.fileName.toString() == name } ?: throw ConfigException(tr("Eine Kopie mit dem Namen „$name“ gibt es nicht.", "There is no copy named “$name”."))
            try { Backup.check(file) } catch (e: IOException) { throw ConfigException(e.message.orEmpty()) }
            val temp = data.resolve("wiederherstellen.tmp")
            Files.writeString(temp, name)
            Files.move(temp, marker(data), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }

        fun cancel(data: Path): Boolean = Files.deleteIfExists(marker(data))

        /** Tauscht die Datenbank, falls es vorgemerkt ist. Danach gehört [finish] aufgerufen. */
        fun prepare(data: Path): Restoration? {
            val marker = marker(data)
            if (Files.notExists(marker)) return null
            val name = Files.readString(marker).trim()
            val current = data.resolve("lauftakt.db")
            // Bleibt nach einem Abbruch gleich, daran ist der schon erledigte Tausch zu erkennen.
            val stamp = STAMP.format(Instant.ofEpochMilli(Files.getLastModifiedTime(marker).toMillis()))
            val old = Backup.folder(data).resolve("vor-wiederherstellung-$stamp.db")
            if (Files.exists(old) && Files.exists(current)) return Restoration(data, name)

            val next = data.resolve("lauftakt.db.neu")
            val source = Backup.all(data).find { it.fileName.toString() == name }
            val users = try {
                Backup.open(source ?: throw IOException(tr("Die Kopie $name fehlt.", "The copy $name is missing."))) {
                    Backup.copy(this, next)
                    query("SELECT id, created_at FROM users") { it.getLong(1) to it.getLong(2) }.toMap()
                }
            } catch (e: IOException) {
                // Lieber mit den vorhandenen Daten starten als gar nicht.
                if (Files.notExists(current)) throw ConfigException(tr("Wiederherstellen nicht möglich: ${e.message}", "Restoring is not possible: ${e.message}"))
                log.error("Nicht wiederhergestellt, die bisherige Datenbank bleibt: {}", e.message)
                Files.delete(marker)
                return null
            }
            setForeignRunsAside(data, users, current, stamp)
            // Die Datenbank zuletzt, denn an ihr hängt die Prüfung oben.
            for (suffix in listOf("-shm", "-wal", "")) {
                val from = data.resolve("lauftakt.db$suffix")
                if (Files.exists(from)) Files.move(from, old.resolveSibling("${old.fileName}$suffix"), StandardCopyOption.ATOMIC_MOVE)
            }
            Files.move(next, current, StandardCopyOption.ATOMIC_MOVE)
            return Restoration(data, name)
        }

        /** Nummern von Konten werden wieder vergeben. Läufe eines Kontos, das die Kopie nicht kennt, dürfen nie bei einem anderen landen. */
        private fun setForeignRunsAside(data: Path, users: Map<Long, Long>, current: Path, stamp: String) {
            val now = try {
                if (Files.exists(current)) Backup.open(current) { query("SELECT id, created_at FROM users") { it.getLong(1) to it.getLong(2) }.toMap() } else emptyMap()
            } catch (e: IOException) {
                emptyMap()
            }
            for (folder in data.resolve("laeufe").toFile().listFiles().orEmpty()) {
                val id = folder.name.toLongOrNull() ?: continue
                if (id in users && (id !in now || now[id] == users[id])) continue
                val target = Files.createDirectories(Backup.folder(data).resolve("laeufe-ohne-konto-$stamp")).resolve(folder.name)
                Files.move(folder.toPath(), target)
                log.warn("Läufe eines Kontos, das die Kopie nicht kennt, liegen jetzt unter {}", target)
            }
        }
    }
}
