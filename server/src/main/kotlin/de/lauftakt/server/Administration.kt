package de.lauftakt.server

import de.lauftakt.tr
import java.sql.Connection
import java.time.Clock
import java.time.Duration

data class ManagedUser(
    val user: User, val locked: Boolean, val createdAt: Long, val lastSeen: Long?, val devices: Int, val hasPassword: Boolean, val linked: Boolean, val email: String?,
)

data class Invite(val id: Long, val createdBy: String, val expiresAt: Long, val email: String?)

data class LogEntry(val at: Long, val actor: String, val action: String)

/** Verwaltung der Konten durch Admins, Einladungen und Verknüpfungen mit dem Anbieter. Jede Änderung steht im Protokoll. */
class Administration(private val db: Database, private val clock: Clock = Clock.systemUTC()) {
    fun users(): List<ManagedUser> = db.transaction {
        query(
            """SELECT id, name, role, timezone, locked, created_at, last_seen, password_hash IS NOT NULL,
                      (SELECT COUNT(*) FROM sessions WHERE user_id = users.id AND expires_at > ?),
                      EXISTS (SELECT 1 FROM identities WHERE user_id = users.id), email, first_name, last_name, picture_at, run_audience, open_account, picture_audience, bio, bio_audience
               FROM users ORDER BY name""", clock.millis(),
        ) {
            val lastSeen = it.getLong(7).takeUnless { _ -> it.wasNull() }
            ManagedUser(Accounts.user(it), it.getInt(5) != 0, it.getLong(6), lastSeen, it.getInt(9), it.getInt(8) != 0, it.getInt(10) != 0, it.getString(11))
        }
    }

    /** Liefert das Passwort, das der Admin weitergibt. */
    fun createUser(admin: User, name: String): String {
        val password = Passwords.randomCode()
        Accounts.checkNew(name, password, admin.timezone)
        val hash = Passwords.hash(password)
        db.transaction {
            val user = insertUser(name, Role.USER, hash, admin.timezone, clock.millis())
            log(admin.name, "Konto „${user.name}“ angelegt")
        }
        return password
    }

    fun setLocked(admin: User, id: Long, locked: Boolean) = change(admin, id) { target ->
        update("UPDATE users SET locked = ? WHERE id = ?", if (locked) 1 else 0, id)
        if (locked) disarm(id)
        log(admin.name, "Konto „${target.name}“ ${if (locked) "gesperrt" else "entsperrt"}")
    }

    fun setRole(admin: User, id: Long, role: Role) = change(admin, id) { target ->
        update("UPDATE users SET role = ? WHERE id = ?", role.name.lowercase(), id)
        if (role != Role.ADMIN) update("DELETE FROM invites WHERE created_by = ?", id)
        log(admin.name, "„${target.name}“ ist jetzt ${if (role == Role.ADMIN) "Admin" else "normaler Nutzer"}")
    }

    fun endSessions(admin: User, id: Long) = change(admin, id) { target ->
        update("DELETE FROM sessions WHERE user_id = ?", id)
        log(admin.name, "Alle Geräte von „${target.name}“ abgemeldet")
    }

    /** Beendet auch alle Sitzungen des Kontos. */
    fun resetPassword(admin: User, id: Long): String {
        val password = Passwords.randomCode()
        val hash = Passwords.hash(password)
        change(admin, id) { target ->
            update("UPDATE users SET password_hash = ? WHERE id = ?", hash, id)
            disarm(id, invites = false)
            log(admin.name, "Passwort von „${target.name}“ zurückgesetzt")
        }
        return password
    }

    /** Entfernt das Konto mit allem in der Datenbank; die Dateien löscht [RunStore.remove]. */
    fun delete(admin: User, id: Long) = change(admin, id) { target ->
        update("DELETE FROM users WHERE id = ?", id)
        log(admin.name, "Konto „${target.name}“ gelöscht")
    }

    /** Das eigene Konto. Wie bei [delete] löscht [RunStore.remove] die Dateien. */
    fun leave(user: User) = db.transaction {
        if (user.role == Role.ADMIN && isLastAdmin(user.id)) throw InvalidInput(tr("Du bist der einzige Admin. Mach zuerst jemand anderen zum Admin.", "You are the only admin. Make someone else an admin first."))
        update("DELETE FROM users WHERE id = ?", user.id)
        log(user.name, "Eigenes Konto gelöscht")
    }

    /** Gilt einmal und [INVITE_LIFETIME] lang. Liefert den Schlüssel, gespeichert wird nur sein Hash. */
    fun invite(admin: User, email: String? = null): String = db.transaction {
        requireAdmin(admin)
        if (email != null && isTaken(email)) throw InvalidInput(tr("Zu dieser Adresse gibt es schon ein Konto.", "There is already an account for this address."))
        insertInvite(admin.id, email, INVITE_LIFETIME).also { log(admin.name, if (email == null) "Einladung erstellt" else "Einladung an $email") }
    }

