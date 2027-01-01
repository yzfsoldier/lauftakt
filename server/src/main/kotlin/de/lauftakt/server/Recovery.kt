package de.lauftakt.server

import de.lauftakt.tr
import java.sql.Connection
import java.time.Clock
import java.time.Duration

/** E-Mail-Adressen und vergessene Passwörter. Die Schlüssel aus den Links gelten einmal, gespeichert ist nur ihr Hash. */
class Recovery(private val db: Database, private val clock: Clock = Clock.systemUTC()) {
    /**
     * Schlüssel und Adresse zum Zurücksetzen, gesucht über Name oder Adresse. Null, wenn es nichts zu verschicken gibt.
     * Konten ohne Passwort gehören dem Anbieter: Wer dort gesperrt ist, soll sich hier keines beschaffen können.
     */
    fun forgot(nameOrEmail: String): Triple<User, String, String>? = db.transaction {
        val key = Accounts.normalize(nameOrEmail)
        val (user, email) = query(
            """SELECT id, name, role, timezone, email, first_name, last_name, picture_at, run_audience, open_account, picture_audience, bio, bio_audience FROM users
               WHERE (name = ? OR email = ?) AND email IS NOT NULL AND password_hash IS NOT NULL AND locked = 0""", key, key,
        ) { Accounts.user(it) to it.getString(5) }.singleOrNull() ?: return@transaction null
        Triple(user, email, insert(user, "password", email, PASSWORD_LIFETIME))
    }

    /** Beendet alle Sitzungen. Null, wenn der Link nicht (mehr) gilt. */
    fun reset(token: String, password: String): User? {
        Accounts.checkPassword(password)
        if (db.transaction { find(token, "password") } == null) return null
        val hash = Passwords.hash(password)
        return db.transaction {
            val (user) = find(token, "password") ?: return@transaction null
            update("UPDATE users SET password_hash = ? WHERE id = ?", hash, user.id)
            update("DELETE FROM sessions WHERE user_id = ?", user.id)
            update("DELETE FROM mail_tokens WHERE user_id = ?", user.id)
            user
        }
    }

    /** Schlüssel zum Bestätigen von [email]. Bis dahin gilt die bisherige Adresse. */
    fun changeEmail(user: User, email: String): String = db.transaction {
        if (isTaken(email)) throw InvalidInput(tr("Diese Adresse gehört schon zu einem Konto.", "This address already belongs to an account."))
        insert(user, "email", email, EMAIL_LIFETIME)
    }

    fun removeEmail(user: User) = db.transaction {
        // Mails gehen nun nicht mehr, dann soll die App Bescheid geben.
        update("UPDATE users SET email = NULL, follow_notice = CASE WHEN follow_notice IN ('email', 'both') THEN 'app' ELSE follow_notice END WHERE id = ?", user.id)
        update("DELETE FROM mail_tokens WHERE user_id = ?", user.id)
    }

    /** Liefert das Konto und die bisherige Adresse; null, wenn der Link nicht (mehr) gilt. */
    fun confirmEmail(token: String): Pair<User, String?>? = db.transaction {
        val (user, email) = find(token, "email") ?: return@transaction null
        if (isTaken(email)) throw InvalidInput(tr("Diese Adresse gehört schon zu einem Konto.", "This address already belongs to an account."))
        val old = query("SELECT email FROM users WHERE id = ?", user.id) { it.getString(1) }.single()
        update("UPDATE users SET email = ? WHERE id = ?", email, user.id)
        update("DELETE FROM mail_tokens WHERE user_id = ?", user.id)
        user to old
    }

    /** Ein neuer Link macht den vorigen ungültig. */
    private fun Connection.insert(user: User, purpose: String, email: String, lifetime: Duration): String {
        val token = Passwords.randomToken()
        val now = clock.millis()
        update("DELETE FROM mail_tokens WHERE expires_at <= ? OR (user_id = ? AND purpose = ?)", now, user.id, purpose)
        update(
            "INSERT INTO mail_tokens (token_hash, user_id, purpose, email, expires_at) VALUES (?, ?, ?, ?, ?)",
            Accounts.digest(token), user.id, purpose, email, now + lifetime.toMillis(),
        )
        return token
    }

    private fun Connection.find(token: String, purpose: String): Pair<User, String>? = query(
        """SELECT u.id, u.name, u.role, u.timezone, t.email, u.first_name, u.last_name, u.picture_at, u.run_audience, u.open_account, u.picture_audience, u.bio, u.bio_audience FROM mail_tokens t JOIN users u ON u.id = t.user_id
           WHERE t.token_hash = ? AND t.purpose = ? AND t.expires_at > ? AND u.locked = 0""", Accounts.digest(token), purpose, clock.millis(),
    ) { Accounts.user(it) to it.getString(5) }.singleOrNull()

    companion object {
        val PASSWORD_LIFETIME: Duration = Duration.ofHours(1)
        val EMAIL_LIFETIME: Duration = Duration.ofDays(1)
    }
}
