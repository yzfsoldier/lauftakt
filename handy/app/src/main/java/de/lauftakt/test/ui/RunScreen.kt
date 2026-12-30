package de.lauftakt.test.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import de.lauftakt.test.R
import java.util.Locale
import kotlin.math.abs

/** Ab dieser Abweichung sagt auch die Regelung etwas an (PaceController). */
private const val TOLERANCE = 0.03f
private const val GAUGE_RANGE = 0.10f

fun formatPace(secondsPerKm: Int) = String.format(Locale.ROOT, "%d:%02d", secondsPerKm / 60, secondsPerKm % 60)

@Composable
fun RunScreen(state: AppState, actions: AppActions, modifier: Modifier = Modifier) {
    val run = state.run
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Lauftakt", style = MaterialTheme.typography.headlineSmall)
                PhaseChip(state.phase)
            }
            if (state.storageError.isNotEmpty()) {
                Text(state.storageError, Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.error)
            }
            if (run == null) Idle(state, actions) else Running(state, run, actions)
        }
        Row(Modifier.padding(top = 12.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (run != null) {
                FilledTonalButton(
                    actions::toggleMute, Modifier.weight(1f).height(60.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    ButtonContent(
                        if (run.muted) R.drawable.ic_volume_off else R.drawable.ic_volume_on,
                        if (run.muted) "Ton an" else "Ton aus",
                    )
                }
            }
            Button(actions::startOrStop, Modifier.weight(1f).height(60.dp)) {
                if (run != null) ButtonContent(R.drawable.ic_stop, "Stopp")
                else ButtonContent(R.drawable.ic_play, if (state.settings.autoStart) "Jetzt starten" else "Start")
            }
        }
    }
}

@Composable
private fun ButtonContent(icon: Int, text: String) {
    Icon(painterResource(icon), null, Modifier.padding(end = 8.dp))
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun PhaseChip(phase: Phase) {
    val colors = LocalPaceColors.current
    val dot = when (phase) {
        Phase.RUNNING, Phase.STANDBY -> colors.onTarget
        Phase.WAITING, Phase.PAUSED -> colors.tooFast
        Phase.OFF -> MaterialTheme.colorScheme.outline
    }
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).background(dot, CircleShape))
            Text(phase.label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun Idle(state: AppState, actions: AppActions) {
    Panel {
        Text("Zieltempo", style = MaterialTheme.typography.titleMedium)
        Stepper("Zieltempo", formatPace(state.targetPaceSeconds), "min/km", 64, actions::changePace)
    }
    Panel {
        Text(
            if (state.settings.autoStart) "Handy kann in der Tasche bleiben" else "Start von Hand",
            style = MaterialTheme.typography.titleMedium,
        )
        Label(
            if (state.settings.autoStart) "Takt und Aufzeichnung beginnen, sobald du auf der Uhr den Lauf startest."
            else "Tippe auf „Start“ und beginne dann den Lauf auf der Uhr. In den Einstellungen kannst du das automatisieren.",
        )
        if (state.status.isNotEmpty()) Label(state.status)
    }
    if (state.lastCrash.isNotEmpty()) {
        Label("Die App ist zuletzt abgestürzt. Details stehen in den Einstellungen.", Modifier.padding(4.dp))
    }
}

@Composable
private fun Running(state: AppState, run: RunState, actions: AppActions) {
    val colors = LocalPaceColors.current
    val deviation = run.deviation
    val color = when {
        deviation == null -> MaterialTheme.colorScheme.onSurfaceVariant
        deviation > TOLERANCE -> colors.tooFast
        deviation < -TOLERANCE -> colors.tooSlow
        else -> colors.onTarget
    }
    Panel {
        Label("Tempo, über 20 s geglättet")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(run.paceSeconds?.let(::formatPace) ?: "–:––", Modifier.alignByBaseline(), style = numberStyle(84))
            Label("min/km", Modifier.alignByBaseline())
        }
        Text(verdict(state, run), color = color, style = MaterialTheme.typography.titleMedium)
        Gauge(deviation, color)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Label("zu langsam")
            Label("zu schnell")
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Metric("Puls", run.heartRate?.toString() ?: "–", "/min", Modifier.weight(1f))
        Metric("Distanz", run.distanceM?.let(::formatKm) ?: "–", "km", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Metric("Takt" + run.beatNote, run.beat.toString(), "/min", Modifier.weight(1f))
        Metric("Schritte", run.cadence?.toString() ?: "–", "/min", Modifier.weight(1f))
    }
    Panel {
        Text("Zieltempo", style = MaterialTheme.typography.titleMedium)
        Stepper("Zieltempo", formatPace(state.targetPaceSeconds), "min/km", 36, actions::changePace)
    }
    if (run.lastCue.isNotEmpty()) Label("Letzte Ansage: ${run.lastCue}", Modifier.padding(horizontal = 4.dp))
    if (run.watchOutdated) {
        Label("Für alle Messwerte braucht die Uhr das neue Datenfeld (Version 0.3).", Modifier.padding(horizontal = 4.dp))
    }
    if (run.speechMissing) Label("Keine deutsche Sprachausgabe verfügbar", Modifier.padding(horizontal = 4.dp))
}

private fun verdict(state: AppState, run: RunState): String {
    val pace = run.paceSeconds
    val deviation = run.deviation
    return when {
        state.phase == Phase.PAUSED -> "Lauf ist auf der Uhr angehalten"
        // Vor dem ersten Messwert steht im Status, worauf die App wartet.
        state.phase == Phase.WAITING -> state.status
        pace == null || deviation == null -> "Lauf los, das Tempo erscheint gleich"
        abs(deviation) <= TOLERANCE -> "Tempo passt"
        else -> "${abs(pace - state.targetPaceSeconds)} s pro km zu " + if (deviation > 0) "schnell" else "langsam"
    }
}

/** Abweichung vom Ziel: In der Mitte liegt der Bereich, in dem das Tempo passt. */
@Composable
private fun Gauge(deviation: Float?, color: Color) {
    val target = ((deviation ?: 0f) / GAUGE_RANGE).coerceIn(-1f, 1f)
    val position by animateFloatAsState(target, label = "Abweichung")
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val zone = LocalPaceColors.current.onTarget.copy(alpha = 0.45f)
    Canvas(Modifier.fillMaxWidth().height(28.dp)) {
        val bar = 10.dp.toPx()
        val top = (size.height - bar) / 2
        drawRoundRect(track, Offset(0f, top), Size(size.width, bar), CornerRadius(bar / 2))
        val zoneWidth = size.width * TOLERANCE / GAUGE_RANGE
        drawRect(zone, Offset((size.width - zoneWidth) / 2, top), Size(zoneWidth, bar))
        if (deviation != null) {
            val w = 6.dp.toPx()
            val x = size.width / 2 + position * (size.width - w) / 2
            drawRoundRect(color, Offset(x - w / 2, 0f), Size(w, size.height), CornerRadius(w / 2))
        }
    }
}
