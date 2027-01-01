package de.lauftakt.server

import de.lauftakt.FitSamples
import de.lauftakt.RunSamples
import de.lauftakt.history.GarminRun
import de.lauftakt.history.RunParser
import de.lauftakt.rating.Feeling
import de.lauftakt.rating.RunRating
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RunTest {
    @get:Rule val folder = TemporaryFolder()
    private val clock = Clock.fixed(Instant.parse("2026-12-31T12:00:00Z"), ZoneOffset.UTC)
    private val data by lazy { folder.root.toPath().resolve("data") }
    private val db by lazy { Database(data) }
    private val accounts by lazy { Accounts(db, clock) }
    private val store by lazy { RunStore(db, data, clock) }
    private lateinit var anna: User
    private lateinit var bert: User

    @Before fun users() {
        anna = accounts.createUser("anna", "nur zum testen", "Europe/Berlin", Role.USER)
        bert = accounts.createUser("bert", "nur zum testen", "Europe/Berlin", Role.ADMIN)
    }

    @After fun close() = db.close()

    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip -> files.forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes) } }
    }.toByteArray()

    private fun import(bytes: ByteArray, user: User = anna): ImportResult =
        store.import(user.id, folder.newFile().toPath().also { Files.write(it, bytes) })

    private fun ids(user: User = anna) = store.list(user.id).map { it.summary.startedAtMs }
    private fun files() = data.resolve("runs/${anna.id}").toFile().list()!!.sorted()

    /** Aufzeichnung der App zum Lauf aus [FitSamples], 3 s später begonnen und ohne Puls, Höhe und Strecke. */
    private val own = (sequenceOf(RunSamples.HEADER) + RunSamples.run(1791, FitSamples.START_MS + 3000) { 3.0 }).joinToString("\n")

    @Test fun backupIsImportedOnce() {
        val a = RunSamples.file(900, 1_000_000)
        val rating = RunRating(7, Feeling.GOOD, "Beine schwer")
        val backup = zip("lauftakt_a.csv" to a.toByteArray(), "rating_1000000.json" to rating.toJson().toByteArray(), "lauftakt_b.csv" to RunSamples.sensorRun().toByteArray())
        assertEquals(ImportResult(added = 2, ratings = 1), import(backup))
        assertEquals(ImportResult(known = 2), import(backup))
        assertEquals(listOf(RunSamples.START + 2000, 1_000_000L), ids())
        val (record, stored) = store.load(anna.id, 1_000_000)!!
        assertEquals(RunParser.parse(a.lineSequence()), record)
        assertEquals(rating, stored)
        // Was hier steht, gewinnt gegen ältere Angaben aus einer Sicherung.
        assertEquals(0, import(zip("rating_1000000.json" to RunRating(1).toJson().toByteArray())).ratings)
        assertEquals(rating, store.load(anna.id, 1_000_000)!!.second)
    }

    @Test fun ratingsAreFoundByName() {
        assertEquals(5L, RunRating.runId(RunRating.fileName(5)))
        for (name in listOf("rating_5.csv", "rating_.json", "xrating_5.json", "weather_5.json")) assertNull(name, RunRating.runId(name))
    }

    @Test fun runsBelongToTheirUser() {
        import(RunSamples.file(900, 1_000_000).toByteArray())
        assertEquals(emptyList<Long>(), ids(bert))
        assertNull(store.load(bert.id, 1_000_000))
        assertEquals("derselbe Zeitpunkt bei einem anderen Nutzer", 1, import(RunSamples.file(800, 1_000_000).toByteArray(), bert).added)
        assertEquals(900, store.load(anna.id, 1_000_000)!!.first.distanceM)
        assertEquals(800, store.load(bert.id, 1_000_000)!!.first.distanceM)
    }

    @Test fun garminCompletesRecording() {
        import(own.toByteArray())
        assertNull(store.load(anna.id, ids().single())!!.first.contactMs)
        assertEquals(ImportResult(completed = 1), import(zip("1_ACTIVITY.fit" to FitSamples.fit(form = true))))
        val run = store.load(anna.id, FitSamples.START_MS + 3000)!!.first
        assertEquals(272, run.contactMs)
        assertNotNull(run.targetPaceSeconds)
        assertEquals(ImportResult(known = 1), import(FitSamples.fit(form = true)))
        assertEquals(1, ids().size)
    }

    @Test fun recordingReplacesTheSameRunFromGarmin() {
        assertEquals(ImportResult(added = 1), import(FitSamples.fit(form = true)))
        assertEquals(ImportResult(known = 1), import(FitSamples.fit(form = true)))
        assertEquals(listOf(FitSamples.START_MS), ids())
        import(zip("rating_${FitSamples.START_MS}.json" to RunRating(5).toJson().toByteArray()))
        assertEquals(ImportResult(completed = 1), import(own.toByteArray()))
        val id = FitSamples.START_MS + 3000
        assertEquals(listOf(id), ids())
        val (run, rating) = store.load(anna.id, id)!!
        assertEquals(272, run.contactMs)
        assertNotNull(run.targetPaceSeconds)
        assertEquals(RunRating(5), rating)
        assertEquals(listOf("$id.csv.gz", "$id.fit.gz"), files())
    }

    @Test fun laterBackupMayHoldMore() {
        import(own.toByteArray())
        val better = GarminRun.read(FitSamples.fit(form = true)).complete(own.lines())!!
        assertEquals(ImportResult(completed = 1), import(better.toByteArray()))
        assertEquals("die ärmere Fassung ändert nichts mehr", ImportResult(known = 1), import(own.toByteArray()))
        assertEquals(272, store.load(anna.id, ids().single())!!.first.contactMs)
    }

    @Test fun brokenFilesAreCounted() {
        assertEquals(ImportResult(unreadable = 1), import("kein Lauf".toByteArray()))
        assertEquals(ImportResult(unreadable = 1), import(ByteArray(0)))
        assertEquals(ImportResult(otherSports = 1), import(FitSamples.fit(sport = 2)))
        assertEquals(ImportResult(unreadable = 1), import(FitSamples.fit().copyOf(500)))
        val good = zip("a.csv" to RunSamples.file(900, 1_000_000).toByteArray(), "../../b.csv" to RunSamples.file(900, 9_000_000).toByteArray(), "liesmich.txt" to "x".toByteArray())
        assertEquals(ImportResult(added = 2, unreadable = 1), import(good))
        assertEquals(listOf("1000000.csv.gz", "9000000.csv.gz"), files())
        assertTrue(import(good.copyOf(good.size / 3)).unreadable > 0)
        // Zeitpunkte, mit denen sich kein Datum bilden lässt
        assertEquals(1, import(RunSamples.file(900, Long.MAX_VALUE / 2).toByteArray()).unreadable)
    }

    @Test fun outdatedSummariesAreRenewed() {
        import(RunSamples.sensorRun().toByteArray())
        val before = store.list(anna.id).single().summary
        db.transaction { update("UPDATE runs SET summary = '{}', summary_version = 0") }
        store.refresh()
        assertEquals(before, store.list(anna.id).single().summary)
        assertTrue(before.hasRoute && before.route.isNotEmpty())
    }

    @Test fun existingDatabaseIsUpgradedWithCopy() {
        val old = folder.newFolder("alt").toPath()
        java.sql.DriverManager.getConnection("jdbc:sqlite:${old.resolve("lauftakt.db")}").use { connection ->
            Database.MIGRATIONS.first().forEach { connection.update(it) }
            connection.update("INSERT INTO users (name, role, timezone, created_at) VALUES ('anna', 'admin', 'UTC', 1)")
            connection.update("PRAGMA user_version = 1")
        }
        Database(old).use {
            assertTrue(Accounts(it).hasUsers())
            assertEquals(emptyList<StoredRun>(), RunStore(it, old).list(1))
        }
        assertTrue(Files.exists(old.resolve("backup/before-migration-1.db")))
    }

    @Test fun exportComesBackComplete() {
        import(FitSamples.fit())
        import(RunSamples.file(900, 1_000_000).toByteArray())
        // Dieselbe Uhrzeit vor und nach der Umstellung auf Winterzeit.
        val autumn = Instant.parse("2026-10-25T00:30:00Z").toEpochMilli()
        for (id in listOf(autumn, autumn + 3_600_000)) import(RunSamples.file(900, id).toByteArray())
        val rating = RunRating(7, Feeling.GOOD, "Beine schwer")
        store.rate(anna.id, 1_000_000, rating.toJson())
        store.delete(anna.id, import(RunSamples.file(900, 7_000_000).toByteArray()).let { 7_000_000L })
        fun export(user: User) = ByteArrayOutputStream().also { store.export(user.id, java.time.ZoneId.of("Europe/Berlin"), it) }.toByteArray()
        assertEquals(ImportResult(added = 4, ratings = 1), import(export(anna), bert))
        assertEquals(ids(), ids(bert))
        for (id in ids()) assertEquals(String(store.csv(anna.id, id)!!), String(store.csv(bert.id, id)!!))
        assertEquals(rating, store.find(bert.id, 1_000_000)!!.rating)
        Files.delete(data.resolve("runs/${anna.id}/1000000.csv.gz"))
        val names = java.util.zip.ZipInputStream(export(anna).inputStream()).use { zip -> generateSequence { zip.nextEntry?.name }.toList() }
        assertTrue("MISSING_RUNS.txt" in names)
    }

    @Test fun exportsBelongToTheUser() {
        import(RunSamples.file(900, 1_000_000).toByteArray())
        server {
            suspend fun load(path: String, user: User?) = get(path) { user?.let { header(HttpHeaders.Cookie, "__Host-lauftakt=${accounts.startSession(it, "Test")}") } }
            val one = load("/api/runs/1000000/csv", anna)
            assertEquals(String(store.csv(anna.id, 1_000_000)!!), one.bodyAsText())
            assertTrue(one.headers[HttpHeaders.ContentDisposition]!!.let { it.startsWith("attachment") && "lauftakt_1970-01-01_01-16-40.csv" in it })
            assertEquals(HttpStatusCode.NotFound, load("/api/runs/1000000/csv", bert).status)
            assertEquals(HttpStatusCode.Unauthorized, load("/api/runs/export", null).status)
            val all = load("/api/runs/export", anna)
            assertEquals(HttpStatusCode.OK, all.status)
            assertTrue("lauftakt_2026-12-31.zip" in all.headers[HttpHeaders.ContentDisposition]!!)
        }
    }

    private fun server(map: MapSource? = MapSource.openStreetMap(), block: suspend HttpClient.() -> Unit) = testApplication {
        application { lauftakt(Config(URL, data, null, map = map), accounts, Administration(db, clock), Recovery(db, clock), store, "code", clock) }
        client.block()
    }

    private fun cookie(user: User) = "__Host-lauftakt=${accounts.startSession(user, "Test")}"
    private suspend fun HttpClient.read(path: String, cookie: String?): HttpResponse = get(path) { cookie?.let { header(HttpHeaders.Cookie, it) } }

    @Test fun uploadAndReadOverHttp() = server {
        val anna = cookie(anna)
        suspend fun upload(cookie: String?, origin: String? = URL) = post("/api/runs/import") {
            cookie?.let { header(HttpHeaders.Cookie, it) }
            origin?.let { header(HttpHeaders.Origin, it) }
            setBody(zip("a.csv" to RunSamples.sensorRun().toByteArray(), "b.csv" to RunSamples.file(100, 1_000_000).toByteArray(), "c.bin" to ByteArray(200_000) { it.toByte() }))
        }
        assertEquals(HttpStatusCode.Unauthorized, upload(null).status)
        assertEquals(HttpStatusCode.Forbidden, upload(anna, null).status)
        assertEquals(ImportResult(added = 2, unreadable = 1), Json.decodeFromString<ImportResult>(upload(anna).bodyAsText()))

        val row = Json.decodeFromString<List<RunRow>>(read("/api/runs", anna).bodyAsText()).first()
        // 30.12.2026 um 14:22 Uhr in Berlin
        assertEquals("Nachmittagslauf", row.name)
        assertTrue(row.hasRoute)
        val answer = Json.decodeFromString<RunAnswer>(read("/api/runs/${row.id}", anna).bodyAsText())
        val record = RunParser.parse(RunSamples.sensorRun().lineSequence())!!
        assertEquals(listOf(record.distanceM, record.paceSeconds, record.heartRate, record.ascentM), listOf(answer.distanceM, answer.pace, answer.heartRate, answer.ascentM))
        assertEquals(record.points.map { it.pace }, answer.course.pace)
        assertTrue(answer.course.slope[10]!! > 0 && answer.course.slope.let { it[it.size - 10]!! } < 0)
        for (path in listOf("/api/runs", "/api/runs/${row.id}", "/api/stats?period=week", "/api/calendar", "/api/weekly?weeks=12", "/api/map")) assertEquals(path, HttpStatusCode.Unauthorized, read(path, null).status)
        for (id in listOf("${row.id}", "0", "x")) assertEquals(HttpStatusCode.NotFound, read("/api/runs/$id", cookie(bert)).status)
        assertEquals("[]", read("/api/runs", cookie(bert)).bodyAsText())
    }

    @Test fun statisticsFollowTheTimezoneOfTheUser() {
        // Sonntag, 27.12.2026 um 23:30 Uhr UTC: In Berlin ist schon Montag, also diese Woche.
        import(RunSamples.file(5000, Instant.parse("2026-12-27T23:30:00Z").toEpochMilli()).toByteArray())
        import(RunSamples.file(150, 1_000_000).toByteArray())
        import(RunSamples.file(4000, Instant.parse("2026-12-01T10:00:00Z").toEpochMilli()).toByteArray())
        server {
            val cookie = cookie(anna)
            suspend fun stats(query: String) = Json.decodeFromString<StatsAnswer>(read("/api/stats?$query", cookie).bodyAsText())
            val week = stats("period=week")
            assertEquals("28. Dez. – 3. Jan.", week.title)
            assertEquals(5000, week.summary.distanceM)
            assertEquals(listOf(5000, 0, 0, 0, 0, 0, 0), week.buckets.map { it.summary.distanceM })
            assertEquals(0, week.previousDistanceM)
            assertTrue(week.hasEarlier)
            assertEquals(0, stats("period=week&offset=-1").summary.runs)
            suspend fun records(id: Long) = Json.decodeFromString<RunAnswer>(read("/api/runs/$id", cookie).bodyAsText()).records
            val newest = ids().max()
            assertEquals(listOf(NewRecordAnswer("longest_run", null, 5000, 4000, false)), records(newest))
            for (id in ids() - newest) assertEquals("$id", emptyList<NewRecordAnswer>(), records(id))
            val token = Shares(db).start(anna.id, newest, true)!!.token
            assertTrue("nicht für Fremde", "\"records\":[]" in read("/api/shared/$token", null).bodyAsText())
            val weekly = Json.decodeFromString<WeeklyAnswer>(read("/api/weekly?weeks=12", cookie).bodyAsText())
            assertEquals(12, weekly.weeks.size)
            assertEquals("in Berlin schon die neue Woche", listOf(4000, 0, 0, 0, 5000), weekly.weeks.takeLast(5).map { it.distanceM })
            assertEquals("28. Dez. – 3. Jan.\n5,00 km · 28 min", weekly.weeks.last().text)
            for (bad in listOf("", "?weeks=13", "?weeks=x")) assertEquals(bad, HttpStatusCode.BadRequest, read("/api/weekly$bad", cookie).status)
            suspend fun calendar(query: String) = Json.decodeFromString<CalendarAnswer>(read("/api/calendar$query", cookie).bodyAsText())
            val month = calendar("")
            assertEquals("Dezember 2026", month.title)
            // In Berlin begann der Lauf am 28., in UTC noch am 27.
            assertEquals(listOf(1, 28), month.days.filter { it.runs.isNotEmpty() }.map { it.day })
            assertEquals(newest, month.days[27].runs.single().id)
            assertEquals(1, month.days.count { it.today })
            assertFalse(month.hasEarlier)
            assertEquals(0, calendar("?offset=-1").days.count { it.today || it.runs.isNotEmpty() })
            for (bad in listOf("1", "x", "-9999")) assertEquals(bad, HttpStatusCode.BadRequest, read("/api/calendar?offset=$bad", cookie).status)
            val total = stats("period=total&offset=-3")
            assertEquals("kurze Aufzeichnungen zählen nicht", 2, total.summary.runs)
            assertFalse(total.hasEarlier)
            assertEquals(5000, total.records.single { it.kind == "longest_run" }.value)
            assertEquals("unabhängig vom Zeitraum", week.streak, total.streak)
            assertEquals(1 to "Woche in Folge", week.streak.let { it.weeks to it.unit })
            assertEquals(listOf(true, false, false, false, true), week.streak.recent.takeLast(5))
            assertTrue(total.records.any { it.kind == "best_time" && it.meters == 1000 && it.runId != null })
            for (bad in listOf("", "period=tag", "period=week&offset=1", "period=week&offset=x")) assertEquals(bad, HttpStatusCode.BadRequest, read("/api/stats?$bad", cookie).status)
        }
    }

    @Test fun mapSourceIsAllowedOnlyWhenInUse() {
        server {
            assertTrue(get("/health").headers["Content-Security-Policy"]!!.contains("img-src 'self' data: https://tile.openstreetmap.org;"))
            assertTrue(read("/api/map", cookie(anna)).bodyAsText().contains("tile.openstreetmap.org/{z}"))
        }
        server(null) {
            assertTrue(get("/health").headers["Content-Security-Policy"]!!.contains("img-src 'self' data:;"))
            assertEquals("""{"source":null}""", read("/api/map", cookie(anna)).bodyAsText())
        }
        fun map(vararg env: Pair<String, String>) = Config.fromEnvironment(mapOf("LAUFTAKT_URL" to URL, *env)).map
        assertEquals("https://basemaps.cartocdn.com", map("LAUFTAKT_CARTO_KEY" to "a b")!!.host)
        assertNull(map("LAUFTAKT_MAP" to "off", "LAUFTAKT_CARTO_KEY" to "a"))
        fun app(vararg env: Pair<String, String>) = Config.fromEnvironment(mapOf("LAUFTAKT_URL" to URL, *env)).appMapKey
        assertNull(app("LAUFTAKT_CARTO_KEY" to " "))
        assertEquals("a", app("LAUFTAKT_CARTO_KEY" to "a"))
    }

    private companion object {
        const val URL = "https://lauf.example.de"
    }
}
