package de.lauftakt.ui

import de.lauftakt.Lang
import de.lauftakt.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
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
import de.lauftakt.history.RunPoint
import de.lauftakt.history.RunParser
import de.lauftakt.history.Slope
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Wertebereich eines Diagramms, auf runde Schritte erweitert. */
internal data class ChartAxis(val min: Float, val max: Float, val step: Int) {
    val ticks get() = (min.roundToInt()..max.roundToInt() step step).toList()
}

/** Einzelne Ausreißer (Ampel, Start) sollen das Diagramm nicht zusammendrücken. */
internal fun chartAxis(values: List<Float>, include: List<Float>, steps: List<Int>): ChartAxis {
    val sorted = values.sorted()
    val low = minOf(sorted[(sorted.lastIndex * 0.02f).toInt()], include.minOrNull() ?: Float.MAX_VALUE)
    val high = maxOf(sorted[(sorted.lastIndex * 0.98f).toInt()], include.maxOrNull() ?: -Float.MAX_VALUE)
    val step = steps.firstOrNull { (high - low) / it <= 4 } ?: steps.last()
    val min = floor(low / step) * step
    return ChartAxis(min, maxOf(ceil(high / step) * step, min + step), step)
}

private val ALTITUDE_STEPS = listOf(5, 10, 20, 50, 100, 200, 500)

private class Sample(val distanceM: Int, val value: Float?)
private class Zone(val distanceM: Int, val from: Float, val to: Float)

/** Tempo über die Strecke, schneller ist oben. [average] ist der Schnitt des ganzen Laufs. */
@Composable
fun PaceChart(points: List<RunPoint>, average: Float?) {
    val zone = remember(points) {
        points.mapNotNull { p ->
            p.targetPace?.let { Zone(p.distanceM, it / (1 + RunParser.TOLERANCE), it / (1 - RunParser.TOLERANCE)) }
        }
    }
    RunChart(
        tr("Tempo", "Pace"), remember(points) { points.map { Sample(it.distanceM, it.pace) } }, zone,
        steps = listOf(15, 30, 60, 120, 300), lowOnTop = true, unit = "min/km",
        hint = if (zone.isEmpty()) "min/km" else tr("min/km, grün: Zielbereich ±3 %", "min/km, green: target range ±3 %"), missing = tr("Stand", "standing"), format = ::formatPace, average = average, relief = points,
    )
}

@Composable
fun HeartRateChart(points: List<RunPoint>, average: Float?) = RunChart(
    tr("Puls", "Heart rate"), remember(points) { points.map { Sample(it.distanceM, it.heartRate) } }, emptyList(),
    steps = listOf(5, 10, 20, 50), lowOnTop = false, unit = tr("Schläge/min", "bpm"),
    hint = tr("Schläge/min", "Beats per minute"), missing = tr("kein Messwert", "no reading"), format = Int::toString, average = average,
    relief = points,
)

@Composable
fun AltitudeChart(points: List<RunPoint>) = RunChart(
    tr("Höhe", "Elevation"), remember(points) { points.map { Sample(it.distanceM, it.altitudeM) } }, emptyList(),
    steps = ALTITUDE_STEPS, lowOnTop = false, unit = "m",
    hint = tr("Meter über dem Meer", "Metres above sea level"), missing = tr("kein Messwert", "no reading"), format = Int::toString,
    average = remember(points) { points.mapNotNull { it.altitudeM }.takeIf { it.isNotEmpty() }?.average()?.toFloat() },
)

@Composable
fun ContactChart(points: List<RunPoint>, average: Float?) = RunChart(
    tr("Bodenkontaktzeit", "Ground contact time"), remember(points) { points.map { Sample(it.distanceM, it.contactMs) } }, emptyList(),
    steps = listOf(5, 10, 20, 50), lowOnTop = false, unit = "ms",
    hint = tr("Millisekunden je Schritt", "Milliseconds per step"), missing = tr("kein Messwert", "no reading"), format = Int::toString, average = average, relief = points,
)

/** Das Diagramm rechnet mit ganzen Zahlen, deshalb hier in Millimetern. */
@Composable
fun OscillationChart(points: List<RunPoint>, average: Float?) = RunChart(
    tr("Vertikale Bewegung", "Vertical oscillation"), remember(points) { points.map { p -> Sample(p.distanceM, p.oscillationCm?.let { it * 10 }) } }, emptyList(),
    steps = listOf(5, 10, 20, 50), lowOnTop = false, unit = "cm",
    hint = tr("Auf und Ab in cm", "Up and down in cm"), missing = tr("kein Messwert", "no reading"), format = { Lang.number("%.1f", it / 10.0) },
    average = average?.let { it * 10 }, relief = points,
)

@Composable
fun StepChart(points: List<RunPoint>, average: Float?) = RunChart(
    tr("Schrittlänge", "Stride length"), remember(points) { points.map { p -> Sample(p.distanceM, p.stepM?.let { it * 100 }) } }, emptyList(),
    steps = listOf(5, 10, 20, 50), lowOnTop = false, unit = "m",
    hint = tr("Meter je Schritt", "Metres per step"), missing = tr("kein Messwert", "no reading"), format = { Lang.number("%.2f", it / 100.0) },
    average = average?.let { it * 100 }, relief = points,
)

internal fun formatSlope(percent: Float): String {
    val rounded = percent.roundToInt()
    return if (rounded > 0) "+$rounded %" else if (rounded < 0) "−${-rounded} %" else "0 %"
}

