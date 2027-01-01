package de.lauftakt.server

import de.lauftakt.tr
import de.lauftakt.Lang
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Ohne Argumente startet der Server; die Befehle für den Notfall gehen auch neben dem laufenden Server. */
fun main(args: Array<String>) {
    try {
        Lang.default = Config.language(System.getenv())
        when {
            args.isEmpty() -> serve(Config.fromEnvironment())
            args.size == 2 && args[0] == "passwort" -> resetPassword(args[1])
            args.toList() == listOf("passwort-anmeldung", "an") -> enablePasswords()
            args.toList() == listOf("sicherung") -> Database(Config.dataFolder()).use { println(tr("Gesichert: ${Backup(it, Config.dataFolder()).create().fileName}", "Backed up: ${Backup(it, Config.dataFolder()).create().fileName}")) }
            args.toList() == listOf("wiederherstellen") -> listBackups(Config.dataFolder())
            args.size == 2 && args[0] == "wiederherstellen" -> restore(Config.dataFolder(), args[1])
            else -> throw ConfigException(tr("Aufruf: lauftakt [passwort NAME | passwort-anmeldung an | sicherung | wiederherstellen [NAME | abbrechen]]", "Usage: lauftakt [passwort NAME | passwort-anmeldung an | sicherung | wiederherstellen [NAME | abbrechen]]\n  passwort: set a new password, passwort-anmeldung an: allow passwords again,\n  sicherung: back up now, wiederherstellen: restore a copy, abbrechen: cancel that"))
        }
    } catch (e: ConfigException) {
        System.err.println(e.message)
        exitProcess(1)
    }
}

private fun serve(config: Config) {
    val log = LoggerFactory.getLogger("de.lauftakt.server.Main")
    val restoration = Restoration.prepare(config.data)
    val db = Database(config.data)
    val accounts = Accounts(db)
    val administration = Administration(db)
    val runs = RunStore(db, config.data)
    restoration?.finish(db, runs)
    runs.refresh()
    val setupCode = Passwords.randomCode()
    if (!accounts.hasUsers()) {
        log.info("{} {}", tr("Noch kein Konto vorhanden. Zum Einrichten ${config.origin} öffnen und diesen Code eingeben:", "There is no account yet. To set up the server, open ${config.origin} and enter this code:"), setupCode)
    }
    log.info("Lauftakt-Server {} für {} auf Port {}", VERSION, config.origin, config.port)
    // Beim Start und danach stündlich.
    val shares = Shares(db)
    Executors.newSingleThreadScheduledExecutor { Thread(it, "papierkorb").apply { isDaemon = true } }.scheduleWithFixedDelay({
        try { runs.purgeOld() } catch (e: Exception) { log.warn("Papierkorb nicht geleert", e) }
        try { shares.purgeOld() } catch (e: Exception) { log.warn("Abgelaufene Links nicht gelöscht", e) }
    }, 0, 1, TimeUnit.HOURS)
    val backup = Backup(db, config.data)
    Executors.newSingleThreadScheduledExecutor { Thread(it, "sicherung").apply { isDaemon = true } }.scheduleWithFixedDelay({
        try { backup.createIfDue() } catch (e: Exception) { log.error("Datenbank nicht gesichert", e) }
    }, 0, 30, TimeUnit.MINUTES)
    embeddedServer(Netty, port = config.port) {
        monitor.subscribe(ApplicationStopped) { db.close() }
        lauftakt(config, accounts, administration, Recovery(db), runs, setupCode)
    }.start(wait = true)
}

private fun listBackups(data: Path) {
    val copies = Backup.all(data)
    if (copies.isEmpty()) throw ConfigException(tr("Es gibt noch keine Kopie der Datenbank.", "There is no copy of the database yet."))
    println(tr("Vorhandene Kopien, Zeiten in UTC:", "Existing copies, times in UTC:"))
    for (file in copies) {
        val content = try {
            Backup.open(file) {
                fun count(table: String) = if (query("SELECT 1 FROM sqlite_master WHERE name = ?", table) {}.isEmpty()) 0 else query("SELECT count(*) FROM $table") { it.getInt(1) }.single()
                tr("Konten: ${count("users")}, Läufe: ${count("runs")}", "Accounts: ${count("users")}, runs: ${count("runs")}")
            }
        } catch (e: IOException) {
            tr("nicht verwendbar", "not usable")
        }
        println("  ${file.fileName}  ${Files.getLastModifiedTime(file).toInstant().toString().take(16).replace('T', ' ')}  $content")
    }
    println(tr("Zurückspielen: lauftakt wiederherstellen NAME, danach den Container neu starten.", "To restore: lauftakt wiederherstellen NAME, then restart the container."))
}

private fun restore(data: Path, name: String) {
    if (name == "abbrechen") {
        println(if (Restoration.cancel(data)) tr("Abgebrochen, es bleibt alles, wie es ist.", "Cancelled, everything stays as it is.") else tr("Es war nichts vorgemerkt.", "Nothing was scheduled."))
        return
    }
    Restoration.request(data, name)
    println(tr("$name ist geprüft und vorgemerkt. Beim nächsten Start des Containers ersetzt sie die Datenbank.", "$name has been checked and scheduled. It replaces the database the next time the container starts."))
    println(tr("Die jetzige Datenbank bleibt unter „sicherung“ erhalten, alle Geräte müssen sich neu anmelden.", "The current database is kept in the folder “sicherung”, and all devices have to sign in again."))
    println(tr("Doch nicht? lauftakt wiederherstellen abbrechen", "Changed your mind? lauftakt wiederherstellen abbrechen"))
}

private fun resetPassword(name: String) {
    val config = Config.fromEnvironment()
    val password = Database(config.data).use { Accounts(it).resetPassword(name) }
        ?: throw ConfigException(tr("Ein Konto mit dem Namen „$name“ gibt es nicht.", "There is no account named “$name”."))
    println(tr("Neues Passwort: $password", "New password: $password"))
    println(tr("Alle Geräte dieses Kontos sind abgemeldet. Bitte das Passwort nach dem Anmelden ändern.", "All devices of this account have been signed out. Please change the password after signing in."))
}

/** Falls der Anbieter ausfällt, während die Anmeldung mit Passwort ausgeschaltet ist. */
private fun enablePasswords() {
    Database(Config.fromEnvironment().data).use { Administration(it).setPasswordLogin("Befehl im Container", true) }
    println(tr("Die Anmeldung mit Passwort ist wieder eingeschaltet.", "Signing in with a password is switched on again."))
}
