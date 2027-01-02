package de.lauftakt.ui

import de.lauftakt.tr
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.lauftakt.history.RunPoint
import de.lauftakt.map.MapSource
import de.lauftakt.map.MapTile
import de.lauftakt.map.PlacedTile
import de.lauftakt.map.RouteProjection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** Kehrt die Helligkeit um und behält die Farbtöne: Wasser bleibt blau, Wald grün. */
private val DarkMap = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.574f, -1.43f, -0.144f, 0f, 255f,
            -0.426f, -0.43f, -0.144f, 0f, 255f,
            -0.426f, -1.43f, 0.856f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/** Umriss der Strecke ohne Karte. Dabei gehen keine Positionen ins Internet. */
@Composable
fun RouteOutline(points: List<RunPoint>, windFrom: Int? = null) {
    Label(tr("Ring: Start, Punkt: Ziel. Norden ist oben.", "Ring: start, dot: finish. North is up.") + if (windFrom != null) tr(" Der Pfeil zeigt, wohin der Wind weht.", " The arrow shows where the wind is blowing.") else "")
    Route(points, windFrom, null, null, Modifier.fillMaxWidth().height(260.dp))
    RouteLegend(points)
}

/**
 * Karte mit der Strecke, Norden ist oben. [windFrom] zeichnet einen Pfeil in Windrichtung.
 * [top] und [bottom] sind verdeckt; die Strecke wird in den freien Teil eingepasst.
 * Mit [animate] läuft die Strecke beim Erscheinen einmal ab, danach folgt [onPlayed].
 * [onIncomplete] meldet, ob Kacheln fehlen. Die Quellenangabe muss der Aufrufer zeigen.
 */
@Composable
fun RouteMap(
    points: List<RunPoint>, windFrom: Int?, source: MapSource, loadTile: suspend (MapSource, MapTile) -> ImageBitmap?,
    modifier: Modifier = Modifier, top: Dp = 0.dp, bottom: Dp = 0.dp, onIncomplete: (Boolean) -> Unit = {},
    animate: Boolean = false, onPlayed: () -> Unit = {},
) = Route(points, windFrom, source, loadTile, modifier, top, bottom, onIncomplete, animate, onPlayed)

@Composable
fun MapAttribution(source: MapSource, modifier: Modifier = Modifier, /** Sonst bleibt das Tippen für das, worauf die Karte liegt. */ link: Boolean = true) {
    val links = LocalUriHandler.current
    Text(
        source.attribution,
        modifier.background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f))
            .then(if (link) Modifier.clickable { links.openUri(source.attributionUrl) } else Modifier)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelSmall,
    )
}

/** Farbskala der Strecke; ohne Tempowerte erscheint nichts. [dark] muss zur Karte passen, damit die Farben gleich sind. */
@Composable
fun RouteLegend(points: List<RunPoint>, dark: Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f) {
    val scale = remember(points) { PaceScale.of(points) } ?: return
    PaceLegend(scale, RouteColors.of(dark))
}

