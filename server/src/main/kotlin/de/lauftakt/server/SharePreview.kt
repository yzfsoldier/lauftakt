package de.lauftakt.server

import de.lauftakt.Lang
import de.lauftakt.tr
import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.cacheControl
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Point2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * Vorschau geteilter Läufe in WhatsApp und anderen Programmen. Die führen die Weboberfläche nicht aus, deshalb müssen
 * Titel, Werte und Bild schon in der Seite stehen, als Open Graph.
 */
internal fun Route.sharedPage(config: Config, web: Path, shares: Shares, store: RunStore) = get("$SHARED_PAGE/{token}") {
    val token = call.parameters["token"].orEmpty()
    val page = withContext(Dispatchers.IO) {
        val page = Files.readString(web.resolve("index.html"))
        // Gilt der Link nicht, sagt das die Weboberfläche.
        sharedRun(token, shares, store)?.let { page.withPreview(it, config.origin, token) } ?: page
    }
    call.response.cacheControl(CacheControl.NoCache(null))
    call.respondText(page, ContentType.Text.Html)
}

internal fun Route.sharedPicture(config: Config, shares: Shares, store: RunStore) {
    // Nur mit CARTO-Schlüssel. Er bleibt auf dem Server, im Bild steht er nicht.
    val map = config.map?.takeIf { config.appMapKey != null }?.let(::PreviewMap)
    // Fertige Bilder, damit wiederholte Aufrufe desselben Links den Kartendienst nicht belasten.
    val recent = object : LinkedHashMap<String, ByteArray>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, ByteArray>) = size > 20
    }
    get("/shared/{token}/preview.jpg") {
        val token = call.parameters["token"].orEmpty()
        val image = withContext(Dispatchers.IO) {
            sharedRun(token, shares, store)?.let { shared ->
                val key = "$token ${shared.run.id} ${shared.hidden}"
                synchronized(recent) { recent[key] } ?: PreviewPicture.draw(shared.run.course, shared.hidden, map).also { synchronized(recent) { recent[key] = it } }
            }
        } ?: throw ApiError(HttpStatusCode.NotFound, tr("Diesen Link gibt es nicht oder nicht mehr.", "This link does not exist or no longer works."))
        call.respondBytes(image, ContentType.Image.JPEG)
    }
}

private fun String.withPreview(shared: VisibleRun, origin: String, token: String): String {
    val run = shared.run
    val title = "${run.name} · ${Lang.number("%.2f", run.distanceM / 1000.0)} km"
    val date = Instant.ofEpochMilli(run.id).atZone(shared.zone).format(Lang.date("d. MMMM yyyy", "d MMMM yyyy"))
    val text = listOfNotNull(
        clock(run.durationMs / 1000), if (run.pace > 0) "${clock(run.pace.toLong())} min/km" else null, run.heartRate?.let { tr("Puls $it", "heart rate $it") }, date,
    ).joinToString(" · ")
    val tags = listOf(
        "og:type" to "website", "og:site_name" to "Lauftakt", "og:title" to title, "og:description" to text, "og:url" to "$origin$SHARED_PAGE/$token",
        "og:image" to "$origin$SHARED_API/$token/preview.jpg", "og:image:type" to "image/jpeg",
        "og:image:width" to "${PreviewPicture.WIDTH}", "og:image:height" to "${PreviewPicture.HEIGHT}",
    ).joinToString("") { (name, value) -> "    <meta property=\"$name\" content=\"${value.escaped()}\" />\n" } +
        "    <meta name=\"description\" content=\"${text.escaped()}\" />\n    <meta name=\"twitter:card\" content=\"summary_large_image\" />\n"
    return replaceFirst("<title>Lauftakt</title>", Regex.escapeReplacement("<title>${title.escaped()}</title>")).replaceFirst("</head>", "$tags  </head>")
}

private fun clock(seconds: Long): String =
    if (seconds >= 3600) "%d:%02d:%02d".format(Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)

private fun String.escaped() = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

