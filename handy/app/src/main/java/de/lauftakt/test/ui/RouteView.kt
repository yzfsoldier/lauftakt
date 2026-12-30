package de.lauftakt.test.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.lauftakt.test.history.RunPoint
import kotlin.math.cos
import kotlin.math.max

/** Umriss der Strecke, Norden ist oben. Ohne Karte, damit keine Positionen ins Internet gehen. */
@Composable
fun RouteView(points: List<RunPoint>) {
    val places = points.mapNotNull { p -> p.latitude?.let { lat -> p.longitude?.let { lon -> lat to lon } } }
    if (places.size < 2) return
    val line = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val start = LocalPaceColors.current.onTarget
    Label("Ring: Start, Punkt: Ziel. Norden ist oben.")
    Canvas(Modifier.fillMaxWidth().height(260.dp).semantics { contentDescription = "Umriss der Strecke" }) {
        val south = places.minOf { it.first }
        val north = places.maxOf { it.first }
        val west = places.minOf { it.second }
        val east = places.maxOf { it.second }
        // Längengrade liegen nach Norden hin enger beieinander.
        val shrink = cos(Math.toRadians((south + north) / 2))
        val margin = 12.dp.toPx()
        val scale = minOf(
            (size.width - 2 * margin) / max((east - west) * shrink, 1e-6),
            (size.height - 2 * margin) / max(north - south, 1e-6),
        )
        fun at(place: Pair<Double, Double>) = Offset(
            (size.width / 2 + (place.second - (west + east) / 2) * shrink * scale).toFloat(),
            (size.height / 2 - (place.first - (south + north) / 2) * scale).toFloat(),
        )
        val path = Path()
        places.forEachIndexed { i, place ->
            val p = at(place)
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, line, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        // Start und Ziel liegen oft aufeinander: Der Ring bleibt um den Punkt sichtbar.
        val first = at(places.first())
        drawCircle(surface, 10.dp.toPx(), first)
        drawCircle(start, 9.dp.toPx(), first, style = Stroke(3.dp.toPx()))
        val last = at(places.last())
        drawCircle(line, 5.dp.toPx(), last)
    }
}
