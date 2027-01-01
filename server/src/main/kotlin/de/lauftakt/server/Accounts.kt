package de.lauftakt.server

import de.lauftakt.social.Audience
import de.lauftakt.social.Bio
import de.lauftakt.social.Privacy
import de.lauftakt.tr
import java.security.MessageDigest
import java.sql.Connection
import java.time.Clock
import java.time.DateTimeException
import java.time.Duration
import java.time.ZoneId
import java.util.HexFormat

enum class Role { USER, ADMIN }

/** [name] ist der Benutzername zum Anmelden, [real] der freiwillige echte Name. */
data class User(val id: Long, val name: String, val role: Role, val timezone: String, val real: RealName = RealName(),
    /** Wann das Profilbild zuletzt wechselte, 0 ohne Bild. */ val picture: Long = 0, val privacy: Privacy = Privacy(),
    /** Stellt den Nutzer im Profil vor, leer ohne. */ val bio: String = "",
) {
    /** So wird der Nutzer angesprochen. */
    val shown: String get() = real.first.ifEmpty { name }
}

data class RealName(val first: String = "", val last: String = "") {
    companion object {
        private const val MAX_LENGTH = 60

        /** Beides darf fehlen. */
        fun of(first: String, last: String) = RealName(clean(first), clean(last))

        private fun clean(text: String): String {
            val clean = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC).trim().replace(Regex("\\s+"), " ")
            if (clean.length > MAX_LENGTH || clean.any(Char::isISOControl)) throw InvalidInput(tr("Vor- und Nachname dürfen je höchstens $MAX_LENGTH Zeichen haben.", "First and last name may have at most $MAX_LENGTH characters each."))
            return clean
        }
    }
}

data class Session(
    val id: Long, val user: User, /** Das Cookie braucht eine neue Laufzeit. */ val renewed: Boolean,
    /** Angemeldet über den Anbieter, etwa Authentik. */ val oidc: Boolean = false,
)

data class Device(val id: Long, val name: String, val createdAt: Long, val lastSeen: Long)

/** Die Meldung ist für den Nutzer bestimmt. */
class InvalidInput(message: String) : Exception(message)

/** Konten und Sitzungen. Alle Methoden greifen auf die Datenbank zu und blockieren. */
class Accounts(private val db: Database, private val clock: Clock = Clock.systemUTC()) {
    fun hasUsers(): Boolean = db.transaction { exists() }

    /** Null, wenn es schon ein Konto gibt. */
    fun createFirstAdmin(name: String, password: String, timezone: String): User? = create(name, password, timezone, Role.ADMIN, first = true)

    fun createUser(name: String, password: String, timezone: String, role: Role): User =
        create(name, password, timezone, role, first = false)!!

    private fun create(name: String, password: String, timezone: String, role: Role, first: Boolean): User? {
        checkNew(name, password, timezone)
        if (first && hasUsers()) return null
        val hash = Passwords.hash(password)
        return db.transaction {
            // Noch einmal prüfen, denn in der Zwischenzeit kann ein Konto entstanden sein.
            if (first && exists()) return@transaction null
            insertUser(name, role, hash, timezone, clock.millis())
        }
    }

    /** Null bei falschen Angaben und gesperrten Konten, ohne den Grund zu verraten. */
    fun login(name: String, password: String): User? {
        val found = db.transaction {
            query("SELECT id, name, role, timezone, password_hash, locked, first_name, last_name, picture_at, run_audience, open_account, picture_audience, bio, bio_audience FROM users WHERE name = ?", normalize(name)) {
                Triple(user(it), it.getString(5), it.getInt(6) != 0)
            }.singleOrNull()
        }
        val correct = password.length <= Passwords.MAX_LENGTH && Passwords.verify(password, found?.second)
        return found?.first?.takeIf { correct && !found.third }
    }

    /** Liefert den Schlüssel der Sitzung; gespeichert wird nur sein Hash. */
    fun startSession(user: User, device: String, oidc: Boolean = false): String =
        db.transaction { insertSession(user, device, oidc, app = false) }

