package de.lauftakt.ui

import de.lauftakt.tr
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import de.lauftakt.stats.Bucket
import kotlin.math.ceil

private val STEPS = listOf(1, 2, 5, 10, 20, 50, 100, 200, 500, 1000)

/** Schrittweite und oberes Ende einer Achse in Kilometern, die bei 0 beginnt. */
internal fun distanceAxis(highest: Float): Pair<Int, Int> {
    val step = STEPS.firstOrNull { highest / it <= 4 } ?: 2000
    return step to maxOf(ceil(highest / step).toInt(), 1) * step
}

/** Distanz je Tag, Monat oder Jahr. Tippen zeigt die Werte eines Balkens. */
@Composable
fun DistanceBars(buckets: List<Bucket>) {
    var picked by remember(buckets) { mutableStateOf<Int?>(null) }
    Label(picked?.let { describe(buckets[it]) } ?: tr("Kilometer. Tippe auf einen Balken für Details.", "Kilometres. Tap a bar for details."))
    val (step, top) = distanceAxis(buckets.maxOf { it.summary.distanceM } / 1000f)
    val bar = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val text = MaterialTheme.typography.labelMedium.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontFeatureSettings = "tnum",
    )
    val measurer = rememberTextMeasurer()
    val yLabels = remember(top, step, text, measurer) { (0..top step step).map { it to measurer.measure("$it", text) } }
    val xLabels = remember(buckets, text, measurer) { buckets.map { measurer.measure(it.label, text) } }
    val left = yLabels.maxOf { it.second.size.width }.toFloat()

    Canvas(
        Modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = tr("Diagramm Distanz", "Distance chart") }
            .pointerInput(buckets, left) {
                val start = left + 8.dp.toPx()
                detectTapGestures {
                    val slot = (size.width - start) / buckets.size
                    picked = ((it.x - start) / slot).toInt().coerceIn(buckets.indices)
                }
            },
    ) {
        val start = left + 8.dp.toPx()
        val textHeight = yLabels.first().second.size.height
        val high = textHeight / 2f
        val base = size.height - textHeight - 6.dp.toPx()
        fun y(km: Float) = base - km / top * (base - high)
        yLabels.forEach { (tick, label) ->
            drawLine(grid, Offset(start, y(tick.toFloat())), Offset(size.width, y(tick.toFloat())), 1.dp.toPx())
            drawText(label, topLeft = Offset(left - label.size.width, y(tick.toFloat()) - textHeight / 2f))
        }
        val slot = (size.width - start) / buckets.size
        val width = minOf(slot - 2.dp.toPx(), slot * 0.7f, 32.dp.toPx()).coerceAtLeast(1f)
        var free = 0f
        buckets.forEachIndexed { i, bucket ->
            val center = start + slot * (i + 0.5f)
            if (bucket.summary.distanceM > 0) {
                // Auch sehr kurze Läufe sollen als Balken erkennbar bleiben.
                val upper = minOf(y(bucket.summary.distanceM / 1000f), base - 2.dp.toPx())
                val round = CornerRadius(minOf(4.dp.toPx(), width / 2, base - upper))
                val shape = RoundRect(
                    Rect(center - width / 2, upper, center + width / 2, base), topLeft = round, topRight = round,
                )
                drawPath(Path().apply { addRoundRect(shape) }, bar, alpha = if (picked == null || picked == i) 1f else 0.4f)
            }
            val label = xLabels[i]
            val labelX = center - label.size.width / 2f
            if (bucket.label.isNotEmpty() && labelX >= free && labelX + label.size.width <= size.width) {
                free = labelX + label.size.width + 6.dp.toPx()
                drawText(label, topLeft = Offset(labelX, size.height - textHeight))
            }
        }
    }
}

private fun describe(bucket: Bucket): String {
    val summary = bucket.summary
    val pace = summary.paceSeconds ?: return tr("${bucket.name}: kein Lauf", "${bucket.name}: no run")
    val runs = if (summary.runs == 1) "" else tr(" · ${summary.runs} Läufe", " · ${summary.runs} runs")
    return "${bucket.name}: ${formatKm(summary.distanceM)} km · ${formatPace(pace)} min/km$runs"
}