/** Linie über die Strecke, der Durchschnitt [average] ist gestrichelt. Die Höhe aus [relief] erscheint als Profil dahinter. Tippen oder Ziehen zeigt den Wert an einer Stelle. */
@Composable
private fun RunChart(
    name: String, points: List<Sample>, zone: List<Zone>, steps: List<Int>, lowOnTop: Boolean,
    unit: String, hint: String, missing: String, format: (Int) -> String,
    average: Float?, relief: List<RunPoint> = emptyList(),
) {
    val heights = remember(relief) { relief.filter { it.altitudeM != null }.map { Sample(it.distanceM, it.altitudeM) } }
    val heightAxis = remember(heights) {
        if (heights.size > 1) chartAxis(heights.mapNotNull { it.value }, emptyList(), ALTITUDE_STEPS) else null
    }
    if (points.count { it.value != null } < 2) {
        Label(tr("Zu wenige Messwerte für ein Diagramm", "Too few readings for a chart"))
        return
    }
    var picked by remember(points) { mutableStateOf<Sample?>(null) }
    Column {
        Label(
            picked?.let { p ->
                tr("Bei ${formatKm(p.distanceM)} km: ", "At ${formatKm(p.distanceM)} km: ") + (p.value?.let { "${format(it.roundToInt())} $unit" } ?: missing)
            } ?: hint,
        )
        if (average != null) Label(tr("Gestrichelt: Ø ${format(average.roundToInt())} $unit", "Dashed: Ø ${format(average.roundToInt())} $unit"))
        if (heights.size > 1) {
            // Eine eigene Zeile gleicher Höhe, damit das Diagramm beim Antippen nicht verrutscht.
            Label(
                tr("Grau: Höhenprofil, ", "Grey: elevation, ") + (picked?.let { Slope.at(relief, it.distanceM) }?.let { tr("hier ${formatSlope(it)} Steigung", "gradient here ${formatSlope(it)}") }
                    ?: tr("${heights.minOf { it.value!! }.roundToInt()} bis ${heights.maxOf { it.value!! }.roundToInt()} m", "${heights.minOf { it.value!! }.roundToInt()} to ${heights.maxOf { it.value!! }.roundToInt()} m")),
            )
        }
    }
    val axis = remember(points, average) {
        chartAxis(points.mapNotNull { it.value }, zone.flatMap { listOf(it.from, it.to) } + listOfNotNull(average), steps)
    }
    val total = points.last().distanceM.coerceAtLeast(1)
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ink = MaterialTheme.colorScheme.onSurface
    val reliefColor = MaterialTheme.colorScheme.outline
    val averageColor = MaterialTheme.colorScheme.onSurfaceVariant
    val zoneColor = LocalPaceColors.current.onTarget
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val text = MaterialTheme.typography.labelMedium.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontFeatureSettings = "tnum",
    )
    val measurer = rememberTextMeasurer()
    val yLabels = remember(axis, text, measurer) { axis.ticks.map { it to measurer.measure(format(it), text) } }
    val left = yLabels.maxOf { it.second.size.width }.toFloat()

    Canvas(
        Modifier.fillMaxWidth().height(220.dp)
            .semantics { contentDescription = tr("Diagramm $name über ${formatKm(total)} km", "$name chart over ${formatKm(total)} km") }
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
        fun y(value: Float): Float {
            val part = (value - axis.min) / (axis.max - axis.min)
            return if (lowOnTop) top + part * (bottom - top) else bottom - part * (bottom - top)
        }

        if (heights.size > 1) {
            // Gleiche Form und Höhe wie im Höhendiagramm. Eine zweite Achse würde nur verwirren.
            val edge = Path()
            heights.forEachIndexed { i, it ->
                val part = ((it.value!! - heightAxis!!.min) / (heightAxis.max - heightAxis.min)).coerceIn(0f, 1f)
                val at = Offset(x(it.distanceM), bottom - part * (bottom - top))
                if (i == 0) edge.moveTo(at.x, at.y) else edge.lineTo(at.x, at.y)
            }
            val profile = Path().apply {
                addPath(edge)
                lineTo(x(heights.last().distanceM), bottom)
                lineTo(x(heights.first().distanceM), bottom)
                close()
            }
            drawPath(profile, reliefColor.copy(alpha = 0.2f))
            drawPath(edge, reliefColor.copy(alpha = 0.6f), style = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round))
        }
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
            if (zone.size > 1) {
                val band = Path()
                zone.forEachIndexed { i, z ->
                    if (i == 0) band.moveTo(x(z.distanceM), y(z.from)) else band.lineTo(x(z.distanceM), y(z.from))
                }
                zone.asReversed().forEach { band.lineTo(x(it.distanceM), y(it.to)) }
                band.close()
                drawPath(band, zoneColor.copy(alpha = 0.22f))
            }
            if (average != null) {
                drawLine(
                    averageColor, Offset(start, y(average)), Offset(size.width, y(average)), 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx())),
                )
            }
            val path = Path()
            var drawing = false
            points.forEach { p ->
                if (p.value == null) drawing = false
                else {
                    if (drawing) path.lineTo(x(p.distanceM), y(p.value)) else path.moveTo(x(p.distanceM), y(p.value))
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
            p.value?.let {
                val at = Offset(px, y(it).coerceIn(top, bottom))
                drawCircle(surface, 7.dp.toPx(), at)
                drawCircle(line, 5.dp.toPx(), at)
            }
        }
    }
}