    /** Schlüssel für die App, erlaubt aus der Sitzung [browser]. Null, wenn diese inzwischen beendet oder das Konto gesperrt ist. */
    fun startAppSession(browser: Long, device: String): Pair<String, User>? = db.transaction {
        val (user, oidc) = query(
            """SELECT u.id, u.name, u.role, u.timezone, s.oidc, u.first_name, u.last_name, u.picture_at, u.run_audience, u.open_account, u.picture_audience, u.bio, u.bio_audience FROM sessions s JOIN users u ON u.id = s.user_id
               WHERE s.id = ? AND s.app = 0 AND s.expires_at > ? AND u.locked = 0""", browser, clock.millis(),
        ) { user(it) to (it.getInt(5) != 0) }.singleOrNull() ?: return@transaction null
        insertSession(user, device, oidc, app = true) to user
    }

    private fun Connection.insertSession(user: User, device: String, oidc: Boolean, app: Boolean): String {
        val token = Passwords.randomToken()
        val now = clock.millis()
        update("DELETE FROM sessions WHERE expires_at <= ?", now)
        update(
            "INSERT INTO sessions (user_id, token_hash, device, created_at, last_seen, expires_at, oidc, app) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            user.id, digest(token), device, now, now, now + lifetime(app).toMillis(), if (oidc) 1 else 0, if (app) 1 else 0,
        )
        update("UPDATE users SET last_seen = ? WHERE id = ?", now, user.id)
        return token
    }

    /**
     * Verlängert die Sitzung bei Benutzung. Null, wenn sie abgelaufen, beendet oder das Konto gesperrt ist. Schlüssel
     * der App ([app]) und des Browsers sind nicht austauschbar.
     */
    fun session(token: String, app: Boolean = false): Session? {
        val now = clock.millis()
        return db.transaction {
            val (session, lastSeen) = query(
                """SELECT u.id, u.name, u.role, u.timezone, s.id, s.last_seen, s.oidc, u.first_name, u.last_name, u.picture_at, u.run_audience, u.open_account, u.picture_audience, u.bio, u.bio_audience FROM sessions s JOIN users u ON u.id = s.user_id
                   WHERE s.token_hash = ? AND s.app = ? AND s.expires_at > ? AND u.locked = 0""", digest(token), if (app) 1 else 0, now,
            ) { Session(it.getLong(5), user(it), false, it.getInt(7) != 0) to it.getLong(6) }.singleOrNull() ?: return@transaction null
            if (now - lastSeen < TOUCH_EVERY.toMillis()) return@transaction session
            update("UPDATE sessions SET last_seen = ?, expires_at = ? WHERE id = ?", now, now + lifetime(app).toMillis(), session.id)
            update("UPDATE users SET last_seen = ? WHERE id = ?", now, session.user.id)
            session.copy(renewed = true)
        }
    }

    fun devices(user: User): List<Device> = db.transaction {
        query(
            "SELECT id, device, created_at, last_seen FROM sessions WHERE user_id = ? AND expires_at > ? ORDER BY last_seen DESC, id DESC",
            user.id, clock.millis(),
        ) { Device(it.getLong(1), it.getString(2), it.getLong(3), it.getLong(4)) }
    }

    /** False, wenn es die Sitzung nicht gibt oder sie jemand anderem gehört. */
    fun endSession(user: User, sessionId: Long): Boolean = db.transaction {
        update("DELETE FROM sessions WHERE id = ? AND user_id = ?", sessionId, user.id) > 0
    }

    /** Vor Änderungen an der Anmeldung: Eine offen gelassene Sitzung allein soll dafür nicht reichen. */
    fun knowsPassword(user: User, password: String): Boolean {
        val hash = db.transaction { query("SELECT password_hash FROM users WHERE id = ?", user.id) { it.getString(1) }.singleOrNull() }
        return password.length <= Passwords.MAX_LENGTH && Passwords.verify(password, hash)
    }

