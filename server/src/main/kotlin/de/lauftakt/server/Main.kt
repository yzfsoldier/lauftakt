package de.lauftakt.server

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
        when {
            args.isEmpty() -> serve(Config.fromEnvironment())
            args.size == 2 && args[0] == "passwort" -> resetPassword(args[1])
            args.toList() == listOf("passwort-anmeldung", "an") -> enablePasswords()
            args.toList() == listOf("sicherung") -> Database(Config.dataFolder()).use { println("Gesichert: ${Backup(it, Config.dataFolder()).create().fileName}") }
            args.toList() == listOf("wiederherstellen") -> listBackups(Config.dataFolder())
            args.size == 2 && args[0] == "wiederherstellen" -> restore(Config.dataFolder(), args[1])
            else -> throw ConfigException("Aufruf: lauftakt [passwort NAME | passwort-anmeldung an | sicherung | wiederherstellen [NAME | abbrechen]]")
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
        log.info("Noch kein Konto vorhanden. Zum Einrichten {} öffnen und diesen Code eingeben: {}", config.origin, setupCode)
    }
    log.info("Lauftakt-Server {} für {} auf Port {}", VERSION, config.origin, config.port)
    // Beim Start und danach zweimal am Tag.
    Executors.newSingleThreadScheduledExecutor { Thread(it, "papierkorb").apply { isDaemon = true } }.scheduleWithFixedDelay({
        try { runs.purgeOld() } catch (e: Exception) { log.warn("Papierkorb nicht geleert", e) }
    }, 0, 12, TimeUnit.HOURS)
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
    if (copies.isEmpty()) throw ConfigException("Es gibt noch keine Kopie der Datenbank.")
    println("Vorhandene Kopien, Zeiten in UTC:")
    for (file in copies) {
        val content = try {
            Backup.open(file) {
                fun count(table: String) = if (query("SELECT 1 FROM sqlite_master WHERE name = ?", table) {}.isEmpty()) 0 else query("SELECT count(*) FROM $table") { it.getInt(1) }.single()
                "Konten: ${count("users")}, Läufe: ${count("runs")}"
            }
        } catch (e: IOException) {
            "nicht verwendbar"
        }
        println("  ${file.fileName}  ${Files.getLastModifiedTime(file).toInstant().toString().take(16).replace('T', ' ')}  $content")
    }
    println("Zurückspielen: lauftakt wiederherstellen NAME, danach den Container neu starten.")
}

private fun restore(data: Path, name: String) {
    if (name == "abbrechen") {
        println(if (Restoration.cancel(data)) "Abgebrochen, es bleibt alles, wie es ist." else "Es war nichts vorgemerkt.")
        return
    }
    Restoration.request(data, name)
    println("$name ist geprüft und vorgemerkt. Beim nächsten Start des Containers ersetzt sie die Datenbank.")
    println("Die jetzige Datenbank bleibt unter „sicherung“ erhalten, alle Geräte müssen sich neu anmelden.")
    println("Doch nicht? lauftakt wiederherstellen abbrechen")
}

private fun resetPassword(name: String) {
    val config = Config.fromEnvironment()
    val password = Database(config.data).use { Accounts(it).resetPassword(name) }
        ?: throw ConfigException("Ein Konto mit dem Namen „$name“ gibt es nicht.")
    println("Neues Passwort: $password")
    println("Alle Geräte dieses Kontos sind abgemeldet. Bitte das Passwort nach dem Anmelden ändern.")
}

/** Falls Authentik ausfällt, während die Anmeldung mit Passwort ausgeschaltet ist. */
private fun enablePasswords() {
    Database(Config.fromEnvironment().data).use { Administration(it).setPasswordLogin("Befehl im Container", true) }
    println("Die Anmeldung mit Passwort ist wieder eingeschaltet.")
}