    /** Registrierung: Schlüssel für einen Link an [email]. Null, wenn es dazu schon ein Konto gibt. */
    fun register(email: String): String? = db.transaction {
        if (isTaken(email)) return@transaction null
        update("DELETE FROM invites WHERE created_by IS NULL AND email = ?", email)
        insertInvite(null, email, REGISTER_LIFETIME)
    }

    /** Registrierung ohne E-Mail. */
    fun register(name: String, password: String, timezone: String): User {
        Accounts.checkNew(name, password, timezone)
        val hash = Passwords.hash(password)
        return db.transaction { insertUser(name, Role.USER, hash, timezone, clock.millis()).also { log(it.name, "Konto selbst angelegt") } }
    }

    /** Wenn die Mail nicht hinausging. */
    fun dropInvite(token: String) = db.transaction { update("DELETE FROM invites WHERE token_hash = ?", Accounts.digest(token)) }

    private fun Connection.insertInvite(createdBy: Long?, email: String?, lifetime: Duration): String {
        val token = Passwords.randomToken()
        val now = clock.millis()
        update("DELETE FROM invites WHERE expires_at <= ?", now)
        update(
            "INSERT INTO invites (token_hash, created_by, email, created_at, expires_at) VALUES (?, ?, ?, ?, ?)",
            Accounts.digest(token), createdBy, email, now, now + lifetime.toMillis(),
        )
        return token
    }

    fun invites(): List<Invite> = db.transaction {
        query(
            "SELECT i.id, COALESCE(NULLIF(u.first_name, ''), u.name), i.expires_at, i.email FROM invites i JOIN users u ON u.id = i.created_by WHERE i.expires_at > ? ORDER BY i.id DESC", clock.millis(),
        ) { Invite(it.getLong(1), it.getString(2), it.getLong(3), it.getString(4)) }
    }

    fun revokeInvite(admin: User, id: Long): Boolean = db.transaction {
        (update("DELETE FROM invites WHERE id = ?", id) > 0).also { if (it) log(admin.name, "Einladung zurückgezogen") }
    }

    fun isInvite(token: String): Boolean = db.transaction { findInvite(token) != null }

    /** Null, wenn die Einladung nicht (mehr) gilt. */
    fun acceptInvite(token: String, name: String, password: String, timezone: String): User? {
        Accounts.checkNew(name, password, timezone)
        if (!isInvite(token)) return null
        val hash = Passwords.hash(password)
        return db.transaction {
            val (id, email, registered) = findInvite(token) ?: return@transaction null
            if (email != null && isTaken(email)) throw InvalidInput(tr("Zu dieser Adresse gibt es schon ein Konto.", "There is already an account for this address."))
            val user = insertUser(name, Role.USER, hash, timezone, clock.millis())
            if (email != null) update("UPDATE users SET email = ? WHERE id = ?", email, user.id)
            update("DELETE FROM invites WHERE id = ?", id)
            log(user.name, if (registered) "Konto selbst angelegt" else "Konto über eine Einladung angelegt")
            user
        }
    }

    /**
     * Konto zu einer Anmeldung beim Anbieter. Zugeordnet wird nur über dessen feste Kennung, nie über Name oder
     * E-Mail-Adresse, sonst könnte jemand ein fremdes Konto übernehmen.
     */
    fun enter(person: Person, timezone: String, adminGroup: String?, createUsers: Boolean): User = db.transaction {
        val found = query(
            """SELECT u.id, u.name, u.role, u.timezone, u.locked, u.first_name, u.last_name, u.picture_at, u.run_audience, u.open_account, u.picture_audience, u.bio, u.bio_audience FROM identities i JOIN users u ON u.id = i.user_id
               WHERE i.issuer = ? AND i.subject = ?""", person.issuer, person.subject,
        ) { Accounts.user(it) to (it.getInt(5) != 0) }.singleOrNull()
        if (found?.second == true) throw OidcException(OidcProblem.LOCKED)
        // Fehlt die Angabe ganz, bleibt die Rolle, wie sie ist.
        val role = if (adminGroup == null || person.groups == null) null else if (adminGroup in person.groups) Role.ADMIN else Role.USER
        val user = found?.first
        if (user != null) {
            if (role == null || role == user.role || role == Role.USER && isLastAdmin(user.id)) return@transaction user
            update("UPDATE users SET role = ? WHERE id = ?", role.name.lowercase(), user.id)
            if (role == Role.USER) update("DELETE FROM invites WHERE created_by = ?", user.id)
            log(PROVIDER, "„${user.name}“ ist jetzt ${if (role == Role.ADMIN) "Admin" else "normaler Nutzer"}")
            return@transaction user.copy(role = role)
        }
        // Das erste Konto braucht den Einrichtungscode.
        if (!createUsers || query("SELECT 1 FROM users LIMIT 1") {}.isEmpty()) throw OidcException(OidcProblem.NO_ACCOUNT)
        val new = insertUser(freeName(person.name), role ?: Role.USER, null, timezone, clock.millis())
        update("INSERT INTO identities (issuer, subject, user_id) VALUES (?, ?, ?)", person.issuer, person.subject, new.id)
        log(PROVIDER, "Konto „${new.name}“ bei der ersten Anmeldung angelegt")
        new
    }

