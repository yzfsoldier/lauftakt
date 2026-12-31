package de.lauftakt.server

import io.ktor.server.application.ApplicationStopped
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import org.slf4j.LoggerFactory
import kotlin.system.exitProcess

/** Ohne Argumente startet der Server; „passwort NAME“ vergibt ein neues Passwort, auch neben dem laufenden Server. */
fun main(args: Array<String>) {
    try {
        when {
            args.isEmpty() -> serve(Config.fromEnvironment())
            args.size == 2 && args[0] == "passwort" -> resetPassword(args[1])
            else -> throw ConfigException("Aufruf: lauftakt [passwort NAME]")
        }
    } catch (e: ConfigException) {
        System.err.println(e.message)
        exitProcess(1)
    }
}

private fun serve(config: Config) {
    val log = LoggerFactory.getLogger("de.lauftakt.server.Main")
    val db = Database(config.data)
    val accounts = Accounts(db)
    val runs = RunStore(db, config.data)
    runs.refresh()
    val setupCode = Passwords.randomCode()
    if (!accounts.hasUsers()) {
        log.info("Noch kein Konto vorhanden. Zum Einrichten {} öffnen und diesen Code eingeben: {}", config.origin, setupCode)
    }
    log.info("Lauftakt-Server {} für {} auf Port {}", VERSION, config.origin, config.port)
    embeddedServer(Netty, port = config.port) {
        monitor.subscribe(ApplicationStopped) { db.close() }
        lauftakt(config, accounts, runs, setupCode)
    }.start(wait = true)
}

private fun resetPassword(name: String) {
    val config = Config.fromEnvironment()
    val password = Database(config.data).use { Accounts(it).resetPassword(name) }
        ?: throw ConfigException("Ein Konto mit dem Namen „$name“ gibt es nicht.")
    println("Neues Passwort: $password")
    println("Alle Geräte dieses Kontos sind abgemeldet. Bitte das Passwort nach dem Anmelden ändern.")
}
