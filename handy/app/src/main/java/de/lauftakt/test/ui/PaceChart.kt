package de.lauftakt.test.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import de.lauftakt.test.history.PacePoint
import de.lauftakt.test.history.RunParser
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Achse in Sekunden pro km, auf runde Schritte erweitert. */
internal data class PaceAxis(val fast: Float, val slow: Float, val step: Int) {
    val ticks get() = (fast.roundToInt()..slow.roundToInt() step step).toList()
}

/** Einzelne Ausreißer (Ampel, Start) sollen das Diagramm nicht zusammendrücken. */
internal fun paceAxis(points: List<PacePoint>): PaceAxis {
    val paces = points.mapNotNull { it.pace }.sorted()
    val targets = points.mapNotNull { it.targetPace }
    if (paces.isEmpty()) return PaceAxis(300f, 420f, 60)
    val low = minOf(paces[(paces.lastIndex * 0.02f).toInt()], targets.minOrNull()?.times(0.96f) ?: Float.MAX_VALUE)
    val high = maxOf(paces[(paces.lastIndex * 0.98f).toInt()], targets.maxOrNull()?.times(1.04f) ?: 0f)
    val step = listOf(15, 30, 60, 120, 300).firstOrNull { (high - low) / it <= 4 } ?: 600
    val fast = floor(low / step) * step
    return PaceAxis(fast, maxOf(ceil(high / step) * step, fast + step), step)
}

/** Tempo über die Strecke, schneller ist oben. Tippen oder Ziehen zeigt den Wert an einer Stelle. */
@Composable
fun PaceChart(points: List<PacePoint>, modifier: Modifier = Modifier) {
    if (points.size < 2) {
        Label("Zu wenige Messwerte für ein Diagramm")
        return
    }
    var picked by remember(points) { mutableStateOf<PacePoint?>(null) }
    val hasTarget = points.any { it.targetPace != null }
    Label(
        picked?.let { "Bei ${formatKm(it.distanceM)} km: " + (it.pace?.let { p -> "${formatPace(p.roundToInt())} min/km" } ?: "Stand") }
            ?: if (hasTarget) "min/km, grün: Zielbereich ±3 %" else "min/km",
    )
    val axis = remember(points) { paceAxis(points) }
    val total = points.last().distanceM.coerceAtLeast(1)
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ink = MaterialTheme.colorScheme.onSurface
    val zone = LocalPaceColors.current.onTarget
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val text = MaterialTheme.typography.labelMedium.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontFeatureSettings = "tnum",
    )
    val measurer = rememberTextMeasurer()
    val yLabels = remember(axis, text, measurer) { axis.ticks.map { it to measurer.measure(formatPace(it), text) } }
    val left = yLabels.maxOf { it.second.size.width }.toFloat()

    Canvas(
        modifier.fillMaxWidth().height(220.dp)
            .semantics { contentDescription = "Diagramm des Tempos über ${formatKm(total)} km" }
            .pointerInput(points, left) {
                val start = left + 8.dp.toPx()
                fun pick(x: Float) {
                    val meters = (x - start) / (size.width - start) * total
                    picked = points.minBy { abs(it.distanceM - meters) }
                }
                detectTapGestures { pick(it.x) }
            }
            .pointerInput(points, left) {
                val start = left + 8.dp.toPx()
                detectHorizontalDragGestures { change, _ ->
                    val meters = (change.position.x - start) / (size.width - start) * total
                    picked = points.minBy { abs(it.distanceM - meters) }
                    change.consume()
                }
            },
    ) {
        val start = left + 8.dp.toPx()
        val textHeight = yLabels.first().second.size.height
        val top = textHeight / 2f
        val bottom = size.height - textHeight - 6.dp.toPx()
        fun x(meters: Int) = start + (size.width - start) * meters / total
        fun y(pace: Float) = top + (pace - axis.fast) / (axis.slow - axis.fast) * (bottom - top)

        yLabels.forEach { (tick, label) ->
            drawLine(grid, Offset(start, y(tick.toFloat())), Offset(size.width, y(tick.toFloat())), 1.dp.toPx())
            drawText(label, topLeft = Offset(left - label.size.width, y(tick.toFloat()) - textHeight / 2f))
        }
        val km = total / 1000f
        val xStep = listOf(0.05f, 0.1f, 0.25f, 0.5f, 1f, 2f, 5f, 10f).firstOrNull { km / it <= 6 } ?: 20f
        var tick = 0f
        var free = 0f
        while (tick <= km) {
            val name = if (xStep < 1f && tick > 0f) formatKm((tick * 1000).roundToInt()) else tick.roundToInt().toString()
            val label = measurer.measure(if (tick == 0f) "$name km" else name, text)
            val at = x((tick * 1000).roundToInt())
            val labelX = if (tick == 0f) at else at - label.size.width / 2f
            if (labelX >= free && labelX + label.size.width <= size.width) {
                free = labelX + label.size.width + 8.dp.toPx()
                drawText(label, topLeft = Offset(labelX, size.height - textHeight))
            }
            tick += xStep
        }

        clipRect(start, top, size.width, bottom) {
            val rated = points.filter { it.targetPace != null }
            if (rated.size > 1) {
                val band = Path()
                rated.forEachIndexed { i, p ->
                    val py = y(p.targetPace!! / (1 + RunParser.TOLERANCE))
                    if (i == 0) band.moveTo(x(p.distanceM), py) else band.lineTo(x(p.distanceM), py)
                }
                rated.asReversed().forEach { band.lineTo(x(it.distanceM), y(it.targetPace!! / (1 - RunParser.TOLERANCE))) }
                band.close()
                drawPath(band, zone.copy(alpha = 0.22f))
            }
            val path = Path()
            var drawing = false
            points.forEach { p ->
                if (p.pace == null) drawing = false
                else {
                    if (drawing) path.lineTo(x(p.distanceM), y(p.pace)) else path.moveTo(x(p.distanceM), y(p.pace))
                    drawing = true
                }
            }
            drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        picked?.let { p ->
            val px = x(p.distanceM)
            drawLine(
                ink, Offset(px, top), Offset(px, bottom), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
            )
            p.pace?.let {
                val at = Offset(px, y(it).coerceIn(top, bottom))
                drawCircle(surface, 7.dp.toPx(), at)
                drawCircle(line, 5.dp.toPx(), at)
            }
        }
    }
}
