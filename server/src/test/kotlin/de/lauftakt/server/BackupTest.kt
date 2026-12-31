package de.lauftakt.server

import de.lauftakt.FitSamples
import de.lauftakt.RunSamples
import de.lauftakt.rating.Feeling
import de.lauftakt.rating.RunRating
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class BackupTest {
    @get:Rule val folder = TemporaryFolder()
    private val data by lazy { folder.root.toPath().resolve("daten") }
    private val copies get() = Backup.all(data).map { it.fileName.toString() }

    private class TestClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = this
        override fun instant() = now
    }

    /** Wie ein Start des Servers. */
    private fun <T> start(block: (Database, RunStore) -> T): T {
        val restoration = Restoration.prepare(data)
        return Database(data).use { db ->
            val runs = RunStore(db, data)
            restoration?.finish(db, runs)
            runs.refresh()
            runs.purgeOld()
            block(db, runs)
        }
    }

    private fun Database.user(name: String) = Accounts(this).createUser(name, "nur zum testen", "Europe/Berlin", Role.USER)
    private fun RunStore.add(user: User, csv: String) = import(user.id, folder.newFile().toPath().also { Files.writeString(it, csv) })
    private fun RunStore.ids(user: User) = list(user.id).map { it.summary.startedAtMs }
    private fun backup(db: Database) = Backup(db, data).create().fileName.toString()
    private fun csv(user: User, id: Long): Path = data.resolve("laeufe/${user.id}/$id.csv.gz")

    @Test fun oneCopyEachNightAndTheOldestLeave() = start { db, _ ->
        val clock = TestClock(Instant.parse("2026-12-01T12:00:00Z"))
        val backup = Backup(db, data, clock)
        assertNull(Backup.last(data))
        assertNotNull("sofort, wenn es noch keine gibt", backup.createIfDue())
        assertNull(backup.createIfDue())
        clock.now = Instant.parse("2026-12-02T02:59:00Z")
        assertNull("noch nicht drei Uhr", backup.createIfDue())
        clock.now = Instant.parse("2026-12-02T03:00:00Z")
        assertNotNull(backup.createIfDue())
        assertNull(backup.createIfDue())
        assertEquals(clock.millis(), Backup.last(data))
        Files.writeString(data.resolve("sicherung/vor-umstellung-1.db"), "bleibt")
        repeat(20) {
            clock.now = clock.now.plusSeconds(86_400)
            assertNotNull(backup.createIfDue())
        }
        val daily = copies.filter { it.startsWith("lauftakt-") }
        assertEquals(Backup.KEEP, daily.size)
        assertEquals("lauftakt-2026-12-09.db" to "lauftakt-2026-12-22.db", daily.min() to daily.max())
        assertTrue("vor-umstellung-1.db" in copies)
        assertFalse(Files.exists(data.resolve("sicherung/neu.tmp")))
        val file = data.resolve("sicherung/${daily.max()}")
        if (Backup.posix(file)) assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
    }

    @Test fun lostDatabaseComesBackWithNewerRuns() {
        lateinit var anna: User
        val fitId = start { db, runs ->
            anna = db.user("anna")
            runs.add(anna, RunSamples.file(900, 1_000_000))
            runs.rate(anna.id, 1_000_000, RunRating(7, Feeling.GOOD, "").toJson())
            Accounts(db).startSession(anna, "Handy")
            backup(db)
            // Nach der Kopie: ein Lauf der App und einer aus einer FIT-Datei.
            runs.add(anna, RunSamples.file(900, 9_000_000))
            runs.import(anna.id, folder.newFile().toPath().also { Files.write(it, FitSamples.fit()) })
            runs.ids(anna).max()
        }
        val rating = Backup.open(Backup.all(data).last()) { query("SELECT rating FROM runs") { it.getString(1) } }.single()
        listOf("", "-wal", "-shm").forEach { Files.deleteIfExists(data.resolve("lauftakt.db$it")) }
        Restoration.request(data, copies.single())
        start { db, runs ->
            assertEquals(listOf(fitId, 9_000_000, 1_000_000), runs.ids(anna))
            assertTrue("weiter als FIT-Lauf erkannt", runs.find(anna.id, fitId)!!.fromGarmin)
            assertFalse(runs.find(anna.id, 9_000_000)!!.fromGarmin)
            assertNotNull(runs.load(anna.id, 9_000_000))
            assertEquals(listOf(rating), db.transaction { query("SELECT rating FROM runs WHERE id = 1000000") { it.getString(1) } })
            assertEquals("alte Anmeldungen gelten nicht mehr", 0, db.transaction { query("SELECT count(*) FROM sessions") { it.getInt(1) } }.single())
            assertTrue(Administration(db).log().first().action.contains("wiederhergestellt"))
        }
        assertNull("nur einmal", Restoration.prepare(data))
    }

    @Test fun damagedDatabaseIsReplacedAndKept() {
        lateinit var anna: User
        start { db, runs ->
            anna = db.user("anna")
            runs.add(anna, RunSamples.file(900, 1_000_000))
            backup(db)
        }
        Files.write(data.resolve("lauftakt.db"), ByteArray(8192) { 7 })
        assertTrue(assertThrows(ConfigException::class.java) { Database(data) }.message!!.contains("lauftakt wiederherstellen"))
        Restoration.request(data, copies.single())
        start { _, runs -> assertEquals(listOf(1_000_000L), runs.ids(anna)) }
        assertEquals(1, copies.count { it.startsWith("vor-wiederherstellung-") })
    }

    @Test fun everyInterruptionIsContinued() {
        lateinit var anna: User
        val name = start { db, runs ->
            anna = db.user("anna")
            runs.add(anna, RunSamples.file(900, 1_000_000))
            backup(db).also { db.user("neuer") }
        }
        Restoration.request(data, name)
        // Abbruch nach dem Tausch, vor finish: Der zweite Versuch darf die alte Datenbank nicht überschreiben.
        assertNotNull(Restoration.prepare(data))
        assertNotNull(Restoration.prepare(data))
        val old = Backup.all(data).single { it.fileName.toString().startsWith("vor-") }
        assertEquals(2, Backup.open(old) { query("SELECT count(*) FROM users") { it.getInt(1) } }.single())
        // Abbruch mitten im Tausch: Die alte ist schon weg, die neue noch nicht da.
        Files.delete(data.resolve("lauftakt.db"))
        start { db, runs ->
            assertEquals(1, db.transaction { query("SELECT count(*) FROM users") { it.getInt(1) } }.single())
            assertEquals(listOf(1_000_000L), runs.ids(anna))
        }
        assertEquals(2, Backup.open(old) { query("SELECT count(*) FROM users") { it.getInt(1) } }.single())
        assertFalse(Files.exists(data.resolve("lauftakt.db.neu")))
    }

    @Test fun runsNeverReachAnotherAccount() {
        lateinit var anna: User
        start { db, runs ->
            anna = db.user("anna")
            runs.add(anna, RunSamples.file(900, 1_000_000))
            backup(db)
            runs.add(db.user("bert"), RunSamples.file(900, 2_000_000))
        }
        Restoration.request(data, copies.single())
        start { db, runs ->
            // Bekommt dieselbe Nummer wie bert.
            val clara = db.user("clara")
            assertEquals(anna.id + 1, clara.id)
            assertEquals(emptyList<Long>(), runs.ids(clara))
            assertEquals(0, runs.reconcile().added)
            assertEquals(listOf(1_000_000L), runs.ids(anna))
        }
        val aside = data.resolve("sicherung").toFile().listFiles()!!.single { it.name.startsWith("laeufe-ohne-konto-") }
        assertTrue(aside.resolve("${anna.id + 1}/2000000.csv.gz").exists())
    }

    @Test fun rowsWithoutFileLeaveWithoutDeletionMarkAndTrashStartsAnew() {
        lateinit var anna: User
        start { db, runs ->
            anna = db.user("anna")
            for (id in listOf(1_000_000L, 5_000_000L)) runs.add(anna, RunSamples.file(900, id))
            // Lag beim Anlegen der Kopie schon ewig im Papierkorb und wurde danach zurückgeholt.
            db.transaction { update("UPDATE runs SET deleted_at = 1 WHERE id = 5000000") }
            backup(db)
            runs.restore(anna.id, 5_000_000)
        }
        Files.delete(csv(anna, 1_000_000))
        Restoration.request(data, copies.single())
        start { _, runs ->
            assertEquals(emptyList<Long>(), runs.ids(anna))
            assertEquals("ein Handy darf ihn nicht löschen", listOf(5_000_000L), runs.deleted(anna.id))
            assertTrue(Files.exists(csv(anna, 5_000_000)))
            assertTrue(runs.restore(anna.id, 5_000_000))
        }
    }

    @Test fun unusableCopiesAreRefused() {
        start { db, _ -> db.user("anna"); backup(db) }
        val good = copies.single()
        val folder = data.resolve("sicherung")
        Files.writeString(folder.resolve("kaputt.db"), "keine Datenbank, aber lang genug, um eine sein zu wollen".repeat(20))
        java.sql.DriverManager.getConnection("jdbc:sqlite:${folder.resolve("neuer.db")}").use { it.update("PRAGMA user_version = 999") }
        for (name in listOf("kaputt.db", "neuer.db", "fehlt.db", "../lauftakt.db")) assertThrows(name, ConfigException::class.java) { Restoration.request(data, name) }
        assertNull(Restoration.prepare(data))
        // Erst nach dem Vormerken beschädigt: Es bleibt bei den vorhandenen Daten.
        Restoration.request(data, good)
        Files.writeString(folder.resolve(good), "kaputt")
        start { db, _ -> assertTrue(Accounts(db).hasUsers()) }
        assertFalse(Restoration.cancel(data))
    }
}