/** Lädt die Karte für Vorschaubilder. Liefert null, wenn etwas fehlt; dann bleibt es bei der Strecke allein. */
internal class PreviewMap(private val source: MapSource) {
    private val http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build()

    fun tiles(tiles: List<Tile>): Map<Tile, BufferedImage>? {
        val answers = tiles.associateWith { tile ->
            val url = source.url.replace("{z}", "${tile.z}").replace("{x}", "${tile.x}").replace("{y}", "${tile.y}")
            http.sendAsync(HttpRequest.newBuilder(URI(url)).header("User-Agent", AGENT).timeout(TIMEOUT).build(), HttpResponse.BodyHandlers.ofByteArray())
        }
        return try {
            answers.mapValues { (_, answer) ->
                val response = answer.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
                if (response.statusCode() != 200) throw IOException("Kartendienst meldet ${response.statusCode()}")
                ImageIO.read(response.body().inputStream()) ?: throw IOException("Kein Bild")
            }
        } catch (e: Exception) {
            if (e is InterruptedException) Thread.currentThread().interrupt()
            answers.values.forEach { it.cancel(true) }
            // Ohne Meldung des Fehlers selbst, denn darin könnte die Adresse mit dem Schlüssel stehen.
            LoggerFactory.getLogger(javaClass).warn("Karte für die Vorschau nicht geladen: {}", (e.cause ?: e).javaClass.simpleName)
            null
        }
    }

    private companion object {
        /** Messenger warten nur wenige Sekunden auf die Vorschau. */
        val TIMEOUT: Duration = Duration.ofSeconds(4)
        val AGENT = "PrivateRunTracker/$VERSION (server, personal use)"
    }
}

internal data class Tile(val z: Int, val x: Int, val y: Int)

/**
 * Zeichnet die Strecke auf die Karte von CARTO. Kacheln weiterzugeben oder zu speichern erlaubt CARTO nicht, ein fertiges Bild zur
 * Veranschaulichung schon, wenn die Quellenangabe darin lesbar ist (https://carto.com/legal/basemap-terms/, Abschnitt 9).
 * Die Angabe ist selbst ein Bild, weil es im Docker-Image keine Schrift geben muss.
 */
internal object PreviewPicture {
    const val WIDTH = 1200
    const val HEIGHT = 630
    /** Platz für die Strecke, auch im quadratischen Ausschnitt kleiner Vorschauen noch zu erkennen. */
    private const val BOX_WIDTH = 840.0
    private const val BOX_HEIGHT = 470.0
    private const val TILE = 512.0
    private const val MAX_ZOOM = 17
    private val GROUND = Color(0xf7f5f2)
    private val LINE = Color(0xb53a20)
    private val FINISH = Color(0x1b1d1f)
    private val LOGO by lazy { picture("/preview/logo.png") }
    private val SMALL_LOGO by lazy { picture("/mail/logo.png") }
    private val ATTRIBUTION by lazy { picture("/preview/attribution.png") }

    private fun picture(name: String): BufferedImage = PreviewPicture::class.java.getResourceAsStream(name)!!.use(ImageIO::read)