@Composable
private fun Route(
    points: List<RunPoint>, windFrom: Int?, source: MapSource?, loadTile: (suspend (MapSource, MapTile) -> ImageBitmap?)?,
    modifier: Modifier, top: Dp = 0.dp, bottom: Dp = 0.dp, onIncomplete: (Boolean) -> Unit = {},
    animate: Boolean = false, onPlayed: () -> Unit = {},
) {
    val places = remember(points) {
        points.mapNotNull { p -> p.latitude?.let { lat -> p.longitude?.let { lon -> lat to lon } } }
    }
    val paces = remember(points) { points.filter { it.latitude != null && it.longitude != null }.map { it.pace } }
    val scale = remember(points) { PaceScale.of(points) }
    if (places.size < 2) return
    val map = source != null
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val colors = RouteColors.of(dark)
    val still = MaterialTheme.colorScheme.outline
    // Je Teilstück die Farbe des Tempos an seinem Ende, grau im Stehen.
    val lines = remember(paces, scale, colors, still) {
        paces.drop(1).map { pace -> if (pace == null || scale == null) still else colors.at(scale.position(pace)) }
    }
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val ink = MaterialTheme.colorScheme.onSurface
    val wind = if (map) ink else MaterialTheme.colorScheme.onSurfaceVariant
    val report by rememberUpdatedState(onIncomplete)
    val played by rememberUpdatedState(onPlayed)
    // Anteil der Laufzeit. Die Punkte haben gleiche Zeitabstände, der Läufer ist also dort schneller, wo er es wirklich war.
    val progress = remember(places) { Animatable(if (animate) 0f else 1f) }
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val projection = remember(places, constraints, density, map, top, bottom) {
            with(density) {
                RouteProjection(
                    places, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(),
                    (if (map) 32.dp else 12.dp).toPx(), this.density, top.toPx(), bottom.toPx(),
                )
            }
        }
        val tiles = remember(projection, map) { if (map) projection.tiles() else emptyList() }
        val images = remember(projection, source) { mutableStateMapOf<MapTile, ImageBitmap>() }
        val route = remember(places, projection) { places.map { Offset(projection.x(it.second), projection.y(it.first)) } }
        var answered by remember(projection, source) { mutableIntStateOf(0) }
        LaunchedEffect(places) {
            if (progress.value == 1f) return@LaunchedEffect
            // Erst die Karte, dann der Lauf; bei langsamem Netz aber nicht lange warten.
            withTimeoutOrNull(MAP_WAIT_MS) { snapshotFlow { answered >= tiles.size }.first { it } }
            // Sind Animationen im System abgeschaltet, steht die Strecke sofort da.
            progress.animateTo(1f, tween(animationMs(points), easing = LinearEasing))
            played()
        }
        LaunchedEffect(tiles, source) {
            if (source == null || loadTile == null) return@LaunchedEffect
            report(false)
            tiles.forEach { (tile) ->
                launch {
                    val image = loadTile(source, tile)
                    if (image != null) images[tile] = image else report(true)
                    answered++
                }
            }
        }
        Canvas(
            Modifier.fillMaxSize().clipToBounds().background(if (map) MaterialTheme.colorScheme.surfaceContainerHigh else surface)
                .semantics { contentDescription = if (map) tr("Karte der Strecke", "Map of the route") else tr("Umriss der Strecke", "Outline of the route") },
        ) {
            drawTiles(tiles, images, projection.tileSize, source == MapSource.OPENSTREETMAP && dark)
            drawRoute(route, lines, surface, ink, map, progress.value)
            if (windFrom != null) drawWind(windFrom, wind, if (map) surface else null, top.toPx())
        }
    }
}

private fun DrawScope.drawTiles(tiles: List<PlacedTile>, images: Map<MapTile, ImageBitmap>, size: Float, invert: Boolean) = tiles.forEach { (tile, left, above) ->
    images[tile]?.let { image ->
        // Beide Kanten runden, damit zwischen den Kacheln keine Fugen entstehen.
        val from = IntOffset(left.roundToInt(), above.roundToInt())
        val to = IntOffset((left + size).roundToInt(), (above + size).roundToInt())
        drawImage(image, dstOffset = from, dstSize = IntSize(to.x - from.x, to.y - from.y), colorFilter = if (invert) DarkMap else null, filterQuality = FilterQuality.Medium)
    }
}

/** Was die Karten in Listen brauchen; ohne [source] erscheint nur der Umriss und nichts geht ins Internet. */
class PreviewMap(val source: MapSource?, /** Die Karte ist dunkel. */ val dark: Boolean, val loadTile: suspend (MapSource, MapTile) -> ImageBitmap?)

@Composable
fun previewMap(settings: SettingsState, actions: AppActions): PreviewMap {
    // Der Umriss ohne Karte folgt dem Design der App.
    val dark = if (settings.map) settings.darkMap else MaterialTheme.colorScheme.background.luminance() < 0.5f
    return remember(settings.map, settings.carto, dark, actions) { PreviewMap(if (settings.map) MapSource.of(settings.carto, dark) else null, dark, actions::mapTile) }
}

