package de.lauftakt.server

import de.lauftakt.tr
import org.slf4j.LoggerFactory
import org.sqlite.SQLiteConfig
import java.io.Closeable
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * SQLite-Datenbank mit einer Verbindung, die sich alle Anfragen teilen. In [transaction] gehört nur,
 * was schnell geht, denn solange warten alle anderen.
 */
class Database(directory: Path) : Closeable {
    private val lock = ReentrantLock()
    private val connection: Connection

    init {
        try {
            Files.createDirectories(directory)
        } catch (e: IOException) {
            throw ConfigException(tr("Der Datenordner $directory lässt sich nicht anlegen.", "The data folder $directory cannot be created."))
        }
        if (!Files.isWritable(directory)) {
            throw ConfigException(tr("Der Datenordner $directory ist nicht beschreibbar. Er muss dem Nutzer gehören, unter dem der Server läuft.", "The data folder $directory is not writable. It must belong to the user the server runs as."))
        }
        val file = directory.resolve("lauftakt.db")
        // Andere Nutzer des Rechners geht der Inhalt nichts an. SQLite übernimmt die Rechte für die Dateien daneben.
        if (Files.notExists(file) && "posix" in file.fileSystem.supportedFileAttributeViews()) {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        }
        connection = try {
            open(file)
        } catch (e: SQLException) {
            throw ConfigException(tr("Die Datenbank ist nicht lesbar (${e.message}). Ist sie beschädigt, zeigt „lauftakt wiederherstellen“ die vorhandenen Kopien.", "The database cannot be read (${e.message}). If it is damaged, “lauftakt wiederherstellen” lists the existing copies."))
        }
        try {
            migrate(directory)
        } catch (e: Exception) {
            connection.close()
            throw e
        }
    }

