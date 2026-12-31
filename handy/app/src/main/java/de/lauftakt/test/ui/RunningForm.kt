package de.lauftakt.test.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.lauftakt.test.history.RunRecord
import java.util.Locale

private enum class FormValue(val label: String) {
    CONTACT("Kontakt"), OSCILLATION("Vertikal"), STEP("Schritt")
}

/** Laufwerte aus der FIT-Datei der Uhr; ohne sie erscheint nichts. */
@Composable
fun RunningForm(run: RunRecord) {
    val available = listOfNotNull(
        FormValue.CONTACT.takeIf { run.contactMs != null },
        FormValue.OSCILLATION.takeIf { run.oscillationCm != null },
        FormValue.STEP.takeIf { run.stepM != null },
    )
    if (available.isEmpty()) return
    var chosen by rememberSaveable { mutableStateOf(available.first()) }
    val shown = chosen.takeIf { it in available } ?: available.first()
    Panel {
        Text("Laufwerte", style = MaterialTheme.typography.titleMedium)
        run.contactMs?.let { ValueRow("Bodenkontaktzeit", "$it ms") }
        run.oscillationCm?.let { ValueRow("Vertikale Bewegung", String.format(Locale.GERMANY, "%.1f cm", it)) }
        run.stepM?.let { ValueRow("Schrittlänge", String.format(Locale.GERMANY, "%.2f m", it)) }
        if (available.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (value in available) FilterChip(value == shown, { chosen = value }, { Text(value.label) })
            }
        }
        when (shown) {
            FormValue.CONTACT -> ContactChart(run.points, run.contactMs?.toFloat())
            FormValue.OSCILLATION -> OscillationChart(run.points, run.oscillationCm)
            FormValue.STEP -> StepChart(run.points, run.stepM)
        }
    }
}
