package de.lauftakt.ui

import de.lauftakt.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import de.lauftakt.history.RunPoint
import kotlin.math.roundToInt

/** Ordnet jedem Tempo eine Farbe zu: Mitte ist das Zieltempo, ohne Ziel das mittlere Tempo des Laufs. */
class PaceScale private constructor(private val center: Float, val hasTarget: Boolean) {
    val slowPace get() = (center / (1 - SPREAD)).roundToInt()
    val centerPace get() = center.roundToInt()
    val fastPace get() = (center / (1 + SPREAD)).roundToInt()

    /** -1 deutlich langsamer, 0 Mitte, 1 deutlich schneller. */
    fun position(pace: Float) = ((center / pace - 1) / SPREAD).coerceIn(-1f, 1f)

    companion object {
        /** Ab 10 % Abweichung ist die volle Farbe erreicht. Fest, damit Läufe vergleichbar bleiben. */
        private const val SPREAD = 0.1f

        /** Null, wenn der Lauf keine Tempowerte enthält. */
        fun of(points: List<RunPoint>): PaceScale? {
            fun middle(values: List<Float>) = values.sorted().let { it.getOrNull(it.size / 2) }
            middle(points.mapNotNull { it.targetPace })?.let { return PaceScale(it, true) }
            return middle(points.mapNotNull { it.pace })?.let { PaceScale(it, false) }
        }
    }
}

/** Auch bei Rot-Grün-Schwäche unterscheidbar; für helle und dunkle Karten getrennt gewählt. */
class RouteColors(private val slow: Color, private val middle: Color, private val fast: Color) {
    val all get() = listOf(slow, middle, fast)

    fun at(position: Float) = if (position < 0) lerp(middle, slow, -position) else lerp(middle, fast, position)

    companion object {
        private val Light = RouteColors(Color(0xFF1557C0), Color(0xFF12A06A), Color(0xFFD63A0F))
        private val Dark = RouteColors(Color(0xFF4C9BFF), Color(0xFF4FD39A), Color(0xFFFF8A3D))
        fun of(dark: Boolean) = if (dark) Dark else Light
    }
}

@Composable
fun PaceLegend(scale: PaceScale, colors: RouteColors) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Spacer(Modifier.fillMaxWidth().height(8.dp).background(Brush.horizontalGradient(colors.all), RoundedCornerShape(4.dp)))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Label(tr("${formatPace(scale.slowPace)} langsamer", "${formatPace(scale.slowPace)} slower"))
            Label("${if (scale.hasTarget) tr("Ziel", "Target") else tr("Mitte", "Middle")} ${formatPace(scale.centerPace)}")
            Label(tr("${formatPace(scale.fastPace)} schneller", "${formatPace(scale.fastPace)} faster"))
        }
    }
}