    private fun open(file: Path): Connection = SQLiteConfig().apply {
        enforceForeignKeys(true)
        setJournalMode(SQLiteConfig.JournalMode.WAL)
        setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE)
        // Der Befehl zum Zurücksetzen des Passworts greift neben dem laufenden Server zu.
        busyTimeout = 5000
    }.createConnection("jdbc:sqlite:$file")

    /** Alles oder nichts: Bei einem Fehler bleibt die Datenbank, wie sie war. */
    fun <T> transaction(block: Connection.() -> T): T = lock.withLock {
        connection.autoCommit = false
        try {
            connection.block().also { connection.commit() }
        } catch (e: Throwable) {
            connection.rollback()
            throw e
        } finally {
            connection.autoCommit = true
        }
    }

    /** Vollständige Kopie zu einem Zeitpunkt, auch während der Server läuft. */
    fun copyTo(file: Path) = lock.withLock { Backup.copy(connection, file) }

    override fun close() = lock.withLock { connection.close() }

    private fun migrate(directory: Path) {
        val version = connection.query("PRAGMA user_version") { it.getInt(1) }.single()
        if (version > MIGRATIONS.size) {
            throw ConfigException(tr("Die Datenbank stammt von einer neueren Version des Servers. Bitte den Server aktualisieren.", "The database comes from a newer version of the server. Please update the server."))
        }
        if (version == MIGRATIONS.size) return
        if (version > 0) {
            val copy = Backup.folder(directory).resolve("before-migration-$version.db")
            Backup.copy(connection, copy)
            LoggerFactory.getLogger(javaClass).info("Datenbank vor der Umstellung gesichert: {}", copy)
        }
        transaction {
            for (step in MIGRATIONS.drop(version)) for (sql in step) update(sql)
            update("PRAGMA user_version = ${MIGRATIONS.size}")
        }
    }

    companion object {
        /** Jede Version ein Eintrag. Veröffentlichte Einträge nie ändern, nur neue anhängen. */
        internal val MIGRATIONS = listOf(
            listOf(
                """CREATE TABLE users (
                    id INTEGER PRIMARY KEY,
                    name TEXT NOT NULL UNIQUE,
                    role TEXT NOT NULL CHECK (role IN ('user', 'admin')),
                    password_hash TEXT,
                    timezone TEXT NOT NULL,
                    locked INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL
                ) STRICT""",
                """CREATE TABLE sessions (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    token_hash TEXT NOT NULL UNIQUE,
                    device TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    last_seen INTEGER NOT NULL,
                    expires_at INTEGER NOT NULL
                ) STRICT""",
                "CREATE INDEX sessions_by_user ON sessions(user_id)",
            ),
            listOf(
                // id ist der Startzeitpunkt in Millisekunden, wie in der App. Die Aufzeichnung selbst liegt als Datei daneben.
                """CREATE TABLE runs (
                    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    id INTEGER NOT NULL,
                    summary TEXT NOT NULL,
                    summary_version INTEGER NOT NULL,
                    from_garmin INTEGER NOT NULL,
                    rating TEXT,
                    imported_at INTEGER NOT NULL,
                    PRIMARY KEY (user_id, id)
                ) STRICT, WITHOUT ROWID""",
            ),
            listOf(
                "ALTER TABLE users ADD COLUMN last_seen INTEGER",
                "UPDATE users SET last_seen = (SELECT MAX(last_seen) FROM sessions WHERE user_id = users.id)",
                // Nur bestätigte Adressen.
                "ALTER TABLE users ADD COLUMN email TEXT",
                "CREATE UNIQUE INDEX users_by_email ON users(email)",
                "ALTER TABLE sessions ADD COLUMN oidc INTEGER NOT NULL DEFAULT 0",
                // Konto beim Anbieter, etwa Authentik. Höchstens eines je Nutzer.
                """CREATE TABLE identities (
                    issuer TEXT NOT NULL,
                    subject TEXT NOT NULL,
                    user_id INTEGER NOT NULL UNIQUE REFERENCES users(id) ON DELETE CASCADE,
                    PRIMARY KEY (issuer, subject)
                ) STRICT, WITHOUT ROWID""",
                """CREATE TABLE invites (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    token_hash TEXT NOT NULL UNIQUE,
                    -- null bei der Registrierung
                    created_by INTEGER REFERENCES users(id) ON DELETE CASCADE,
                    -- Empfänger des Links; wer ihn öffnet, hat die Adresse damit bestätigt
                    email TEXT,
                    created_at INTEGER NOT NULL,
                    expires_at INTEGER NOT NULL
                ) STRICT""",
                """CREATE TABLE mail_tokens (
                    token_hash TEXT PRIMARY KEY,
                    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    purpose TEXT NOT NULL CHECK (purpose IN ('password', 'email')),
                    email TEXT NOT NULL,
                    expires_at INTEGER NOT NULL
                ) STRICT, WITHOUT ROWID""",
                "CREATE TABLE admin_log (id INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER NOT NULL, actor TEXT NOT NULL, action TEXT NOT NULL) STRICT",
                "CREATE TABLE settings (name TEXT PRIMARY KEY, value TEXT NOT NULL) STRICT, WITHOUT ROWID",
            ),
            listOf(
                // Schlüssel der App: gelten länger und nur für den Abgleich.
                "ALTER TABLE sessions ADD COLUMN app INTEGER NOT NULL DEFAULT 0",
                // Daran erkennt die App, was schon hier ist. Ältere Zeilen ergänzt RunStore.refresh.
                "ALTER TABLE runs ADD COLUMN csv_hash TEXT",
            ),
            listOf(
                // Im Papierkorb seit; danach bleibt nur die Löschmarke in removed.
                "ALTER TABLE runs ADD COLUMN deleted_at INTEGER",
                // Letzte Änderung der Bewertung, null bei unbekannt.
                "ALTER TABLE runs ADD COLUMN rating_at INTEGER",
                """CREATE TABLE removed (
                    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    id INTEGER NOT NULL,
                    PRIMARY KEY (user_id, id)
                ) STRICT, WITHOUT ROWID""",
            ),
            listOf(
                // JSON wie in der App; report_at entscheidet, welcher Bericht der neuere ist.
                "ALTER TABLE runs ADD COLUMN weather TEXT",
                "ALTER TABLE runs ADD COLUMN report TEXT",
                "ALTER TABLE runs ADD COLUMN report_at INTEGER",
                // Ortsname nach Gegend (0,01 Grad), leer wo es keinen gibt. Gilt für alle Nutzer, damit jede Gegend nur eine Anfrage braucht.
                "CREATE TABLE places (cell TEXT PRIMARY KEY, name TEXT NOT NULL) STRICT, WITHOUT ROWID",
                // Zieltempo, Schrittfrequenz und Ziel, siehe Training in handy/kern.
                """CREATE TABLE training (
                    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    name TEXT NOT NULL,
                    value TEXT NOT NULL,
                    changed_at INTEGER NOT NULL,
                    PRIMARY KEY (user_id, name)
                ) STRICT, WITHOUT ROWID""",
            ),
            listOf(
                // Läufe, die jeder mit dem Link sehen darf.
                """CREATE TABLE shares (
                    user_id INTEGER NOT NULL,
                    run_id INTEGER NOT NULL,
                    token TEXT NOT NULL UNIQUE,
                    hide_ends INTEGER NOT NULL,
                    created_at INTEGER NOT NULL,
                    PRIMARY KEY (user_id, run_id),
                    FOREIGN KEY (user_id, run_id) REFERENCES runs(user_id, id) ON DELETE CASCADE
                ) STRICT, WITHOUT ROWID""",
            ),
            listOf(
                // Schuhe und zu welchen Läufen sie gehören, siehe ShoeBox in handy/kern.
                """CREATE TABLE shoes (
                    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    name TEXT NOT NULL,
                    value TEXT NOT NULL,
                    changed_at INTEGER NOT NULL,
                    PRIMARY KEY (user_id, name)
                ) STRICT, WITHOUT ROWID""",
            ),
            listOf(
                // Echter Name, leer ohne Angabe. Zum Anmelden dient weiter name.
                "ALTER TABLE users ADD COLUMN first_name TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE users ADD COLUMN last_name TEXT NOT NULL DEFAULT ''",
            ),
            listOf(
                // JPEG, siehe Pictures. Eigene Tabelle, damit Abfragen der Konten es nicht mitladen.
                """CREATE TABLE pictures (
                    user_id INTEGER PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
                    image BLOB NOT NULL
                ) STRICT""",
                "ALTER TABLE users ADD COLUMN picture_at INTEGER",
            ),
            listOf(
                // Eigener Name eines Laufs, leer heißt automatisch. title_at ist die letzte Änderung.
                "ALTER TABLE runs ADD COLUMN title TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE runs ADD COLUMN title_at INTEGER NOT NULL DEFAULT 0",
            ),
            listOf(
                // Datenschutz, siehe Privacy in handy/kern. Bestehende Konten beginnen mit der strengsten Einstellung.
                "ALTER TABLE users ADD COLUMN run_audience TEXT NOT NULL DEFAULT 'me' CHECK (run_audience IN ('everyone', 'followers', 'me'))",
                "ALTER TABLE users ADD COLUMN open_account INTEGER NOT NULL DEFAULT 0",
                // Wer wem folgt; accepted = 0 ist eine offene Anfrage.
                """CREATE TABLE follows (
                    follower_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    followed_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    accepted INTEGER NOT NULL,
                    created_at INTEGER NOT NULL,
                    PRIMARY KEY (follower_id, followed_id),
                    CHECK (follower_id <> followed_id)
                ) STRICT, WITHOUT ROWID""",
                "CREATE INDEX follows_by_followed ON follows(followed_id)",
            ),
            listOf(
                // Wer das Profilbild sehen darf. Bisher war es immer nur der Nutzer selbst.
                "ALTER TABLE users ADD COLUMN picture_audience TEXT NOT NULL DEFAULT 'me' CHECK (picture_audience IN ('everyone', 'followers', 'me'))",
                // Wie das Konto von Anfragen zum Folgen erfährt, und in welcher Sprache Mails dazu sein sollen (leer: LAUFTAKT_LANGUAGE).
                "ALTER TABLE users ADD COLUMN follow_notice TEXT NOT NULL DEFAULT 'app' CHECK (follow_notice IN ('off', 'app', 'email', 'both'))",
                "ALTER TABLE users ADD COLUMN language TEXT",
            ),
            listOf(
                // Kurzer Text im Profil und wer ihn lesen darf.
                "ALTER TABLE users ADD COLUMN bio TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE users ADD COLUMN bio_audience TEXT NOT NULL DEFAULT 'me' CHECK (bio_audience IN ('everyone', 'followers', 'me'))",
            ),
            listOf(
                // Wem (user_id) ein Lauf von owner_id gefällt.
                """CREATE TABLE likes (
                    owner_id INTEGER NOT NULL,
                    run_id INTEGER NOT NULL,
                    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    created_at INTEGER NOT NULL,
                    PRIMARY KEY (owner_id, run_id, user_id),
                    FOREIGN KEY (owner_id, run_id) REFERENCES runs(user_id, id) ON DELETE CASCADE,
                    CHECK (owner_id <> user_id)
                ) STRICT, WITHOUT ROWID""",
                "CREATE INDEX likes_by_user ON likes(user_id)",
            ),
        )
    }
}

/** Führt eine Anweisung aus und liefert die Zahl geänderter Zeilen. Werte nur über [args], nie im Text. */
fun Connection.update(sql: String, vararg args: Any?): Int = prepareStatement(sql).use { statement ->
    args.forEachIndexed { i, value -> statement.setObject(i + 1, value) }
    statement.execute()
    statement.updateCount
}

fun <T> Connection.query(sql: String, vararg args: Any?, read: (ResultSet) -> T): List<T> = prepareStatement(sql).use { statement ->
    args.forEachIndexed { i, value -> statement.setObject(i + 1, value) }
    statement.executeQuery().use { rows -> buildList { while (rows.next()) add(read(rows)) } }
}
