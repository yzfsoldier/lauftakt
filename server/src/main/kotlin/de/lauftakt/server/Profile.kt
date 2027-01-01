package de.lauftakt.server

import de.lauftakt.social.Audience
import de.lauftakt.social.Privacy
import de.lauftakt.tr
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Clock
import javax.imageio.ImageIO
import kotlin.math.min

/** Adressen zum Hochladen im Browser und in der App. */
internal val PICTURE_PATHS = listOf("/api/me/picture", "/api/sync/profile/picture")

/** Profil für die App; [picture] wie in [User]. */
@Serializable data class ProfileAnswer(val name: String, val firstName: String, val lastName: String, val picture: Long, /** Für die Anzeige im Web (ab 0.14). */ val timezone: String, /** Ab 0.25. */ val privacy: PrivacyAnswer, /** Ab 0.27. */ val bio: String)
@Serializable data class BioRequest(val bio: String)

/** [runs], [picture] und [bio] sind Schlüssel aus [Audience]. */
@Serializable data class PrivacyAnswer(val runs: String, val open: Boolean, /** Ab 0.26. */ val picture: String, /** Ab 0.27. */ val bio: String)
@Serializable data class PrivacyRequest(val runs: String? = null, val open: Boolean? = null, val picture: String? = null, val bio: String? = null)

internal fun Privacy.answer() = PrivacyAnswer(runs.key, open, (picture ?: Audience.ME).key, (bio ?: Audience.ME).key)

internal fun User.profile() = ProfileAnswer(name, real.first, real.last, picture, timezone, privacy.answer(), bio)

/** Profilbilder. Sie liegen in der Datenbank und sind damit in jeder Kopie enthalten. */
class Pictures(private val db: Database, private val clock: Clock = Clock.systemUTC()) {
    fun find(userId: Long): ByteArray? = db.transaction { query("SELECT image FROM pictures WHERE user_id = ?", userId) { it.getBytes(1) } }.singleOrNull()

    fun save(user: User, upload: ByteArray): User {
        val image = convert(upload)
        return db.transaction {
            update("INSERT INTO pictures (user_id, image) VALUES (?, ?) ON CONFLICT (user_id) DO UPDATE SET image = excluded.image", user.id, image)
            // Immer ein neuer Wert, sonst zeigten Browser und App noch das alte Bild.
            val at = maxOf(clock.millis(), user.picture + 1)
            update("UPDATE users SET picture_at = ? WHERE id = ?", at, user.id)
            user.copy(picture = at)
        }
    }

    fun remove(user: User): User = db.transaction {
        update("DELETE FROM pictures WHERE user_id = ?", user.id)
        update("UPDATE users SET picture_at = NULL WHERE id = ?", user.id)
        user.copy(picture = 0)
    }

    companion object {
        const val MAX_UPLOAD = 2L * 1024 * 1024
        /** Kantenlänge des gespeicherten Bilds. */
        const val SIZE = 512
        /** Web und App verkleinern vorher. Die Grenze schützt den Speicher vor riesigen Bildern in kleinen Dateien. */
        private const val MAX_SIDE = 2048

        /** Schneidet quadratisch zu und speichert neu als JPEG. Dabei fallen auch Angaben wie der Aufnahmeort weg. */
        fun convert(upload: ByteArray): ByteArray {
            val source = read(upload) ?: throw InvalidInput(tr("Dieses Bild ist nicht lesbar. Bitte nimm ein JPEG oder PNG.", "This picture cannot be read. Please use a JPEG or PNG."))
            val side = min(source.width, source.height)
            val x = (source.width - side) / 2
            val y = (source.height - side) / 2
            val target = BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB)
            target.createGraphics().apply {
                setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                drawImage(source, 0, 0, SIZE, SIZE, x, y, x + side, y + side, Color.WHITE, null)
                dispose()
            }
            return ByteArrayOutputStream().also { check(ImageIO.write(target, "jpeg", it)) }.toByteArray()
        }

        private fun read(upload: ByteArray): BufferedImage? = try {
            ImageIO.createImageInputStream(ByteArrayInputStream(upload)).use { input ->
                val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull { it.formatName.lowercase() in listOf("jpeg", "jpg", "png") } ?: return null
                try {
                    reader.input = input
                    // Erst die Maße aus dem Kopf der Datei, dann der teure Teil.
                    if (reader.getWidth(0) > MAX_SIDE || reader.getHeight(0) > MAX_SIDE) throw InvalidInput(tr("Das Bild ist zu groß, höchstens $MAX_SIDE Pixel je Seite.", "The picture is too large, at most $MAX_SIDE pixels per side."))
                    reader.read(0)
                } finally {
                    reader.dispose()
                }
            }
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            // Beschädigte Dateien lösen in ImageIO die verschiedensten Fehler aus.
            null
        }
    }
}

/** Für Browser und App gleich; der Zweig über [path] prüft die Anmeldung. Jede Änderung antwortet mit dem neuen Stand aus [answer]. */
internal inline fun <reified T : Any> Route.profile(path: String, accounts: Accounts, pictures: Pictures, crossinline answer: (User) -> T) {
    post("$path/name") {
        val request = call.receive<RealNameRequest>()
        call.respond(answer(withContext(Dispatchers.IO) { accounts.rename(call.session.user, RealName.of(request.firstName, request.lastName)) }))
    }
    post("$path/bio") {
        val request = call.receive<BioRequest>()
        call.respond(answer(withContext(Dispatchers.IO) { accounts.changeBio(call.session.user, request.bio) }))
    }
    post("$path/timezone") {
        val request = call.receive<TimezoneRequest>()
        call.respond(answer(withContext(Dispatchers.IO) { accounts.changeTimezone(call.session.user, request.timezone) }))
    }
    post("$path/privacy") {
        val request = call.receive<PrivacyRequest>()
        val (runs, picture, bio) = listOf(request.runs, request.picture, request.bio).map { key -> key?.let { Audience.of(it) ?: throw InvalidInput(tr("Diese Einstellung gibt es nicht.", "There is no such setting.")) } }
        call.respond(answer(withContext(Dispatchers.IO) { accounts.changePrivacy(call.session.user, runs, request.open, picture, bio) }))
    }
    get("$path/picture") {
        val image = withContext(Dispatchers.IO) { pictures.find(call.session.user.id) } ?: throw ApiError(HttpStatusCode.NotFound, tr("Es gibt kein Profilbild.", "There is no profile picture."))
        call.respondBytes(image, ContentType.Image.JPEG)
    }
    post("$path/picture") {
        val upload = call.receive<ByteArray>()
        call.respond(answer(withContext(Dispatchers.IO) { pictures.save(call.session.user, upload) }))
    }
    delete("$path/picture") { call.respond(answer(withContext(Dispatchers.IO) { pictures.remove(call.session.user) })) }
}
