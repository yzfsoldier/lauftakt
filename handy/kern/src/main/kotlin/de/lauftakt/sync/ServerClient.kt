package de.lauftakt.sync

import de.lauftakt.photo.Photo
import de.lauftakt.Lang
import de.lauftakt.social.Audience
import de.lauftakt.social.Likes
import de.lauftakt.social.MailBlock
import de.lauftakt.social.Notice
import de.lauftakt.social.Notices
import de.lauftakt.social.Privacy
import de.lauftakt.tr
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import javax.net.ssl.SSLException

/** Die Meldung ist für den Nutzer bestimmt. */
class ServerException(message: String, val problem: Problem) : IOException(message) {
    enum class Problem {
        /** Vorübergehend, ein späterer Versuch kann klappen. */ UNREACHABLE,
        /** Der Schlüssel gilt nicht mehr. */ LOGGED_OUT,
        /** Nur diese eine Aufzeichnung ist das Problem. */ REJECTED,
        /** Adresse, Version oder Einrichtung passen nicht. */ UNSUITABLE,
    }
}

/** Ein Lauf auf dem Server; [hash] ist die SHA-256-Prüfsumme seiner CSV-Datei. */
data class RemoteRun(
    val hash: String?, /** JSON von RunRating */ val rating: String?, /** Letzte Änderung der Bewertung, 0 bei unbekannt. */ val ratingAt: Long = 0,
    /** JSON von Weather */ val weather: String? = null, /** Wann der Bericht entstand, 0 ohne. */ val reportAt: Long = 0,
    /** Eigener Name, leer ohne; null bei Servern vor 0.20, die das nicht kennen. */ val title: SharedSetting? = null,
)

class RemoteState(
    val user: String, val runs: Map<Long, RemoteRun>,
    /** Dort gelöschte Läufe; null bei Servern vor 0.5, die nur annehmen. */ val deleted: Set<Long>?,
    /** Schlüssel für die Karte von CARTO, falls der Server einen hat. */ val mapKey: String? = null,
    /** Ortsnamen nach Gegend. */ val places: Map<String, String> = emptyMap(),
    /** Einstellungen aus [Training]; null bei Servern vor 0.6, die auch keine Berichte abgleichen. */ val settings: Map<String, SharedSetting>? = null,
    /** Der Server kann Berichte erstellen. */ val reports: Boolean = false,
    /** Schlüssel für Updates der App, falls der Server einen hat. */ val updateKey: String? = null,
    /** Der Server kann Läufe per Link teilen (ab 0.8). */ val sharing: Boolean = false,
    /** Einträge von ShoeBox; null bei Servern vor 0.9. */ val shoes: Map<String, SharedSetting>? = null,
    /** Der Server zeigt der App seinen Papierkorb (ab 0.12). */ val trash: Boolean = false,
    /** Zum Anzeigen statt [user], leer ohne Angabe und bei Servern vor 0.12. */ val firstName: String = "",
    /** null bei Servern vor 0.13, die der App kein Profil zeigen. */ val profile: RemoteProfile? = null,
    /** Bilder zu den Läufen; null bei Servern vor 0.20, die keine annehmen. */ val photos: Set<Photo>? = null, /** Dort gelöschte. */ val deletedPhotos: Set<Photo> = emptySet(),
    /** Beschreibungen nach Dateinamen des Bilds; null bei Servern vor 0.21. */ val captions: Map<String, SharedSetting>? = null,
    /** Offene Anfragen zum Folgen; null bei Servern vor 0.25. */ val requests: Int? = null,
    /** null bei Servern vor 0.26. */ val notices: Notices? = null,
    /** Wem ein Lauf gefällt, nach seiner Kennung; leer bei Servern vor 0.28. */ val likes: Map<Long, List<String>> = emptyMap(),
    /** Der Server kennt den Feed (ab 0.30). */ val feed: Boolean = false,
    /** Der Server nimmt [Training.DARK_MAP] an (ab 0.31). */ val darkMap: Boolean = false,
)