/** Kleine Karte für Listen. [places] sind Breite und Länge, siehe RouteLine. */
@Composable
fun RoutePreview(places: List<Pair<Double, Double>>, map: PreviewMap, modifier: Modifier = Modifier) = LauftaktTheme(map.dark) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val projection = remember(places, constraints, density) {
            with(density) { RouteProjection(places, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), 22.dp.toPx(), this.density) }
        }
        val source = map.source
        val tiles = remember(projection, source) { if (source != null) projection.tiles() else emptyList() }
        val images = remember(projection, source) { mutableStateMapOf<MapTile, ImageBitmap>() }
        val path = remember(places, projection) {
            Path().apply { places.forEachIndexed { i, (lat, lon) -> if (i == 0) moveTo(projection.x(lon), projection.y(lat)) else lineTo(projection.x(lon), projection.y(lat)) } }
        }
        // Endet, sobald die Zeile aus dem Bild gescrollt ist.
        LaunchedEffect(tiles, source) {
            if (source != null) tiles.forEach { (tile) -> launch { map.loadTile(source, tile)?.let { images[tile] = it } } }
        }
        val edge = MaterialTheme.colorScheme.surfaceContainer
        val line = MaterialTheme.colorScheme.primary
        Canvas(
            Modifier.fillMaxSize().clipToBounds().background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .semantics { contentDescription = if (source != null) tr("Karte der Strecke", "Map of the route") else tr("Umriss der Strecke", "Outline of the route") },
        ) {
            drawTiles(tiles, images, projection.tileSize, source == MapSource.OPENSTREETMAP && map.dark)
            for ((color, width) in listOf(edge to 7, line to 4)) drawPath(path, color, style = Stroke(width.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        if (source != null) MapAttribution(source, Modifier.align(Alignment.BottomEnd), link = false)
    }
}

private const val MAP_WAIT_MS = 800L

/** Längere Läufe dauern etwas länger, aber nie so lange, dass es stört. */
private fun animationMs(points: List<RunPoint>) = ((points.lastOrNull()?.distanceM ?: 0) / 5 + 1500).coerceIn(1800, 4000)

/** Zeichnet den Anteil [progress] der Strecke; der Punkt steht dort, wo der Läufer gerade ist. */
private fun DrawScope.drawRoute(
    route: List<Offset>, lines: List<Color>, surface: Color, ink: Color, map: Boolean, progress: Float,
) {
    val position = progress * route.lastIndex
    val whole = position.toInt().coerceAtMost(route.lastIndex)
    val runner = if (whole == route.lastIndex) route.last() else lerp(route[whole], route[whole + 1], position - whole)
    val path = Path()
    for (i in 0..whole) route[i].let { p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
    path.lineTo(runner.x, runner.y)
    fun stroke(width: Float) = Stroke(width.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    // Der Rand hebt die Linie von Straßen in ähnlicher Farbe ab.
    if (map) drawPath(path, surface, style = stroke(8f))
    val width = (if (map) 5 else 4).dp.toPx()
    for (i in 0 until whole) drawLine(lines[i], route[i], route[i + 1], width, StrokeCap.Round)
    if (whole < lines.size) drawLine(lines[whole], route[whole], runner, width, StrokeCap.Round)
    // Start und Ziel liegen oft aufeinander: Der Ring bleibt um den Punkt sichtbar.
    drawCircle(surface, (if (map) 12 else 10).dp.toPx(), route.first())
    drawCircle(ink, 9.dp.toPx(), route.first(), style = Stroke(3.dp.toPx()))
    if (whole < route.lastIndex) drawCircle(surface, 8.dp.toPx(), runner) // hebt den Läufer von der Linie ab
    drawCircle(ink, 5.dp.toPx(), runner)
}

private fun DrawScope.drawWind(from: Int, color: Color, plate: Color?, top: Float) {
    val half = (if (plate != null) 11 else 14).dp.toPx()
    val inset = if (plate != null) 26.dp.toPx() else half
    val center = Offset(size.width - inset, top + inset)
    if (plate != null) drawCircle(plate, 18.dp.toPx(), center, alpha = 0.9f)
    // Gezeichnet mit der Spitze nach unten: So weht Nordwind.
    rotate(from.toFloat(), center) {
        val tip = Offset(center.x, center.y + half)
        val stroke = 2.5.dp.toPx()
        drawLine(color, Offset(center.x, center.y - half), tip, stroke, StrokeCap.Round)
        drawLine(color, tip, Offset(tip.x - half / 2, tip.y - half / 2), stroke, StrokeCap.Round)
        drawLine(color, tip, Offset(tip.x + half / 2, tip.y - half / 2), stroke, StrokeCap.Round)
    }
}