    fun hasPassword(user: User): Boolean =
        db.transaction { query("SELECT 1 FROM users WHERE id = ? AND password_hash IS NOT NULL", user.id) {}.isNotEmpty() }

    /** Beendet alle anderen Sitzungen. False, wenn das bisherige Passwort nicht stimmt. */
    fun changePassword(session: Session, current: String, new: String): Boolean {
        checkPassword(new)
        val old = db.transaction { query("SELECT password_hash FROM users WHERE id = ?", session.user.id) { it.getString(1) }.singleOrNull() }
        if (current.length > Passwords.MAX_LENGTH || !Passwords.verify(current, old)) return false
        val hash = Passwords.hash(new)
        return db.transaction {
            val changed = update("UPDATE users SET password_hash = ? WHERE id = ? AND password_hash = ?", hash, session.user.id, old) > 0
            if (changed) {
                update("DELETE FROM sessions WHERE user_id = ? AND id <> ?", session.user.id, session.id)
                update("DELETE FROM mail_tokens WHERE user_id = ?", session.user.id)
            }
            changed
        }
    }

    /** Vergibt ein zufälliges Passwort und beendet alle Sitzungen. Null, wenn es den Namen nicht gibt. */
    fun resetPassword(name: String): String? {
        val password = Passwords.randomCode()
        val hash = Passwords.hash(password)
        return db.transaction {
            val clean = normalize(name)
            if (update("UPDATE users SET password_hash = ? WHERE name = ?", hash, clean) == 0) return@transaction null
            update("DELETE FROM sessions WHERE user_id = (SELECT id FROM users WHERE name = ?)", clean)
            update("DELETE FROM mail_tokens WHERE user_id = (SELECT id FROM users WHERE name = ?)", clean)
            password
        }
    }

    fun changeTimezone(user: User, timezone: String): User {
        if (timezone !in ZoneId.getAvailableZoneIds()) throw InvalidInput(tr("Diese Zeitzone gibt es nicht.", "There is no such time zone."))
        db.transaction { update("UPDATE users SET timezone = ? WHERE id = ?", timezone, user.id) }
        return user.copy(timezone = timezone)
    }

    /** Was fehlt, bleibt wie es ist: App und Browser schicken nur, was der Nutzer gerade geändert hat. */
    fun changePrivacy(user: User, runs: Audience?, open: Boolean?, picture: Audience? = null, bio: Audience? = null): User = db.transaction {
        if (runs != null) update("UPDATE users SET run_audience = ? WHERE id = ?", runs.key, user.id)
        if (picture != null) update("UPDATE users SET picture_audience = ? WHERE id = ?", picture.key, user.id)
        if (bio != null) update("UPDATE users SET bio_audience = ? WHERE id = ?", bio.key, user.id)
        if (open != null) update("UPDATE users SET open_account = ? WHERE id = ?", if (open) 1 else 0, user.id)
        // Einem offenen Konto darf jeder folgen, also auch, wer schon gefragt hat.
        if (open == true) update("UPDATE follows SET accepted = 1 WHERE followed_id = ?", user.id)
        query("SELECT id, name, role, timezone, first_name, last_name, picture_at, run_audience, open_account, picture_audience, bio, bio_audience FROM users WHERE id = ?", user.id) { user(it) }.single()
    }

    fun rename(user: User, real: RealName): User {
        db.transaction { update("UPDATE users SET first_name = ?, last_name = ? WHERE id = ?", real.first, real.last, user.id) }
        return user.copy(real = real)
    }

    fun changeBio(user: User, text: String): User {
        val bio = Bio.clean(text) ?: throw InvalidInput(Bio.tooLong())
        db.transaction { update("UPDATE users SET bio = ? WHERE id = ?", bio, user.id) }
        return user.copy(bio = bio)
    }

    fun email(user: User): String? = db.transaction { query("SELECT email FROM users WHERE id = ?", user.id) { it.getString(1) }.singleOrNull() }

    private fun Connection.exists() = query("SELECT 1 FROM users LIMIT 1") {}.isNotEmpty()

