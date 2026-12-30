package de.lauftakt.test.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.unit.dp
import de.lauftakt.test.history.RunPoint
import de.lauftakt.test.map.MapSource
import de.lauftakt.test.map.MapTile
import de.lauftakt.test.map.RouteProjection
import kotlinx.coroutines.launch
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

/**
 * Strecke, nach Tempo eingefärbt, Norden ist oben. [windFrom] zeichnet einen Pfeil in Windrichtung.
 * [carto] wählt den ruhigeren Kartenstil, der einen Schlüssel braucht.
 * Ohne [loadTile] erscheint nur der Umriss, und es gehen keine Positionen ins Internet.
 */
@Composable
fun RouteView(
    points: List<RunPoint>, windFrom: Int? = null, carto: Boolean = false,
    loadTile: (suspend (MapSource, MapTile) -> ImageBitmap?)? = null,
) {
    val places = remember(points) {
        points.mapNotNull { p -> p.latitude?.let { lat -> p.longitude?.let { lon -> lat to lon } } }
    }
    val paces = remember(points) { points.filter { it.latitude != null && it.longitude != null }.map { it.pace } }
    val scale = remember(points) { PaceScale.of(points) }
    if (places.size < 2) return
    val map = loadTile != null
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val source = MapSource.of(carto, dark)
    val colors = RouteColors.of(dark)
    val still = MaterialTheme.colorScheme.outline
    // Je Teilstück die Farbe des Tempos an seinem Ende, grau im Stehen.
    val lines = remember(paces, scale, colors, still) {
        paces.drop(1).map { pace -> if (pace == null || scale == null) still else colors.at(scale.position(pace)) }
    }
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val ink = MaterialTheme.colorScheme.onSurface
    val wind = if (map) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    var incomplete by remember(places, map) { mutableStateOf(false) }
    Label("Ring: Start, Punkt: Ziel. Norden ist oben." + if (windFrom != null) " Der Pfeil zeigt, wohin der Wind weht." else "")
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(if (map) 320.dp else 260.dp).clip(RoundedCornerShape(if (map) 16.dp else 0.dp)),
    ) {
        val density = LocalDensity.current
        val projection = remember(places, constraints, density, map) {
            with(density) {
                RouteProjection(
                    places, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(),
                    (if (map) 32.dp else 12.dp).toPx(), this.density,
                )
            }
        }
        val tiles = remember(projection, map) { if (map) projection.tiles() else emptyList() }
        val images = remember(projection, source) { mutableStateMapOf<MapTile, ImageBitmap>() }
        LaunchedEffect(tiles, source) {
            incomplete = false
            tiles.forEach { (tile) ->
                launch {
                    val image = loadTile?.invoke(source, tile)
                    if (image != null) images[tile] = image else incomplete = true
                }
            }
        }
        val background = if (map) MaterialTheme.colorScheme.surfaceContainerHigh else surface
        Canvas(
            Modifier.fillMaxSize().background(background)
                .semantics { contentDescription = if (map) "Karte der Strecke" else "Umriss der Strecke" },
        ) {
            tiles.forEach { (tile, left, top) ->
                images[tile]?.let { image ->
                    // Beide Kanten runden, damit zwischen den Kacheln keine Fugen entstehen.
                    val from = IntOffset(left.roundToInt(), top.roundToInt())
                    val to = IntOffset((left + projection.tileSize).roundToInt(), (top + projection.tileSize).roundToInt())
                    drawImage(
                        image, dstOffset = from, dstSize = IntSize(to.x - from.x, to.y - from.y),
                        colorFilter = if (source == MapSource.OPENSTREETMAP && dark) DarkMap else null, filterQuality = FilterQuality.Medium,
                    )
                }
            }
            drawRoute(places.map { Offset(projection.x(it.second), projection.y(it.first)) }, lines, surface, ink, map)
            if (windFrom != null) drawWind(windFrom, wind, if (map) surface else null)
        }
        if (map) {
            val links = LocalUriHandler.current
            Text(
                source.attribution,
                Modifier.align(Alignment.BottomEnd).background(surface.copy(alpha = 0.85f))
                    .clickable { links.openUri(source.attributionUrl) }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
    if (scale != null) PaceLegend(scale, colors)
    if (incomplete) Label("Die Karte ist unvollständig. Öffne den Lauf mit Internetverbindung noch einmal.")
}

private fun DrawScope.drawRoute(route: List<Offset>, lines: List<Color>, surface: Color, ink: Color, map: Boolean) {
    val path = Path()
    route.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
    fun stroke(width: Float) = Stroke(width.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    // Der Rand hebt die Linie von Straßen in ähnlicher Farbe ab.
    if (map) drawPath(path, surface, style = stroke(8f))
    val width = (if (map) 5 else 4).dp.toPx()
    lines.forEachIndexed { i, color -> drawLine(color, route[i], route[i + 1], width, StrokeCap.Round) }
    // Start und Ziel liegen oft aufeinander: Der Ring bleibt um den Punkt sichtbar.
    drawCircle(surface, (if (map) 12 else 10).dp.toPx(), route.first())
    drawCircle(ink, 9.dp.toPx(), route.first(), style = Stroke(3.dp.toPx()))
    drawCircle(ink, 5.dp.toPx(), route.last())
}

private fun DrawScope.drawWind(from: Int, color: Color, plate: Color?) {
    val half = (if (plate != null) 11 else 14).dp.toPx()
    val inset = if (plate != null) 26.dp.toPx() else half
    val center = Offset(size.width - inset, inset)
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