/** Freigabe eines Laufs. Ohne [url] ist er nicht geteilt. */
data class SharedLink(
    val url: String? = null, /** Start und Ziel fehlen auf der Karte. */ val hideEnds: Boolean = true,
    /** Ablauf des Links; null bei Servern vor 0.12, dort gilt er unbegrenzt. */ val until: Long? = null, /** So viele Stunden gilt ein neuer. */ val hours: Int? = null,
)

/** Profil des Kontos; [name] ist der Benutzername. */
data class RemoteProfile(
    val name: String, val firstName: String = "", val lastName: String = "", /** Wechselt mit jedem neuen Bild, 0 ohne. */ val picture: Long = 0,
    /** Zeitzone für das Web, das Handy hat seine eigene. Leer bei Servern vor 0.14, dort ist sie hier nicht einstellbar. */ val timezone: String = "",
    /** null bei Servern vor 0.25. */ val privacy: Privacy? = null,
    /** Leer ohne; null bei Servern vor 0.27. */ val bio: String? = null,
)

/** Ein Lauf im Papierkorb; ab [until] ist er endgültig weg. */
data class TrashedRun(val id: Long, val name: String, val distanceM: Int, val until: Long)

/** Bericht auf dem Server; [report] ist JSON von RunReport. */
class RemoteReport(val report: String?, val at: Long, val working: Boolean, val error: String?)

/** Spricht mit dem eigenen Lauftakt-Server. Blockiert. [token] fehlt vor der Anmeldung. Offen nur für Tests. */
open class ServerClient(private val address: String, private val token: String? = null) {
    enum class Uploaded { ADDED, KNOWN, /** Liegt dort im Papierkorb oder ist endgültig gelöscht. */ DELETED }

    private class Answer(val status: Int, val bytes: ByteArray) {
        val body get() = bytes.decodeToString()
        val error get() = try { JSONObject(body).optString("error") } catch (e: JSONException) { "" }
    }

    /** Prüft vor der Anmeldung, ob dort ein passender Server antwortet. */
    open fun check() {
        val status = parse(call("GET", "/api/status"))
        // Vor Server 0.4 fehlt die Angabe.
        val protocol = status.optInt("app")
        if (!status.has("setupNeeded")) throw unsuitable(WRONG_ADDRESS)
        if (protocol < PROTOCOL) throw unsuitable(tr("Der Server ist zu alt für diese App. Bitte aktualisiere ihn.", "The server is too old for this app. Please update it."))
        if (protocol > PROTOCOL) throw unsuitable(tr("Die App ist zu alt für diesen Server. Bitte aktualisiere sie.", "The app is too old for this server. Please update it."))
        if (status.getBoolean("setupNeeded")) throw unsuitable(tr("Der Server ist noch nicht eingerichtet. Lege dort zuerst ein Konto an.", "The server has not been set up yet. Create an account there first."))
    }

    /** Tauscht den Code aus dem Browser gegen Schlüssel und Namen des Nutzers. */
    open fun login(code: String, verifier: String): Pair<String, String> {
        val answer = parse(call("POST", "/api/app/token", JSONObject().put("code", code).put("verifier", verifier).toString().toByteArray()))
        return answer.optString("token") to answer.optString("user")
    }

    open fun state(): RemoteState {
        val answer = parse(call("GET", "/api/sync"))
        try {
            val runs = answer.getJSONArray("runs")
            return RemoteState(answer.getString("user"), (0 until runs.length()).associate { i ->
                val run = runs.getJSONObject(i)
                run.getLong("id") to RemoteRun(run.text("hash"), run.text("rating"), run.optLong("ratingAt"), run.text("weather"), run.optLong("reportAt"),
                    run.text("title")?.let { SharedSetting(it, run.optLong("titleAt")) })
            }, answer.optJSONArray("deleted")?.let { ids -> (0 until ids.length()).mapTo(mutableSetOf(), ids::getLong) }, answer.text("mapKey"),
                answer.optJSONObject("places")?.let { o -> o.keys().asSequence().associateWith(o::getString) }.orEmpty(),
                answer.settings("settings"),
                answer.optBoolean("reports"), answer.text("updateKey"), answer.optBoolean("sharing"), answer.settings("shoes"), answer.optBoolean("trash"), answer.text("firstName").orEmpty(), answer.optJSONObject("profile")?.let(::profile),
                answer.photos("photos"), answer.photos("deletedPhotos").orEmpty(), answer.settings("captions"), if (answer.has("requests")) answer.getInt("requests") else null, answer.optJSONObject("notices")?.let(::notices),
                answer.optJSONObject("likes")?.let { o -> o.keys().asSequence().associate { run -> run.toLong() to o.getJSONArray(run).let { a -> (0 until a.length()).map(a::getString) } } }.orEmpty(), answer.optBoolean("feed"), answer.optBoolean("darkMap"))
        } catch (e: JSONException) {
            throw unsuitable(WRONG_ADDRESS)
        }
    }

