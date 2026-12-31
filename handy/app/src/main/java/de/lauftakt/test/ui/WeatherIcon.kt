package de.lauftakt.test.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.lauftakt.test.history.RunRecord
import de.lauftakt.test.weather.Daylight
import de.lauftakt.test.weather.Weather
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class Sky {
    CLEAR, PARTLY, CLOUDY, FOG, RAIN, HEAVY_RAIN, SNOW, THUNDER;

    companion object {
        /** Null bei unbekanntem Wetterschlüssel. */
        fun of(code: Int): Sky? = when (code) {
            0, 1 -> CLEAR
            2 -> PARTLY
            3 -> CLOUDY
            45, 48 -> FOG
            in 51..57, 61, 66, 80 -> RAIN
            63, 65, 67, 81, 82 -> HEAVY_RAIN
            in 71..77, 85, 86 -> SNOW
            95, 96, 99 -> THUNDER
            else -> null
        }
    }
}

/** Symbol mit Temperatur. Bei unbekanntem Wetter bleibt nur die Temperatur. */
@Composable
fun WeatherBadge(run: RunRecord, weather: Weather, size: Dp, modifier: Modifier = Modifier) {
    val day = remember(run) { Daylight.during(run) }
    Row(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Sky.of(weather.code)?.let { WeatherIcon(it, day, weather.description, size) }
        Label(formatTemperature(weather.temperature))
    }
}

@Composable
fun WeatherIcon(sky: Sky, day: Boolean, description: String, size: Dp) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val warm = if (dark) Color(0xFFFFC24D) else Color(0xFFF0A000)
    val moon = if (dark) Color(0xFFC9D3E6) else Color(0xFF66789C)
    val cloud = if (dark) Color(0xFFAEB5BA) else Color(0xFF8A939A)
    val water = if (dark) Color(0xFF7FC4FF) else Color(0xFF2478C2)
    Canvas(Modifier.size(size).semantics { contentDescription = description }) {
        // Gezeichnet auf einem Raster von 24 × 24.
        scale(this.size.width / 24f, Offset.Zero) {
            when (sky) {
                Sky.CLEAR -> if (day) sun(Offset(12f, 12f), 4.6f, warm) else moon(Offset(12f, 12f), 8f, moon)
                Sky.PARTLY -> {
                    if (day) sun(Offset(8.5f, 8.5f), 3.4f, warm) else moon(Offset(8f, 8f), 5.5f, moon)
                    cloud(cloud, 3f, 3f)
                }
                Sky.CLOUDY -> cloud(cloud, 0f, 0f)
                Sky.FOG -> for ((i, x) in listOf(4f to 18f, 2f to 20f, 5f to 22f, 3f to 17f).withIndex()) {
                    val y = 6f + i * 4
                    drawLine(cloud, Offset(x.first, y), Offset(x.second, y), 2f, StrokeCap.Round)
                }
                Sky.RAIN -> { cloud(cloud, 0f, -3.5f); drops(water, listOf(9f, 14.5f), 3f) }
                Sky.HEAVY_RAIN -> { cloud(cloud, 0f, -3.5f); drops(water, listOf(7f, 11.5f, 16f), 4.5f) }
                Sky.SNOW -> {
                    cloud(cloud, 0f, -3.5f)
                    for (p in listOf(Offset(7.5f, 18.5f), Offset(12f, 21.5f), Offset(16.5f, 18.5f))) drawCircle(water, 1.4f, p)
                }
                Sky.THUNDER -> {
                    cloud(cloud, 0f, -3.5f)
                    drawPath(shape(13f to 13.5f, 8.5f to 19f, 11.5f to 19f, 10f to 23.5f, 15.5f to 17f, 12.3f to 17f, 14.5f to 13.5f), warm)
                }
            }
        }
    }
}

private fun DrawScope.sun(center: Offset, radius: Float, color: Color) {
    drawCircle(color, radius, center)
    for (i in 0 until 8) {
        val direction = Offset(cos(i * PI / 4).toFloat(), sin(i * PI / 4).toFloat())
        drawLine(color, center + direction * (radius + 2f), center + direction * (radius + 4.2f), 1.7f, StrokeCap.Round)
    }
}

private fun DrawScope.moon(center: Offset, radius: Float, color: Color) {
    val full = Path().apply { addOval(Rect(center, radius)) }
    val shadow = Path().apply { addOval(Rect(center + Offset(radius * 0.55f, -radius * 0.35f), radius * 0.85f)) }
    drawPath(Path.combine(PathOperation.Difference, full, shadow), color)
}

private fun DrawScope.cloud(color: Color, dx: Float, dy: Float) {
    fun circle(x: Float, y: Float, r: Float) = Path().apply { addOval(Rect(Offset(x + dx, y + dy), r)) }
    val base = Path().apply { addRect(Rect(Offset(6f + dx, 12f + dy), Size(10.5f, 6f))) }
    // Vereint statt übereinander gezeichnet, damit keine Kanten durchscheinen.
    val whole = listOf(circle(6f, 14.5f, 3.5f), circle(11f, 11f, 5f), circle(16.5f, 14f, 4f))
        .fold(base) { all, part -> Path.combine(PathOperation.Union, all, part) }
    drawPath(whole, color)
}

private fun DrawScope.drops(color: Color, xs: List<Float>, length: Float) {
    for (x in xs) drawLine(color, Offset(x + 0.8f, 17.5f), Offset(x + 0.8f - length / 3, 17.5f + length), 1.8f, StrokeCap.Round)
}

private fun shape(vararg points: Pair<Float, Float>) = Path().apply {
    points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) }
    close()
}
