package de.lauftakt.server

import de.lauftakt.FitSamples
import de.lauftakt.RunSamples
import de.lauftakt.rating.Feeling
import de.lauftakt.rating.RunRating
import de.lauftakt.social.Audience
import de.lauftakt.social.Likes
import de.lauftakt.social.MailBlock
import de.lauftakt.social.Notice
import de.lauftakt.social.Notices
import de.lauftakt.social.Privacy
import de.lauftakt.sync.FollowChange
import de.lauftakt.sync.RemoteRun
import de.lauftakt.sync.ServerClient
import de.lauftakt.sync.ServerException
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import javax.imageio.ImageIO

/** Der Zugriff der App ([ServerClient]) gegen einen echten Server über das Netz. */
class AppTest {
    private class TestClock(var now: Instant = Instant.parse("2026-12-31T12:00:00Z")) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = this
        override fun instant() = now
    }

    @get:Rule val folder = TemporaryFolder()
    private val clock = TestClock()
    private val data by lazy { folder.root.toPath().resolve("data") }
    private val db by lazy { Database(data) }
    private val accounts by lazy { Accounts(db, clock) }
    private val store by lazy { RunStore(db, data, clock) }
    private val port = ServerSocket(0).use { it.localPort }
    private val url = "http://localhost:$port"
    private lateinit var anna: User
    private val server by lazy {
        embeddedServer(Netty, port = port, host = "localhost") {
            lauftakt(Config(url, data, null, appMapKey = "karte&1", updateKey = "github&1"), accounts, Administration(db, clock), Recovery(db, clock), store, "code", clock)
        }
    }

    @Before fun start() {
        anna = accounts.createUser("anna", "nur zum testen", "Europe/Berlin", Role.USER)
        server.start()
    }

    @After fun stop() {
        server.stop(0, 0)
        db.close()
    }

    private val web = HttpClient.newHttpClient()
    private fun browser(token: String?, path: String, body: String? = null, origin: String? = url, bearer: String? = null): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI(url + path)).header("Content-Type", "application/json")
        token?.let { request.header("Cookie", "lauftakt=$it") }
        bearer?.let { request.header("Authorization", "Bearer $it") }
        if (body != null) request.POST(HttpRequest.BodyPublishers.ofString(body)).apply { origin?.let { header("Origin", it) } }
        return web.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun challenge(verifier: String) =
        Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

    private fun code(session: String, verifier: String = VERIFIER) =
        browser(session, "/api/app/code", """{"challenge":"${challenge(verifier)}","device":"SM-S911B<b>"}""")
            .also { assertEquals(it.body(), 200, it.statusCode()) }.body().substringAfter("code\":\"").substringBefore('"')

    private fun connect(user: User = anna): Pair<ServerClient, String> {
        val token = ServerClient(url).login(code(accounts.startSession(user, "Firefox")), VERIFIER).also { assertEquals(user.name, it.second) }.first
        return ServerClient(url, token) to token
    }

    private fun problem(action: () -> Unit) = assertThrows(ServerException::class.java) { action() }.problem

    @Test fun appSyncsShoes() {
        val (client, _) = connect()
        assertEquals(emptyMap<String, Any>(), client.state().shoes)
        val box = de.lauftakt.shoes.ShoeBox().save(de.lauftakt.shoes.Shoe("s", "Pegasus", "43", 5000), true, 1000)
        client.sendShoes(box.entries)
        assertEquals(box.entries, client.state().shoes)
    }

    @Test fun appFollowsPeopleAndOpensTheirRuns() {
        val bert = accounts.createUser("bert", "nur zum testen", "Europe/Berlin", Role.USER)
        val (client, _) = connect()
        val (theirs, _) = connect(bert)
        val csv = de.lauftakt.RunSamples.file(900, 1_000_000)
        client.upload(csv.toByteArray())
        client.nameRun(1_000_000, de.lauftakt.sync.SharedSetting("Runde & mehr", 1000))
        client.changePrivacy(Audience.FOLLOWERS, null)
        assertEquals(0, client.state().requests)
        val found = theirs.findPeople("ann").single()
        assertEquals(de.lauftakt.sync.Person(anna.id, "anna", "anna"), found)
        assertEquals(emptyList<Any>(), theirs.findPeople("ä&b=c"))
        theirs.changeFollow(anna.id, FollowChange.FOLLOW)
        assertTrue(theirs.people().following.single().requested)
        assertNull(theirs.person(anna.id).runs)
        assertEquals(ServerException.Problem.REJECTED, problem { theirs.seenRun(anna.id, 1_000_000) })
        assertEquals(1, client.state().requests)
        assertEquals(Notices(blocked = MailBlock.SERVER), client.state().notices)
        assertEquals(Notice.OFF, client.changeFollowNotice(Notice.OFF).follow)
        assertEquals(Notice.OFF, client.state().notices!!.follow)
        assertEquals(ServerException.Problem.REJECTED, problem { client.changeFollowNotice(Notice.EMAIL) })
        client.changeFollow(bert.id, FollowChange.ACCEPT)
        assertEquals("bert", client.people().followers.single().username)
        val row = theirs.person(anna.id).runs!!.single()
        assertEquals("Runde & mehr" to 900, row.name to row.distanceM)
        val seen = theirs.seenRun(anna.id, row.id)
        assertEquals("Runde & mehr", seen.name)
        assertEquals(de.lauftakt.history.RunParser.parse(csv.lineSequence()), de.lauftakt.history.RunParser.parse(seen.csv.lineSequence()))
        assertEquals(Likes(0, false), seen.likes)
        assertEquals(emptyMap<Long, List<String>>(), client.state().likes)
        assertEquals(Likes(1, true), theirs.like(anna.id, row.id, true))
        assertEquals(Likes(1, true), theirs.seenRun(anna.id, row.id).likes)
        assertEquals(1, theirs.person(anna.id).runs!!.single().likes)
        assertEquals(mapOf(row.id to listOf("bert")), client.state().likes)
        assertTrue(client.state().feed)
        assertEquals(listOf("anna" to true), theirs.feed().let { assertNull(it.next); it.entries.map { e -> e.person!!.username to e.run.liked!! } })
        assertEquals(listOf(null to 1), client.feed().entries.map { it.person to it.run.likes })
        assertEquals(0, client.feed(before = row.id).entries.size)
        assertEquals(Likes(0, false), theirs.like(anna.id, row.id, false))
        assertEquals(0L, theirs.person(anna.id).person.picture)
        assertEquals(ServerException.Problem.REJECTED, problem { theirs.personPicture(anna.id) })
        val picture = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(600, 600, BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray()
        val version = client.savePicture(picture).picture
        client.changePrivacy(null, null, Audience.FOLLOWERS)
        assertEquals(version, theirs.people().following.single().picture)
        assertArrayEquals(client.picture(), theirs.personPicture(anna.id))
        client.changeBio("Morgens & abends")
        assertEquals("", theirs.person(anna.id).person.bio)
        client.changePrivacy(null, null, bio = Audience.FOLLOWERS)
        assertEquals("Morgens & abends", theirs.person(anna.id).person.bio)
        assertEquals("die eigenen bleiben leer", 0, theirs.state().runs.size)
        client.changeFollow(bert.id, FollowChange.REMOVE)
        assertNull(theirs.person(anna.id).runs)
    }

    @Test fun appNamesRuns() {
        val (client, _) = connect()
        client.upload(de.lauftakt.RunSamples.file(900, 1_000_000).toByteArray())
        fun title() = client.state().runs[1_000_000]!!.title
        assertEquals(de.lauftakt.sync.SharedSetting("", 0), title())
        client.nameRun(1_000_000, de.lauftakt.sync.SharedSetting("Vom Handy", 1000))
        client.nameRun(1_000_000, de.lauftakt.sync.SharedSetting("Veraltet", 999))
        assertEquals(de.lauftakt.sync.SharedSetting("Vom Handy", 1000), title())
        assertEquals(ServerException.Problem.REJECTED, problem { client.nameRun(1_000_000, de.lauftakt.sync.SharedSetting("x".repeat(81), 2000)) })
    }

    @Test fun appSyncsPictures() {
        val (client, _) = connect()
        client.upload(de.lauftakt.RunSamples.file(900, 1_000_000).toByteArray())
        assertEquals(emptySet<Any>(), client.state().photos)
        val jpeg = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(java.awt.image.BufferedImage(9, 9, java.awt.image.BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray()
        val photo = de.lauftakt.photo.Photo(1_000_000, "5-0123456789abcdef")
        client.sendPhoto(photo, jpeg)
        assertEquals(setOf(photo), client.state().photos)
        assertTrue(jpeg.contentEquals(client.photo(photo)))
        assertEquals(ServerException.Problem.REJECTED, problem { client.sendPhoto(photo.copy(run = 5), jpeg) })
        // Mehr, als in eine Anfrage passt; zu unbekannten Bildern nimmt der Server nichts an.
        client.sendCaptions((1..400).associate { "photo_1_$it-0123456789abcdef.jpg" to de.lauftakt.sync.SharedSetting("ü".repeat(200), 5) } + (photo.fileName to de.lauftakt.sync.SharedSetting("Am Kanal", 5)))
        assertEquals(mapOf(photo.fileName to de.lauftakt.sync.SharedSetting("Am Kanal", 5)), client.state().captions)
        client.deletePhoto(photo)
        client.deletePhoto(photo)
        assertEquals(emptyMap<String, Any>(), client.state().captions)
        client.sendPhoto(photo, jpeg)
        assertEquals("gelöscht bleibt gelöscht", emptySet<Any>() to setOf(photo), client.state().let { it.photos to it.deletedPhotos })
    }

    @Test fun appSharesRuns() {
        val (client, _) = connect()
        client.upload(de.lauftakt.RunSamples.file(900, 1_000_000).toByteArray())
        assertTrue(client.state().sharing)
        assertEquals(de.lauftakt.sync.SharedLink(hours = 48), client.sharedLink(1_000_000))
        val link = client.share(1_000_000, hideEnds = false)
        assertTrue(link.url!!.startsWith("$url/shared/") && !link.hideEnds)
        assertEquals(clock.millis() + Duration.ofHours(48).toMillis(), link.until)
        assertEquals(link, client.sharedLink(1_000_000))
        assertEquals(200, browser(null, link.url!!.removePrefix(url).replace("/shared/", "/api/shared/")).statusCode())
        client.unshare(1_000_000)
        assertEquals(null, client.sharedLink(1_000_000).url)
        assertEquals(ServerException.Problem.REJECTED, problem { client.share(5, true) })
    }

    @Test fun serverIsRecognized() {
        ServerClient(url).check()
        db.transaction { update("DELETE FROM users") }
        assertTrue("nicht eingerichtet" in assertThrows(ServerException::class.java) { ServerClient(url).check() }.message!!)
        assertEquals(ServerException.Problem.UNREACHABLE, problem { ServerClient("http://localhost:${ServerSocket(0).use { it.localPort }}").check() })
    }

    @Test fun codeWorksOnceAndOnlyWithTheSecretOfTheApp() {
        val session = accounts.startSession(anna, "Firefox")
        assertEquals(ServerException.Problem.UNSUITABLE, problem { ServerClient(url).login(code(session), "geraten") })
        val old = code(session)
        val code = code(session)
        assertThrows("nur der letzte gilt", ServerException::class.java) { ServerClient(url).login(old, VERIFIER) }
        ServerClient(url).login(code, VERIFIER)
        assertThrows(ServerException::class.java) { ServerClient(url).login(code, VERIFIER) }
        val late = code(session)
        clock.now += Duration.ofMinutes(6)
        assertThrows(ServerException::class.java) { ServerClient(url).login(late, VERIFIER) }
        // Wer sich im Browser abmeldet, zieht auch die Erlaubnis zurück.
        val orphan = code(session)
        db.transaction { update("DELETE FROM sessions WHERE app = 0") }
        assertThrows(ServerException::class.java) { ServerClient(url).login(orphan, VERIFIER) }
        assertEquals(401, browser(null, "/api/app/code", """{"challenge":"${challenge(VERIFIER)}","device":"x"}""").statusCode())
        val fresh = accounts.startSession(anna, "Firefox")
        assertEquals(403, browser(fresh, "/api/app/code", """{"challenge":"${challenge(VERIFIER)}","device":"x"}""", origin = "https://boese.example").statusCode())
        assertEquals(422, browser(fresh, "/api/app/code", """{"challenge":"kurz","device":"x"}""").statusCode())
    }

    @Test fun keysOfAppAndBrowserAreNotInterchangeable() {
        val session = accounts.startSession(anna, "Firefox")
        val (_, token) = connect()
        for (path in listOf("/api/me", "/api/runs", "/api/me/devices")) {
            assertEquals(path, 401, browser(token, path).statusCode())
            assertEquals(path, 401, browser(null, path, bearer = token).statusCode())
        }
        assertEquals(401, browser(session, "/api/sync").statusCode())
        assertEquals(401, browser(null, "/api/sync", bearer = session).statusCode())
        assertEquals(401, browser(session, "/api/sync/logout", "{}", origin = null).statusCode())
        assertEquals(200, browser(null, "/api/sync", bearer = token).statusCode())
        assertTrue(browser(session, "/api/me/devices").body().contains("Lauftakt-App auf SM-S911Bb"))
    }

    @Test fun appStaysLoggedInUntilItIsRemoved() {
        val (client, token) = connect()
        clock.now += Duration.ofDays(300)
        client.state()
        clock.now += Duration.ofDays(300)
        assertEquals("anna", client.state().user)
        val device = accounts.devices(anna).single { "App" in it.name }
        accounts.endSession(anna, device.id)
        assertEquals(ServerException.Problem.LOGGED_OUT, problem { client.state() })
        val (second, _) = connect()
        second.logout()
        assertEquals(ServerException.Problem.LOGGED_OUT, problem { second.upload(ByteArray(3)) })
        val (third, _) = connect()
        db.transaction { update("UPDATE users SET locked = 1") }
        assertEquals(ServerException.Problem.LOGGED_OUT, problem { third.state() })
        assertNotEquals("", token)
    }

    @Test fun runsAndRatingsArrive() {
        val (client, _) = connect()
        val csv = RunSamples.file(900, 1_000_000).toByteArray()
        assertEquals(ServerClient.Uploaded.ADDED, client.upload(csv))
        assertEquals("Wiederholen ist gefahrlos", ServerClient.Uploaded.KNOWN, client.upload(csv))
        val rating = RunRating(7, Feeling.GOOD, "Beine \"schwer\"").toJson()
        client.rate(1_000_000, rating, 5000)
        assertEquals(mapOf(1_000_000L to RemoteRun(Accounts.digest(csv.decodeToString()), rating, 5000, title = de.lauftakt.sync.SharedSetting("", 0))), client.state().runs)
        assertArrayEquals(csv, client.download(1_000_000))
        client.rate(1_000_000, rating, Long.MAX_VALUE)
        assertEquals("vorgehende Uhr", clock.millis(), client.state().runs.values.single().ratingAt)
        assertEquals(900, store.load(anna.id, 1_000_000)!!.first.distanceM)
        client.rate(1_000_000, null)
        assertNull(client.state().runs.values.single().rating)
        assertEquals(ServerException.Problem.REJECTED, problem { client.upload("Unsinn".toByteArray()) })
        assertEquals(ServerException.Problem.REJECTED, problem { client.rate(5, rating) })
        assertEquals(ServerException.Problem.REJECTED, problem { client.rate(1_000_000, "{}") })
        assertEquals(ServerException.Problem.REJECTED, problem { client.upload(ByteArray(RunStore.MAX_BYTES + 1)) })
    }

    @Test fun usersStaySeparate() {
        val (first, _) = connect()
        first.upload(RunSamples.file(900, 1_000_000).toByteArray())
        val (second, _) = connect(accounts.createUser("bert", "nur zum testen", "UTC", Role.ADMIN))
        assertTrue(second.state().runs.isEmpty())
        assertEquals("karte&1", second.state().mapKey)
        assertEquals("github&1", second.state().updateKey)
        assertEquals(ServerException.Problem.REJECTED, problem { second.rate(1_000_000, RunRating(1).toJson()) })
        assertNull(store.load(anna.id, 1_000_000)!!.second)
        assertEquals(ServerException.Problem.REJECTED, problem { second.download(1_000_000) })
        second.delete(1_000_000)
        assertNotNull(store.load(anna.id, 1_000_000))
        assertFalse(store.purge(anna.id + 1, 1_000_000) || store.restore(anna.id + 1, 1_000_000))
    }

    /** Erst die FIT-Datei im Web importiert, dann kommt die eigene Aufzeichnung vom Handy. */
    @Test fun uploadReplacesTheSameRunFromGarmin() {
        store.import(anna.id, folder.newFile().toPath().also { Files.write(it, FitSamples.fit(form = true)) })
        val own = (sequenceOf(RunSamples.HEADER) + RunSamples.run(1791, FitSamples.START_MS + 3000) { 3.0 }).joinToString("\n")
        val (client, _) = connect()
        assertEquals(ServerClient.Uploaded.KNOWN, client.upload(own.toByteArray()))
        val (id, run) = client.state().runs.entries.single()
        assertEquals(FitSamples.START_MS + 3000, id)
        assertNotEquals("vom Server ergänzt", Accounts.digest(own), run.hash)
        assertEquals("andere Geräte entfernen das Doppel", setOf(FitSamples.START_MS), client.state().deleted)
    }

    @Test fun deletedRunsStayInTheTrashForThirtyDays() {
        val (client, _) = connect()
        val csv = RunSamples.file(900, 1_000_000).toByteArray()
        client.upload(csv)
        client.rate(1_000_000, RunRating(7).toJson())
        client.delete(1_000_000)
        client.delete(1_000_000)
        assertTrue(client.state().runs.isEmpty())
        assertEquals(setOf(1_000_000L), client.state().deleted)
        assertNull(store.load(anna.id, 1_000_000))
        assertEquals(ServerException.Problem.REJECTED, problem { client.download(1_000_000) })
        assertEquals("ein anderes Gerät", ServerClient.Uploaded.DELETED, client.upload(csv))
        assertEquals(1, store.import(anna.id, folder.newFile().toPath().also { Files.write(it, csv) }).trashed)
        assertEquals("bewusst wieder eingelesen", ServerClient.Uploaded.KNOWN, client.upload(csv, restore = true))
        assertEquals(RunRating(7), store.load(anna.id, 1_000_000)!!.second)
        assertTrue(client.state().deleted!!.isEmpty())

        client.delete(1_000_000)
        clock.now += Duration.ofDays(29)
        store.purgeOld()
        assertEquals(1, store.trash(anna.id).size)
        clock.now += Duration.ofDays(2)
        store.purgeOld()
        assertTrue(store.trash(anna.id).isEmpty())
        assertEquals(0, store.size(anna.id))
        assertEquals("die Löschmarke bleibt", setOf(1_000_000L), client.state().deleted)
        assertEquals(ServerClient.Uploaded.DELETED, client.upload(csv))
        assertEquals(ServerClient.Uploaded.ADDED, client.upload(csv, restore = true))
        assertTrue(client.state().deleted!!.isEmpty())
    }

    @Test fun appLearnsTheFirstName() {
        val (client, _) = connect()
        assertEquals("anna" to "", client.state().let { it.user to it.firstName })
        accounts.rename(anna, RealName("Anna Maria", "Berg"))
        assertEquals("anna" to "Anna Maria", client.state().let { it.user to it.firstName })
    }

    private fun image(width: Int, height: Int, format: String = "png"): ByteArray {
        val image = java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        // Links rot, Mitte grün, rechts blau: Nach dem Zuschnitt bleibt die Mitte.
        for (x in 0 until width) for (y in 0 until height) image.setRGB(x, y, if (x < (width - height) / 2) 0xff0000 else if (x >= (width + height) / 2) 0x0000ff else 0x00ff00)
        return java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(image, format, it) }.toByteArray()
    }

    @Test fun profileIsTheSameInAppAndBrowser() {
        val (client, _) = connect()
        val session = accounts.startSession(anna, "Firefox")
        assertEquals(de.lauftakt.sync.RemoteProfile("anna", timezone = "Europe/Berlin", privacy = Privacy(), bio = ""), client.state().profile)
        assertEquals(Privacy(Audience.EVERYONE), client.changePrivacy(Audience.EVERYONE, null).privacy)
        assertEquals(Privacy(Audience.EVERYONE, open = true), client.changePrivacy(null, true).privacy)
        assertEquals(Privacy(Audience.EVERYONE, open = true, picture = Audience.FOLLOWERS), client.changePrivacy(null, null, Audience.FOLLOWERS).privacy)
        assertEquals(Audience.EVERYONE, client.changePrivacy(null, null, bio = Audience.EVERYONE).privacy!!.bio)
        assertEquals("Zeile 1\nZeile 2", client.changeBio("Zeile 1\nZeile 2 ").bio)
        assertEquals("Zeile 1\nZeile 2", client.state().profile!!.bio)
        assertEquals(ServerException.Problem.REJECTED, problem { client.changeBio("x".repeat(151)) })
        assertTrue("\"privacy\":{\"runs\":\"everyone\",\"open\":true,\"picture\":\"followers\",\"bio\":\"everyone\"}" in browser(session, "/api/me").body())
        assertEquals("Asia/Tokyo", client.changeTimezone("Asia/Tokyo").timezone)
        assertTrue("\"timezone\":\"Asia/Tokyo\"" in browser(session, "/api/me").body())
        assertEquals(ServerException.Problem.REJECTED, problem { client.changeTimezone("Mond/Krater") })
        assertEquals("Anna" to "Berg", client.rename(" Anna", "Berg").let { it.firstName to it.lastName })
        assertTrue("\"firstName\":\"Anna\",\"lastName\":\"Berg\",\"picture\":0" in browser(session, "/api/me").body())
        assertEquals(ServerException.Problem.REJECTED, problem { client.picture() })

        val first = client.savePicture(image(900, 300))
        assertEquals(first, client.state().profile)
        assertTrue("\"picture\":${first.picture}" in browser(session, "/api/me").body())
        val saved = javax.imageio.ImageIO.read(client.picture().inputStream())
        assertEquals(512 to 512, saved.width to saved.height)
        for (x in listOf(20, 256, 490)) java.awt.Color(saved.getRGB(x, 256)).let { assertTrue("$x $it", it.green > 200 && it.red < 60 && it.blue < 60) }
        val request = HttpRequest.newBuilder(URI("$url/api/me/picture")).header("Cookie", "lauftakt=$session").build()
        val answer = web.send(request, HttpResponse.BodyHandlers.ofByteArray())
        assertEquals("image/jpeg", answer.headers().firstValue("Content-Type").get())
        assertArrayEquals(client.picture(), answer.body())
        assertTrue("neuer Stand in derselben Millisekunde", client.savePicture(image(300, 300, "jpeg")).picture > first.picture)

        // Andere sehen nichts davon.
        assertEquals(401, browser(null, "/api/me/picture").statusCode())
        val bert = accounts.startSession(accounts.createUser("bert", "nur zum testen", "UTC", Role.USER), "Firefox")
        assertEquals(404, browser(bert, "/api/me/picture").statusCode())
        assertEquals(0L, client.removePicture().picture)
        assertEquals(404, browser(session, "/api/me/picture").statusCode())
    }

    @Test fun onlyRealPicturesAreKept() {
        val (client, _) = connect()
        for (bad in listOf("<svg/>".toByteArray(), ByteArray(0), image(300, 300).copyOf(200), image(2049, 10))) assertEquals(ServerException.Problem.REJECTED, problem { client.savePicture(bad) })
        assertEquals(0L, client.state().profile!!.picture)
        // Angaben in der Datei, etwa der Aufnahmeort, überstehen das Speichern nicht.
        val jpeg = image(300, 300, "jpeg")
        val note = "Exif\u0000\u0000GEHEIMER-ORT".toByteArray(Charsets.ISO_8859_1)
        val marked = jpeg.copyOf(2) + byteArrayOf(0xff.toByte(), 0xe1.toByte(), 0, (note.size + 2).toByte()) + note + jpeg.copyOfRange(2, jpeg.size)
        client.savePicture(marked)
        assertFalse("GEHEIMER" in client.picture().toString(Charsets.ISO_8859_1))
        db.transaction { update("DELETE FROM users WHERE id = ?", anna.id) }
        assertEquals(0, db.transaction { query("SELECT 1 FROM pictures") {} }.size)
    }

    @Test fun trashInTheApp() {
        val (client, _) = connect()
        assertTrue(client.state().trash)
        for (id in listOf(1_000_000L, 2_000_000L)) { client.upload(RunSamples.file(900, id).toByteArray()); client.delete(id) }
        val row = client.trash().single { it.id == 1_000_000L }
        assertEquals(clock.millis() + Duration.ofDays(30).toMillis(), row.until)
        assertTrue(row.name.isNotEmpty() && row.distanceM > 0)
        client.restore(1_000_000)
        client.purge(2_000_000)
        assertTrue(client.trash().isEmpty())
        assertEquals(setOf(1_000_000L), client.state().runs.keys)
        assertEquals(setOf(2_000_000L), client.state().deleted)
        for (gone in listOf<() -> Unit>({ client.restore(1_000_000) }, { client.purge(1_000_000) })) assertEquals(ServerException.Problem.REJECTED, problem { gone() })
        val bert = accounts.createUser("bert", "nur zum testen", "UTC", Role.USER)
        client.delete(1_000_000)
        assertTrue("nur die eigenen", store.trash(bert.id).isEmpty() && store.trash(anna.id).size == 1)
    }

    @Test fun trashOverTheWeb() {
        val session = accounts.startSession(anna, "Firefox")
        val other = accounts.startSession(accounts.createUser("bert", "nur zum testen", "UTC", Role.USER), "Firefox")
        store.upload(anna.id, RunSamples.file(900, 1_000_000).byteInputStream())
        fun call(token: String?, method: String, path: String): Int {
            val request = HttpRequest.newBuilder(URI(url + path)).method(method, HttpRequest.BodyPublishers.noBody()).header("Origin", url)
            token?.let { request.header("Cookie", "lauftakt=$it") }
            return web.send(request.build(), HttpResponse.BodyHandlers.ofString()).statusCode()
        }
        assertEquals(404, call(session, "DELETE", "/api/trash/1000000"))
        assertEquals(401, call(null, "DELETE", "/api/runs/1000000"))
        assertEquals(404, call(other, "DELETE", "/api/runs/1000000"))
        assertEquals(204, call(session, "DELETE", "/api/runs/1000000"))
        assertEquals("[]", browser(session, "/api/runs").body())
        assertEquals("[]", browser(other, "/api/trash").body())
        assertTrue(browser(session, "/api/trash").body().contains("\"until\":${clock.millis() + Duration.ofDays(30).toMillis()}"))
        for ((method, path) in listOf("POST" to "/api/trash/1000000/restore", "DELETE" to "/api/trash/1000000")) {
            assertEquals(401, call(null, method, path))
            assertEquals(404, call(other, method, path))
        }
        assertEquals(204, call(session, "POST", "/api/trash/1000000/restore"))
        assertNotNull(store.load(anna.id, 1_000_000))
        call(session, "DELETE", "/api/runs/1000000")
        assertEquals(204, call(session, "DELETE", "/api/trash/1000000"))
        assertEquals(0, store.size(anna.id))
        assertEquals(1, store.import(anna.id, folder.newFile().toPath().also { Files.writeString(it, RunSamples.file(900, 1_000_000)) }).added)
    }

    /** Weichen beide Fassungen voneinander ab, geht die unterlegene nicht sofort verloren. */
    @Test fun inferiorRecordingIsKeptForAWhile() {
        val (client, _) = connect()
        client.upload(RunSamples.file(900, 1_000_000).toByteArray())
        client.upload(RunSamples.file(800, 1_000_000).toByteArray())
        client.upload(RunSamples.file(1000, 1_000_000).toByteArray())
        assertEquals(1000, store.load(anna.id, 1_000_000)!!.first.distanceM)
        val others = data.resolve("runs/${anna.id}/conflicts").toFile()
        assertEquals(2, others.list()!!.size)
        others.listFiles()!!.first().setLastModified(clock.millis() - Duration.ofDays(31).toMillis())
        others.listFiles()!!.last().setLastModified(clock.millis())
        store.purgeOld()
        assertEquals(1, others.list()!!.size)
    }

    /** Läufe aus der Zeit vor den Prüfsummen darf die App nicht noch einmal schicken. */
    @Test fun oldRunsGetTheirChecksum() {
        val csv = RunSamples.file(900, 1_000_000)
        store.upload(anna.id, csv.byteInputStream())
        db.transaction { update("UPDATE runs SET csv_hash = NULL, summary_version = 1") }
        store.refresh()
        assertEquals(Accounts.digest(csv), store.states(anna.id).single().hash)
        assertNotNull(store.load(anna.id, 1_000_000))
    }

    private companion object { const val VERIFIER = "geheimnis-der-app-0123456789-abcdefghijklmnop" }
}