    private fun JSONObject.settings(name: String): Map<String, SharedSetting>? = optJSONObject(name)?.let { o ->
        o.keys().asSequence().associateWith { key -> o.getJSONObject(key).let { SharedSetting(it.getString("value"), it.getLong("at")) } }
    }

    private fun JSONObject.photos(name: String): Set<Photo>? = optJSONArray(name)?.let { o -> (0 until o.length()).mapNotNullTo(mutableSetOf()) { Photo.parse(o.getString(it)) } }

    private fun path(photo: Photo) = "/api/sync/runs/${photo.run}/photos/${photo.id}"

    /** JPEG. */
    open fun photo(photo: Photo): ByteArray = call("GET", path(photo)).bytes

    open fun sendPhoto(photo: Photo, jpeg: ByteArray) {
        call("PUT", path(photo), jpeg, "image/jpeg")
    }

    open fun deletePhoto(photo: Photo) {
        call("DELETE", path(photo))
    }

    /** [restore] holt einen dort gelöschten Lauf zurück. */
    open fun upload(csv: ByteArray, restore: Boolean = false): Uploaded =
        when (parse(call("POST", "/api/sync/runs${if (restore) "?restore=1" else ""}", csv, "text/csv")).optString("result")) {
            "added" -> Uploaded.ADDED
            "deleted" -> Uploaded.DELETED
            else -> Uploaded.KNOWN
        }

    /** Die CSV-Datei des Laufs. */
    open fun download(id: Long): ByteArray = call("GET", "/api/sync/runs/$id").bytes

    /** Legt den Lauf dort in den Papierkorb. */
    open fun delete(id: Long) {
        call("DELETE", "/api/sync/runs/$id")
    }

    open fun rename(firstName: String, lastName: String): RemoteProfile =
        profile(parse(call("POST", "/api/sync/profile/name", JSONObject().put("firstName", firstName).put("lastName", lastName).toString().toByteArray())))

    open fun changeBio(bio: String): RemoteProfile = profile(parse(call("POST", "/api/sync/profile/bio", JSONObject().put("bio", bio).toString().toByteArray())))

    open fun changeTimezone(timezone: String): RemoteProfile =
        profile(parse(call("POST", "/api/sync/profile/timezone", JSONObject().put("timezone", timezone).toString().toByteArray())))

    /** Ändert nur, was nicht null ist. */
    open fun changePrivacy(runs: Audience?, open: Boolean?, picture: Audience? = null, bio: Audience? = null): RemoteProfile =
        profile(parse(call("POST", "/api/sync/profile/privacy", JSONObject().putOpt("runs", runs?.key).putOpt("open", open).putOpt("picture", picture?.key).putOpt("bio", bio?.key).toString().toByteArray())))

    /** JPEG. */
    open fun picture(): ByteArray = call("GET", "/api/sync/profile/picture").bytes

    open fun savePicture(image: ByteArray): RemoteProfile = profile(parse(call("POST", "/api/sync/profile/picture", image, "image/jpeg")))

    open fun removePicture(): RemoteProfile = profile(parse(call("DELETE", "/api/sync/profile/picture")))

    open fun changeFollowNotice(notice: Notice): Notices =
        notices(parse(call("POST", "/api/sync/profile/notices", JSONObject().put("follow", notice.key).toString().toByteArray()))) ?: throw unsuitable(WRONG_ADDRESS)

