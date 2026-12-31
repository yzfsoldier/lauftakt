package de.lauftakt.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import de.lauftakt.report.RunReport
import de.lauftakt.sync.Training

/** Bericht zu einem Lauf. Kann der Server keine erstellen und ist keiner gespeichert, bleibt er unsichtbar. */
@Composable
fun ReportPanel(runId: Long, state: AppState, onCreate: () -> Unit) {
    val report = state.reports[runId]
    val available = state.settings.serverReports
    if (report == null && !available) return
    val job = state.reportJob
    val busy = job != null && job.error == null
    Panel {
        Text("KI-Bericht", style = MaterialTheme.typography.titleMedium)
        if (report != null) ReportText(report)
        if (busy && job?.runId == runId) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Label("Der Bericht wird erstellt. Das dauert meist ein bis drei Minuten. " +
                "Du kannst die App solange verlassen.")
        } else if (available) {
            if (job?.runId == runId && job.error != null) {
                Text(job.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            if (report == null) Label("Wertet den Lauf aus und vergleicht ihn mit dem vorherigen.")
            FilledTonalButton(onCreate, enabled = !busy) {
                Text(if (report == null) "Bericht erstellen" else "Neu erstellen")
            }
            if (busy) Label("Gerade entsteht der Bericht zu einem anderen Lauf.")
        }
    }
}

@Composable
private fun ReportText(report: RunReport) {
    if (report.summary.isNotEmpty()) {
        Text(report.summary, style = MaterialTheme.typography.titleLarge)
    }
    report.points.forEach {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (it.title.isNotEmpty()) {
                Text(
                    it.title, style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(emphasized(it.text), style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (report.suggestions.isNotEmpty()) {
        Surface(
            Modifier.fillMaxWidth(), RoundedCornerShape(14.dp), MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Für den nächsten Lauf", style = MaterialTheme.typography.titleSmall)
                report.suggestions.forEachIndexed { i, it ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "${i + 1}", style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(emphasized(it.text), style = MaterialTheme.typography.bodyMedium)
                            Small(emphasized(it.reason))
                        }
                    }
                }
            }
        }
    }
    if (report.unknownNumbers.isNotEmpty()) {
        Small(AnnotatedString("Nicht in deinen Messwerten gefunden: ${report.unknownNumbers.joinToString(" · ")}"))
    }
    Small(AnnotatedString("Von einer KI geschrieben (${report.model}). Kann Fehler enthalten."))
}

@Composable
private fun Small(text: AnnotatedString) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Setzt **so** markierte Stellen fett. Einzelne übrig gebliebene Sternchen verschwinden. */
fun emphasized(text: String): AnnotatedString = buildAnnotatedString {
    var end = 0
    for (match in Regex("""\*\*(.+?)\*\*""").findAll(text)) {
        append(text.substring(end, match.range.first).replace("**", ""))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(match.groupValues[1]) }
        end = match.range.last + 1
    }
    append(text.substring(end).replace("**", ""))
}

/** Das Sprachmodell stellt man auf dem eigenen Server ein, hier bleibt nur das Ziel. */
@Composable
fun ReportSettings(settings: SettingsState, actions: AppActions) {
    var goal by rememberSaveable(settings.goal) { mutableStateOf(settings.goal) }
    Panel {
        Text("Ziel und KI-Berichte", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            goal, { goal = it.take(Training.MAX_GOAL) }, Modifier.fillMaxWidth(),
            label = { Text("Dein Ziel") }, minLines = 2,
            supportingText = { Text("In eigenen Worten. Danach richten sich die Vorschläge im Bericht.") },
        )
        FilledTonalButton({ actions.saveGoal(goal.trim()) }, enabled = goal.trim() != settings.goal) { Text("Übernehmen") }
        Label(
            if (settings.serverReports) "Berichte erstellt dein Lauftakt-Server. Das Sprachmodell dort erhält dein Ziel, Kennzahlen und Verlauf des Laufs " +
                "sowie die Kennzahlen des vorherigen, jeweils mit Wetter, Bewertung und Notizen, aber keine GPS-Positionen."
            else "Berichte gibt es, wenn die App mit deinem Lauftakt-Server verbunden und dort ein Sprachmodell eingerichtet ist.",
        )
    }
}