    fun link(user: User, person: Person) = db.transaction {
        if (query("SELECT 1 FROM identities WHERE user_id = ? OR (issuer = ? AND subject = ?)", user.id, person.issuer, person.subject) {}.isNotEmpty()) {
            throw OidcException(OidcProblem.TAKEN)
        }
        update("INSERT INTO identities (issuer, subject, user_id) VALUES (?, ?, ?)", person.issuer, person.subject, user.id)
    }

    fun unlink(user: User) = db.transaction { update("DELETE FROM identities WHERE user_id = ?", user.id) > 0 }

    fun isLinked(user: User): Boolean = db.transaction { query("SELECT 1 FROM identities WHERE user_id = ?", user.id) {}.isNotEmpty() }

    /** Wirkt nur, solange ein Anbieter eingerichtet ist, siehe [lauftakt]. */
    val passwordLogin: Boolean
        get() = db.transaction { query("SELECT value FROM settings WHERE name = 'password_login'") { it.getString(1) }.singleOrNull() != "off" }

    fun setPasswordLogin(actor: String, on: Boolean) = db.transaction {
        setSetting("password_login", if (on) "on" else "off")
        log(actor, "Anmeldung mit Passwort ${if (on) "eingeschaltet" else "ausgeschaltet"}")
    }

    fun log(): List<LogEntry> = db.transaction {
        query("SELECT at, actor, action FROM admin_log ORDER BY id DESC LIMIT 100") { LogEntry(it.getLong(1), it.getString(2), it.getString(3)) }
    }

    /** Das eigene Konto ist ausgenommen. So bleibt immer mindestens ein Admin übrig. */
    private fun change(admin: User, id: Long, action: Connection.(User) -> Unit) = db.transaction {
        requireAdmin(admin)
        if (id == admin.id) throw InvalidInput(tr("Das eigene Konto lässt sich hier nicht ändern.", "You cannot change your own account here."))
        val target = query("SELECT id, name, role, timezone, first_name, last_name, picture_at, run_audience, open_account, picture_audience, bio, bio_audience FROM users WHERE id = ?", id) { Accounts.user(it) }.singleOrNull()
            ?: throw InvalidInput(tr("Dieses Konto gibt es nicht mehr.", "This account no longer exists."))
        action(target)
    }

    /** Noch einmal in derselben Transaktion, sonst könnten zwei Admins sich gleichzeitig gegenseitig entfernen. */
    private fun Connection.requireAdmin(admin: User) {
        if (query("SELECT 1 FROM users WHERE id = ? AND role = 'admin' AND locked = 0", admin.id) {}.isEmpty()) {
            throw InvalidInput(tr("Dein Konto darf das nicht mehr.", "Your account is no longer allowed to do that."))
        }
    }

    private fun Connection.isLastAdmin(id: Long) = query("SELECT 1 FROM users WHERE role = 'admin' AND locked = 0 AND id <> ?", id) {}.isEmpty()

    private fun Connection.disarm(id: Long, invites: Boolean = true) {
        update("DELETE FROM sessions WHERE user_id = ?", id)
        update("DELETE FROM mail_tokens WHERE user_id = ?", id)
        if (invites) update("DELETE FROM invites WHERE created_by = ?", id)
    }

    /** Nummer, Adresse und ob sie aus der Registrierung stammt. */
    private fun Connection.findInvite(token: String): Triple<Long, String?, Boolean>? =
        query("SELECT id, email, created_by IS NULL FROM invites WHERE token_hash = ? AND expires_at > ?", Accounts.digest(token), clock.millis()) {
            Triple(it.getLong(1), it.getString(2), it.getInt(3) != 0)
        }.singleOrNull()

    /** Name beim Anbieter, notfalls ohne unerlaubte Zeichen und mit Nummer. */
    private fun Connection.freeName(wanted: String?): String {
        val clean = Accounts.normalize(wanted.orEmpty().substringBefore('@')).replace(Regex("[^\\p{L}\\p{N}._-]"), "-").take(36)
        val base = if (Accounts.NAME.matches(clean)) clean else "nutzer"
        return (generateSequence(1) { it + 1 }).map { if (it == 1) base else "$base-$it" }
            .first { query("SELECT 1 FROM users WHERE name = ?", it) {}.isEmpty() }
    }

    private fun Connection.log(actor: String, action: String) {
        val now = clock.millis()
        update("DELETE FROM admin_log WHERE at < ?", now - LOG_LIFETIME.toMillis())
        update("INSERT INTO admin_log (at, actor, action) VALUES (?, ?, ?)", now, actor, action)
    }

    companion object {
        val INVITE_LIFETIME: Duration = Duration.ofDays(7)
        val REGISTER_LIFETIME: Duration = Duration.ofDays(1)
        private val LOG_LIFETIME = Duration.ofDays(365)
        private const val PROVIDER = "Anbieter"
    }
}

internal fun Connection.isTaken(email: String) = query("SELECT 1 FROM users WHERE email = ?", email) {}.isNotEmpty()