    private fun notices(o: JSONObject): Notices? = Notice.of(o.optString("follow"))?.let { Notices(it, o.text("address"), o.text("blocked")?.let(MailBlock::of)) }

    private fun profile(o: JSONObject) = RemoteProfile(o.optString("name"), o.optString("firstName"), o.optString("lastName"), o.optLong("picture"), o.optString("timezone"),
        o.optJSONObject("privacy")?.let { p -> Audience.of(p.optString("runs"))?.let { Privacy(it, p.optBoolean("open"), Audience.of(p.optString("picture")), Audience.of(p.optString("bio"))) } }, if (o.has("bio")) o.getString("bio") else null)

    open fun people(): People = read("/api/sync/people") { o ->
        fun list(name: String) = o.getJSONArray(name).let { a -> (0 until a.length()).map { person(a.getJSONObject(it)) } }
        People(list("requests"), list("following"), list("followers"))
    }

    open fun findPeople(text: String): List<Person> = try {
        val rows = JSONArray(call("GET", "/api/sync/people/search?text=${java.net.URLEncoder.encode(text, "UTF-8")}").body)
        (0 until rows.length()).map { person(rows.getJSONObject(it)) }
    } catch (e: JSONException) {
        throw unsuitable(WRONG_ADDRESS)
    }

    open fun person(id: Long): PersonRuns = read("/api/sync/people/$id") { o ->
        val rows = o.optJSONArray("runs")
        PersonRuns(person(o.getJSONObject("person")), rows?.let { (0 until it.length()).map(it::getJSONObject) }?.map(::row))
    }

    private fun row(o: JSONObject) = SeenRow(
        o.getLong("id"), o.getString("name"), o.getInt("distanceM"), o.getLong("durationMs"), o.getInt("pace"), o.optInt("likes"), o.optString("route"), if (o.has("liked")) o.getBoolean("liked") else null,
    )

    /** Ohne [before] die neuesten, sonst die davor. */
    open fun feed(before: Long? = null): Feed = read("/api/sync/feed" + if (before != null) "?before=$before" else "") { o ->
        val entries = o.getJSONArray("entries")
        Feed((0 until entries.length()).map(entries::getJSONObject).map { FeedEntry(it.optJSONObject("person")?.let(::person), row(it.getJSONObject("run"))) }, if (o.isNull("next")) null else o.getLong("next"))
    }

    open fun changeFollow(id: Long, change: FollowChange) {
        call(change.method, "/api/sync/people/$id/${change.path}", if (change.method == "POST") ByteArray(0) else null)
    }

    open fun seenRun(person: Long, run: Long): SeenRecording = read("/api/sync/people/$person/runs/$run") { o ->
        val photos = o.getJSONArray("photos")
        SeenRecording(o.getString("name"), o.text("weather"), (0 until photos.length()).map { i -> photos.getJSONObject(i).let { it.getString("id") to it.getString("caption") } }, o.getString("csv"), o.optJSONObject("likes")?.let(::likes))
    }

    open fun like(person: Long, run: Long, on: Boolean): Likes =
        likes(parse(call(if (on) "POST" else "DELETE", "/api/sync/people/$person/runs/$run/like", if (on) ByteArray(0) else null)))

    private fun likes(o: JSONObject) = Likes(o.optInt("count"), o.optBoolean("mine"))

    /** JPEG. */
    open fun seenPhoto(person: Long, photo: Photo): ByteArray = call("GET", "/api/sync/people/$person/runs/${photo.run}/photos/${photo.id}").bytes

    /** Profilbild als JPEG, nur mit [Person.picture]. */
    open fun personPicture(id: Long): ByteArray = call("GET", "/api/sync/people/$id/picture").bytes

    private fun <T> read(path: String, build: (JSONObject) -> T): T {
        val answer = parse(call("GET", path))
        return try { build(answer) } catch (e: JSONException) { throw unsuitable(WRONG_ADDRESS) }
    }

    private fun person(o: JSONObject) = Person(
        o.getLong("id"), o.getString("name"), o.getString("username"), o.optBoolean("open"), o.optBoolean("following"), o.optBoolean("requested"), o.optBoolean("followsMe"), o.optBoolean("asksMe"), o.optBoolean("visible"), o.optLong("picture"), o.optString("bio"),
    )

