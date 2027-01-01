package de.lauftakt.server

import de.lauftakt.Lang
import de.lauftakt.Language
import de.lauftakt.social.MailBlock
import de.lauftakt.social.Notice
import de.lauftakt.social.Notices
import de.lauftakt.tr
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.time.Clock

/** [follow] ist ein Schlüssel aus [Notice], [blocked] aus [MailBlock]. */
@Serializable data class NoticesAnswer(val follow: String, val address: String?, val blocked: String?)
@Serializable data class NoticesRequest(val follow: String)

internal fun Notices.answer() = NoticesAnswer(follow.key, address, blocked?.key)

/** Benachrichtigungen der Konten. [mail]: Der Server kann Mails verschicken. */
class NoticeStore(private val db: Database, private val mail: Boolean) {
    class Recipient(val user: User, val email: String, /** In der das Konto die Weboberfläche zuletzt nutzte. */ val language: Language)

    fun of(userId: Long): Notices = db.transaction {
        query("SELECT follow_notice, email, password_hash IS NOT NULL FROM users WHERE id = ?", userId) {
            val email = it.getString(2)
            val blocked = when {
                !mail -> MailBlock.SERVER
                email != null -> null
                it.getInt(3) != 0 -> MailBlock.ADDRESS
                else -> MailBlock.PASSWORD
            }
            Notices(Notice.of(it.getString(1)) ?: Notice.APP, email, blocked)
        }.single()
    }

    fun change(userId: Long, follow: Notice): Notices {
        if (follow.email) when (of(userId).blocked) {
            MailBlock.SERVER -> throw InvalidInput(tr("Dieser Server kann keine E-Mails verschicken.", "This server cannot send emails."))
            MailBlock.ADDRESS, MailBlock.PASSWORD -> throw InvalidInput(tr("Zu deinem Konto gehört keine E-Mail-Adresse.", "Your account has no email address."))
            null -> Unit
        }
        db.transaction { update("UPDATE users SET follow_notice = ? WHERE id = ?", follow.key, userId) }
        rememberLanguage(userId)
        return of(userId)
    }

    /** Mails entstehen, während jemand anders den Server nutzt. Die Sprache dieser Anfrage passt dann nicht. */
    fun rememberLanguage(userId: Long) {
        db.transaction { update("UPDATE users SET language = ? WHERE id = ? AND language IS NOT ?", Lang.current.code, userId, Lang.current.code) }
    }

    /** Null, wenn dieses Konto keine Mail zu Anfragen möchte oder bekommen kann. */
    fun mailTo(userId: Long): Recipient? = db.transaction {
        query(
            """SELECT id, name, role, timezone, email, language, first_name, last_name, picture_at, run_audience, open_account, picture_audience, bio, bio_audience FROM users
               WHERE id = ? AND follow_notice IN ('email', 'both') AND email IS NOT NULL AND locked = 0""", userId,
        ) { Recipient(Accounts.user(it), it.getString("email"), Language.of(it.getString("language")) ?: Lang.default) }.singleOrNull()
    }
}

/** Verschickt Mails zu Anfragen nebenbei, damit niemand auf den Mailserver wartet. Die App fragt selbst nach Neuem. */
internal class FollowMails(private val store: NoticeStore, private val letters: Letters, private val scope: CoroutineScope, clock: Clock) {
    // Zurückziehen und neu anfragen soll kein Postfach füllen.
    private val byPair = Throttle(1, clock, DAY_MS)
    private val bySender = Throttle(20, clock, DAY_MS)

    fun requested(from: User, to: Long) {
        scope.launch(Dispatchers.IO) {
            try {
                val recipient = store.mailTo(to) ?: return@launch
                if (!byPair.allow("${from.id} $to") || !bySender.allow("${from.id}")) return@launch
                inLanguage(recipient.language) { letters.followRequest(recipient.email, recipient.user, from) }()
            } catch (e: MailException) {
                // steht schon im Log
            } catch (e: Exception) {
                log.error("Mail zu einer Anfrage nicht verschickt", e)
            }
        }
    }

    private companion object {
        const val DAY_MS = 24 * 3_600_000L
        val log = LoggerFactory.getLogger(FollowMails::class.java)
    }
}

/** Für Browser und App gleich; der Zweig über [path] prüft die Anmeldung. */
internal fun Route.notices(path: String, store: NoticeStore) {
    get("$path/notices") { call.respond(withContext(Dispatchers.IO) { store.of(call.session.user.id) }.answer()) }
    post("$path/notices") {
        val follow = Notice.of(call.receive<NoticesRequest>().follow) ?: throw InvalidInput(tr("Diese Einstellung gibt es nicht.", "There is no such setting."))
        call.respond(withContext(Dispatchers.IO) { store.change(call.session.user.id, follow) }.answer())
    }
}