    /** [hidden]: Start und Ziel fehlen in [course], dann auch keine Punkte dafür zeichnen. */
    fun draw(course: Course, hidden: Boolean, map: PreviewMap? = null): ByteArray {
        val image = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            color = GROUND
            fillRect(0, 0, WIDTH, HEIGHT)
            val places = course.latitude.zip(course.longitude) { lat, lon -> if (lat == null || lon == null) null else mercator(lat, lon) }
            val known = places.filterNotNull()
            if (known.size > 1) {
                val view = View.around(known)
                if (map != null) map(view, map)
                route(places.map { it?.let(view::pixel) }, hidden)
                drawImage(SMALL_LOGO, 40, 40, null)
            } else {
                drawImage(LOGO, (WIDTH - LOGO.width) / 2, (HEIGHT - LOGO.height) / 2, null)
            }
            dispose()
        }
        return jpeg(image)
    }

    /** Die ganze Welt von 0 bis 1, wie bei Kartenkacheln. */
    private fun mercator(lat: Double, lon: Double) = Point2D.Double((lon + 180) / 360, (1 - ln(tan(PI / 4 + lat * PI / 360)) / PI) / 2)

    /** Ausschnitt der Welt; [size] ist ihre Breite in Pixeln. */
    private class View(private val center: Point2D.Double, val size: Double) {
        fun pixel(p: Point2D.Double) = Point2D.Double(WIDTH / 2 + (p.x - center.x) * size, HEIGHT / 2 + (p.y - center.y) * size)
        fun world(x: Double, y: Double) = Point2D.Double(center.x + (x - WIDTH / 2) / size, center.y + (y - HEIGHT / 2) / size)

        companion object {
            /** Steht jemand nur herum, soll daraus kein Gekritzel werden; näher gibt es auch keine Karte. */
            private val MAX_SIZE = TILE * (1 shl MAX_ZOOM)

            fun around(places: List<Point2D.Double>): View {
                val (left, right) = places.minOf { it.x } to places.maxOf { it.x }
                val (top, bottom) = places.minOf { it.y } to places.maxOf { it.y }
                return View(Point2D.Double((left + right) / 2, (top + bottom) / 2), minOf(BOX_WIDTH / (right - left), BOX_HEIGHT / (bottom - top), MAX_SIZE))
            }
        }
    }

    private fun Graphics2D.map(view: View, map: PreviewMap) {
        val zoom = (ln(view.size / TILE) / ln(2.0)).roundToInt().coerceIn(0, MAX_ZOOM)
        val count = 1 shl zoom
        val first = view.world(0.0, 0.0)
        val last = view.world(WIDTH.toDouble(), HEIGHT.toDouble())
        fun range(from: Double, to: Double) = floor(from * count).toInt().coerceAtLeast(0)..floor(to * count).toInt().coerceAtMost(count - 1)
        val tiles = range(first.x, last.x).flatMap { x -> range(first.y, last.y).map { y -> Tile(zoom, x, y) } }
        for ((tile, image) in map.tiles(tiles) ?: return) {
            // Auf ganze Pixel gerundet, sonst blieben Fugen zwischen den Kacheln.
            fun corner(x: Int, y: Int) = view.pixel(Point2D.Double(x.toDouble() / count, y.toDouble() / count)).let { it.x.roundToInt() to it.y.roundToInt() }
            val (x, y) = corner(tile.x, tile.y)
            val (right, bottom) = corner(tile.x + 1, tile.y + 1)
            drawImage(image, x, y, right - x, bottom - y, null)
        }
        drawImage(ATTRIBUTION, WIDTH - ATTRIBUTION.width, HEIGHT - ATTRIBUTION.height, null)
    }

    private fun Graphics2D.route(places: List<Point2D.Double?>, hidden: Boolean) {
        val path = Path2D.Double()
        var connected = false
        for (p in places) {
            if (p != null) if (connected) path.lineTo(p.x, p.y) else path.moveTo(p.x, p.y)
            connected = p != null
        }
        for ((width, paint) in listOf(22f to Color.WHITE, 12f to LINE)) {
            stroke = BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            color = paint
            draw(path)
        }
        if (!hidden) for ((p, paint) in listOf(places.first { it != null }!! to LINE, places.last { it != null }!! to FINISH)) {
            for ((size, fill) in listOf(40.0 to Color.WHITE, 26.0 to paint)) {
                color = fill
                fill(Ellipse2D.Double(p.x - size / 2, p.y - size / 2, size, size))
            }
        }
    }

    /** Mit Karte wäre ein PNG zu groß, WhatsApp zeigt dann kein Bild. */
    private fun jpeg(image: BufferedImage): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        return try {
            val settings = writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = 0.85f }
            ByteArrayOutputStream().also { out ->
                ImageIO.createImageOutputStream(out).use { writer.output = it; writer.write(null, IIOImage(image, null, null), settings) }
            }.toByteArray()
        } finally {
            writer.dispose()
        }
    }
}
