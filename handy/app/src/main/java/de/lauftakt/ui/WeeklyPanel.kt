package de.lauftakt.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import de.lauftakt.history.RunRecord
import de.lauftakt.stats.Statistics
import de.lauftakt.stats.WeekDistance
import de.lauftakt.stats.WeeklyDistance
import de.lauftakt.tr
import java.time.LocalDate
import kotlin.math.roundToInt

/** Verlauf der Kilometer pro Woche, unabhängig vom gewählten Zeitraum der Statistik. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeeklyPanel(runs: List<RunRecord>, statistics: Statistics, today: LocalDate) {
    var count by rememberSaveable { mutableIntStateOf(WeeklyDistance.RANGES.first()) }
    val weekly = remember(runs, today, count) { statistics.weekly(count, today, runs) }
    Panel {
        Text(tr("Kilometer pro Woche", "Kilometres per week"), style = MaterialTheme.typography.titleMedium)
        if (weekly.ranges.size > 1) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            weekly.ranges.forEachIndexed { i, range ->
                SegmentedButton(count == range, { count = range }, SegmentedButtonDefaults.itemShape(i, weekly.ranges.size), icon = {}) { Text(tr("$range Wochen", "$range weeks"), maxLines = 1) }
            }
        }
        WeeklyChart(weekly.weeks)
        Label(weekly.hint)
    }
}

/** Linie mit einem Punkt je Woche. Tippen oder Ziehen zeigt die Werte einer Woche. */
@Composable
private fun WeeklyChart(weeks: List<WeekDistance>) {
    var picked by remember(weeks) { mutableStateOf<Int?>(null) }
    Label(picked?.let { describe(weeks[it]) } ?: tr("Tippe auf das Diagramm für Details.", "Tap the chart for details."))
    val (step, top) = distanceAxis(weeks.maxOf { it.distanceM } / 1000f)
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ink = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val text = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontFeatureSettings = "tnum")
    val measurer = rememberTextMeasurer()
    val yLabels = remember(top, step, text, measurer) { (0..top step step).map { it to measurer.measure("$it", text) } }
    val xLabels = remember(weeks, text, measurer) { weeks.map { measurer.measure(it.label, text) } }
    val left = yLabels.maxOf { it.second.size.width }.toFloat()

    Canvas(
        Modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = tr("Diagramm Kilometer pro Woche", "Chart of kilometres per week") }
            .pointerInput(weeks, left) {
                detectTapGestures { picked = nearest(it.x, left + START.toPx(), size.width - INSET.toPx(), weeks.size) }
            }
            .pointerInput(weeks, left) {
                detectHorizontalDragGestures { change, _ ->
                    picked = nearest(change.position.x, left + START.toPx(), size.width - INSET.toPx(), weeks.size)
                    change.consume()
                }
            },
    ) {
        val first = left + START.toPx()
        val textHeight = yLabels.first().second.size.height
        val high = textHeight / 2f
        val base = size.height - textHeight - 8.dp.toPx()
        val gap = (size.width - INSET.toPx() - first) / (weeks.size - 1)
        fun y(km: Float) = base - km / top * (base - high)
        fun at(i: Int) = Offset(first + gap * i, y(weeks[i].distanceM / 1000f))
        yLabels.forEach { (tick, label) ->
            drawLine(grid, Offset(left + 8.dp.toPx(), y(tick.toFloat())), Offset(size.width, y(tick.toFloat())), 1.dp.toPx())
            drawText(label, topLeft = Offset(left - label.size.width, y(tick.toFloat()) - textHeight / 2f))
        }
        var free = 0f
        xLabels.forEachIndexed { i, label ->
            val labelX = (at(i).x - label.size.width / 2f).coerceAtLeast(0f)
            if (labelX >= free && labelX + label.size.width <= size.width) {
                free = labelX + label.size.width + 12.dp.toPx()
                drawText(label, topLeft = Offset(labelX, size.height - textHeight))
            }
        }
        picked?.let {
            drawLine(ink, Offset(at(it).x, high), Offset(at(it).x, base), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        }
        for (i in 1..weeks.lastIndex) {
            // Die laufende Woche ist noch nicht fertig und soll nicht wie ein Einbruch aussehen.
            val open = if (i == weeks.lastIndex) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx())) else null
            drawLine(line, at(i - 1), at(i), 2.dp.toPx(), StrokeCap.Round, open)
        }
        for (i in weeks.indices) if (i == picked || gap >= 16.dp.toPx() || i == weeks.lastIndex) {
            val radius = if (i == picked) 5.dp.toPx() else 4.dp.toPx()
            drawCircle(surface, radius + 2.dp.toPx(), at(i))
            drawCircle(line, radius, at(i))
            if (i == weeks.lastIndex) drawCircle(surface, radius - 2.dp.toPx(), at(i))
        }
    }
}

/** Abstand der ersten Woche von den Zahlen der Achse und der letzten vom Rand, damit kein Punkt angeschnitten wird. */
private val START = 16.dp
private val INSET = 8.dp

private fun nearest(x: Float, first: Float, last: Float, count: Int) = ((x - first) / (last - first) * (count - 1)).roundToInt().coerceIn(0, count - 1)

private fun describe(week: WeekDistance) = "${week.name}: " + when (week.runs) {
    0 -> tr("kein Lauf", "no run")
    1 -> "${formatKm(week.distanceM)} km"
    else -> "${formatKm(week.distanceM)} km · ${week.runs} ${tr("Läufe", "runs")}"
}
