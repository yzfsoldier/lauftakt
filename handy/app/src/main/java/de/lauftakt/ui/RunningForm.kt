package de.lauftakt.ui

import de.lauftakt.Lang
import de.lauftakt.tr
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
import de.lauftakt.history.RunRecord

private enum class FormValue(private val de: String, private val en: String) {
    CONTACT("Kontakt", "Contact"), OSCILLATION("Vertikal", "Vertical"), STEP("Schritt", "Stride");

    val label get() = tr(de, en)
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
        Text(tr("Laufwerte", "Running form"), style = MaterialTheme.typography.titleMedium)
        run.contactMs?.let { ValueRow(tr("Bodenkontaktzeit", "Ground contact time"), "$it ms") }
        run.oscillationCm?.let { ValueRow(tr("Vertikale Bewegung", "Vertical oscillation"), Lang.number("%.1f cm", it)) }
        run.stepM?.let { ValueRow(tr("Schrittlänge", "Stride length"), Lang.number("%.2f m", it)) }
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
