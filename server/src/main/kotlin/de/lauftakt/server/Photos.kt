package de.lauftakt.server

import de.lauftakt.photo.Photo
import de.lauftakt.sync.SharedSetting
import de.lauftakt.tr
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.ByteArrayInputStream
import java.io.IOException
import javax.imageio.ImageIO

/** Adressen zum Hochladen im Browser und in der App. */
internal val PHOTO_PATH = Regex("/api/(sync/)?runs/\\d+/photos(/[^/]+)?")

@Serializable data class PhotoAnswer(val id: String, /** Beschreibung, leer ohne. */ val caption: String)
@Serializable data class CaptionRequest(val caption: String)

/** Web und App haben das Bild schon verkleinert und neu gespeichert, dabei fiel auch der Aufnahmeort weg. */
internal fun checkPhoto(bytes: ByteArray) {
    val fits = Photo.isJpeg(bytes) && try {
        ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { input ->
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull { it.formatName.lowercase() in listOf("jpeg", "jpg") }
            try {
                reader?.input = input
                reader != null && reader.getWidth(0) in 1..Photo.MAX_SIDE && reader.getHeight(0) in 1..Photo.MAX_SIDE
            } finally {
                reader?.dispose()
            }
        }
    } catch (e: IOException) {
        false
    } catch (e: RuntimeException) {
        false // Beschädigte Dateien lösen in ImageIO die verschiedensten Fehler aus.
    }
    if (!fits) throw InvalidInput(tr("Dieses Bild ist nicht lesbar oder zu groß.", "This picture cannot be read or is too large."))
}

private fun ApplicationCall.photo(run: Long): Photo? = Photo.of(run, parameters["photo"].orEmpty())

/** Für Browser und App gleich; der Zweig über [path] prüft die Anmeldung. */
private fun Route.photo(path: String, store: RunStore) = get("$path/{photo}") {
    call.respondBytes(call.onRun { user, id -> call.photo(id)?.let { store.photo(user, it) } }, ContentType.Image.JPEG)
}

/** Bilder im Browser. Jede Änderung antwortet mit allen Bildern des Laufs. */
internal fun Route.photos(store: RunStore) {
    photo("/runs/{id}/photos", store)
    post("/runs/{id}/photos") {
        val image = call.receive<ByteArray>()
        checkPhoto(image)
        call.respond(call.onRun { user, id -> store.addPhoto(user, id, image)?.let { store.photoAnswers(user, id) } })
    }
    delete("/runs/{id}/photos/{photo}") {
        call.respond(call.onRun { user, id -> call.photo(id)?.takeIf { store.deletePhoto(user, it) }?.let { store.photoAnswers(user, id) } })
    }
    post("/runs/{id}/photos/{photo}/caption") {
        val request = call.receive<CaptionRequest>()
        call.respond(call.onRun { user, id -> call.photo(id)?.takeIf { store.describePhoto(user, it, request.caption) }?.let { store.photoAnswers(user, id) } })
    }
}

internal fun Route.syncPhotos(store: RunStore) {
    photo("/sync/runs/{id}/photos", store)
    put("/sync/runs/{id}/photos/{photo}") {
        val image = call.receive<ByteArray>()
        checkPhoto(image)
        call.onRun { user, id -> call.photo(id)?.takeIf { store.putPhoto(user, it, image) } }
        call.respond(HttpStatusCode.NoContent)
    }
    put("/sync/captions") {
        val request = call.receive<Map<String, SettingValue>>()
        withContext(Dispatchers.IO) { store.mergeCaptions(call.session.user.id, request.mapValues { SharedSetting(it.value.value, it.value.at) }) }
        call.respond(HttpStatusCode.NoContent)
    }
    delete("/sync/runs/{id}/photos/{photo}") {
        // Schon gelöscht ist auch gut: Die App wiederholt nach einem Abbruch.
        call.onRun { user, id -> call.photo(id)?.also { store.deletePhoto(user, it) } }
        call.respond(HttpStatusCode.NoContent)
    }
}