    /** Zuletzt Gelöschtes zuerst. */
    open fun trash(): List<TrashedRun> = try {
        val rows = JSONArray(call("GET", "/api/sync/trash").body)
        (0 until rows.length()).map { i ->
            val run = rows.getJSONObject(i).getJSONObject("run")
            TrashedRun(run.getLong("id"), run.getString("name"), run.getInt("distanceM"), rows.getJSONObject(i).getLong("until"))
        }
    } catch (e: JSONException) {
        throw unsuitable(WRONG_ADDRESS)
    }

    /** Holt den Lauf aus dem Papierkorb; der nächste Abgleich bringt ihn auf das Handy. */
    open fun restore(id: Long) {
        call("POST", "/api/sync/trash/$id/restore", ByteArray(0))
    }

    /** Löscht endgültig, aber nur aus dem Papierkorb. */
    open fun purge(id: Long) {
        call("DELETE", "/api/sync/trash/$id")
    }

    /** [json] kommt aus RunRating.toJson; null entfernt die Bewertung. */
    open fun rate(id: Long, json: String?, changedAt: Long? = null) {
        val body = JSONObject().put("rating", json ?: JSONObject.NULL).putOpt("changedAt", changedAt)
        call("PUT", "/api/sync/runs/$id/rating", body.toString().toByteArray())
    }

    /** Gibt dem Lauf einen eigenen Namen, ein leerer entfernt ihn. */
    open fun nameRun(id: Long, title: SharedSetting) {
        call("PUT", "/api/sync/runs/$id/name", JSONObject().put("name", title.value).put("changedAt", title.at).toString().toByteArray())
    }

    open fun report(id: Long): RemoteReport {
        val answer = parse(call("GET", "/api/sync/runs/$id/report"))
        return RemoteReport(answer.text("report"), answer.optLong("at"), answer.optBoolean("working"), answer.text("error"))
    }

    /** Übergibt einen Bericht, der auf dem Handy entstand. */
    open fun sendReport(id: Long, json: String, at: Long) {
        call("PUT", "/api/sync/runs/$id/report", JSONObject().put("report", json).put("at", at).toString().toByteArray())
    }

    /** Der Server soll einen Bericht erstellen; [report] sagt, wie weit er ist. */
    open fun startReport(id: Long) {
        call("POST", "/api/sync/runs/$id/report", ByteArray(0))
    }

    open fun sharedLink(id: Long): SharedLink = link(call("GET", "/api/sync/runs/$id/share"))

    /** Teilt den Lauf oder ändert die Freigabe; der Link bleibt dabei gleich. */
    open fun share(id: Long, hideEnds: Boolean): SharedLink =
        link(call("POST", "/api/sync/runs/$id/share", JSONObject().put("hideEnds", hideEnds).toString().toByteArray()))

    open fun unshare(id: Long) {
        call("DELETE", "/api/sync/runs/$id/share")
    }

    private fun link(answer: Answer) = parse(answer).let { SharedLink(it.text("url"), it.optBoolean("hideEnds", true), it.optLong("until").takeIf { at -> at > 0 }, it.optInt("hours").takeIf { h -> h > 0 }) }

    open fun sendSettings(settings: Map<String, SharedSetting>) = put("/api/sync/settings", settings)

    /** Einträge von ShoeBox. */
    open fun sendShoes(entries: Map<String, SharedSetting>) = put("/api/sync/shoes", entries)

    /** Beschreibungen nach Dateinamen des Bilds. In Teilen, denn der Server begrenzt die Größe einer Anfrage. */
    open fun sendCaptions(captions: Map<String, SharedSetting>) =
        captions.entries.chunked(50).forEach { part -> put("/api/sync/captions", part.associate { it.key to it.value }) }

    private fun put(path: String, settings: Map<String, SharedSetting>) {
        val body = JSONObject()
        for ((name, setting) in settings) body.put(name, JSONObject().put("value", setting.value).put("at", setting.at))
        call("PUT", path, body.toString().toByteArray())
    }