    companion object {
        /** So lange bleibt man ohne Benutzung angemeldet. */
        val LIFETIME: Duration = Duration.ofDays(30)
        /** Auch eine lange Laufpause soll die App nicht abmelden. */
        val APP_LIFETIME: Duration = Duration.ofDays(365)
        private fun lifetime(app: Boolean) = if (app) APP_LIFETIME else LIFETIME
        private val TOUCH_EVERY = Duration.ofHours(1)
        val NAME = Regex("[\\p{L}\\p{N}._-]{2,40}")

        /** Groß- und Kleinschreibung zählt bei Namen nicht. */
        fun normalize(name: String) = java.text.Normalizer.normalize(name.trim(), java.text.Normalizer.Form.NFC).lowercase(java.util.Locale.ROOT)

        /** Prüft, was vor dem teuren Berechnen des Hashes feststehen kann. */
        fun checkNew(name: String, password: String, timezone: String) {
            if (!NAME.matches(normalize(name))) {
                throw InvalidInput(tr("Der Benutzername braucht 2 bis 40 Zeichen: Buchstaben, Ziffern, Punkt, Bindestrich oder Unterstrich.", "The username needs 2 to 40 characters: letters, digits, dot, hyphen or underscore."))
            }
            checkPassword(password)
            try { ZoneId.of(timezone) } catch (e: DateTimeException) { throw InvalidInput(tr("Diese Zeitzone gibt es nicht.", "There is no such time zone.")) }
        }

        fun checkPassword(password: String) {
            if (password.length !in Passwords.MIN_LENGTH..Passwords.MAX_LENGTH) {
                throw InvalidInput(tr("Das Passwort braucht mindestens ${Passwords.MIN_LENGTH} und höchstens ${Passwords.MAX_LENGTH} Zeichen.", "The password needs at least ${Passwords.MIN_LENGTH} and at most ${Passwords.MAX_LENGTH} characters."))
            }
        }

        /** Erwartet id, name, role und timezone als erste Spalten, dazu irgendwo first_name, last_name, picture_at, run_audience, open_account, picture_audience, bio und bio_audience. */
        fun user(row: java.sql.ResultSet) =
            User(row.getLong(1), row.getString(2), Role.valueOf(row.getString(3).uppercase()), row.getString(4), RealName(row.getString("first_name"), row.getString("last_name")), row.getLong("picture_at"),
                Privacy(Audience.of(row.getString("run_audience")) ?: Audience.ME, row.getInt("open_account") != 0, Audience.of(row.getString("picture_audience")) ?: Audience.ME, Audience.of(row.getString("bio_audience")) ?: Audience.ME), row.getString("bio"))

        fun digest(token: String): String =
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))
    }
}

/**
 * Legt ein Konto an; [hash] fehlt bei Konten, die nur der Anbieter kennt. Nummern gelöschter Konten kommen nie wieder vor,
 * sonst könnte ein neues Konto deren übrig gebliebene Dateien erben.
 */
internal fun Connection.insertUser(name: String, role: Role, hash: String?, timezone: String, now: Long): User {
    val clean = Accounts.normalize(name)
    if (query("SELECT 1 FROM users WHERE name = ?", clean) {}.isNotEmpty()) throw InvalidInput(tr("Diesen Benutzernamen gibt es schon.", "This username is already taken."))
    val id = 1 + query(
        "SELECT MAX(COALESCE((SELECT MAX(id) FROM users), 0), COALESCE((SELECT CAST(value AS INTEGER) FROM settings WHERE name = 'last_user_id'), 0))",
    ) { it.getLong(1) }.single()
    update(
        "INSERT INTO users (id, name, role, password_hash, timezone, created_at) VALUES (?, ?, ?, ?, ?, ?)",
        id, clean, role.name.lowercase(), hash, timezone, now,
    )
    setSetting("last_user_id", "$id")
    return User(id, clean, role, timezone)
}

internal fun Connection.setSetting(name: String, value: String) =
    update("INSERT INTO settings (name, value) VALUES (?, ?) ON CONFLICT (name) DO UPDATE SET value = excluded.value", name, value)