    open fun logout() {
        call("POST", "/api/sync/logout", ByteArray(0))
    }

    private fun JSONObject.text(key: String) = if (isNull(key)) null else getString(key)

    private fun parse(answer: Answer) = try { JSONObject(answer.body) } catch (e: JSONException) { throw unsuitable(WRONG_ADDRESS) }

    private fun check(answer: Answer) {
        if (answer.status in 200..299) return
        val text = answer.error
        throw when (answer.status) {
            401 -> if (token != null && text.isNotEmpty()) ServerException(tr("Der Server hat die App abgemeldet. Bitte melde dich neu an.", "The server has signed the app out. Please sign in again."), ServerException.Problem.LOGGED_OUT)
            else unsuitable(LOGIN_IN_FRONT)
            in 300..399 -> unsuitable(LOGIN_IN_FRONT)
            413 -> ServerException(tr("Der Lauf ist zu groß. Vielleicht begrenzt dein Reverse Proxy die Größe von Uploads.", "The run is too large. Your reverse proxy may limit the size of uploads."), ServerException.Problem.REJECTED)
            // Ohne eigene Meldung stammt die Antwort nicht von Lauftakt.
            404, 422 -> if (text.isNotEmpty()) ServerException(text, ServerException.Problem.REJECTED) else unsuitable(WRONG_ADDRESS)
            403 -> unsuitable(text.ifEmpty { LOGIN_IN_FRONT })
            else -> ServerException(text.ifEmpty { tr("Der Server meldet Fehler ${answer.status}.", "The server reports error ${answer.status}.") }, ServerException.Problem.UNREACHABLE)
        }
    }

    private fun call(method: String, path: String, body: ByteArray? = null, type: String = "application/json"): Answer {
        val connection = URL(address + path).openConnection() as HttpURLConnection
        val answer = try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.useCaches = false
            // Der Schlüssel darf nicht an eine andere Adresse weitergereicht werden.
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            // Danach richten sich Meldungen, Wetterbeschreibungen und KI-Berichte des Servers.
            connection.setRequestProperty("Accept-Language", Lang.current.code)
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", type)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            Answer(status, stream?.use { it.readBytes() } ?: ByteArray(0))
        } catch (e: SocketTimeoutException) {
            throw ServerException(tr("Der Server antwortet nicht rechtzeitig.", "The server does not answer in time."), ServerException.Problem.UNREACHABLE)
        } catch (e: SSLException) {
            throw ServerException(tr("Keine sichere Verbindung zum Server. Prüfe sein HTTPS-Zertifikat.", "No secure connection to the server. Check its HTTPS certificate."), ServerException.Problem.UNREACHABLE)
        } catch (e: IOException) {
            throw ServerException(tr("Der Server ist gerade nicht erreichbar.", "The server cannot be reached right now."), ServerException.Problem.UNREACHABLE)
        } finally {
            connection.disconnect()
        }
        check(answer)
        return answer
    }

    companion object {
        /** Gleich APP_PROTOCOL im Server. */
        const val PROTOCOL = 1
        private val WRONG_ADDRESS get() = tr("Unter dieser Adresse antwortet kein Lauftakt-Server.", "There is no Lauftakt server at this address.")
        private val LOGIN_IN_FRONT get() =
            tr("Vor dem Server verlangt etwas anderes eine Anmeldung, vermutlich der Reverse Proxy. Für die App muss er /api direkt durchlassen.", "Something in front of the server asks for a login, probably the reverse proxy. It has to let /api through directly for the app.")

        private fun unsuitable(text: String) = ServerException(text, ServerException.Problem.UNSUITABLE)

        /** Vervollständigt die Eingabe; null heißt ungültig. Nur HTTPS, sonst ließen sich Schlüssel und Läufe mitlesen. */
        fun normalizeAddress(input: String): String? {
            val text = input.trim()
            val uri = try { URI(if ("://" in text) text else "https://$text") } catch (e: URISyntaxException) { return null }
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.host == null || uri.userInfo != null) return null
            // Aus dem Browser kopiert hängt oft noch eine Seite daran.
            return "https://${uri.authority.lowercase()}"
        }
    }
}
