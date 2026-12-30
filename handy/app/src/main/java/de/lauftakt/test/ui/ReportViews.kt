package de.lauftakt.test.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import de.lauftakt.test.report.ReportClient
import de.lauftakt.test.report.RunReport

private const val MAX_GOAL = 300

/** Bericht zu einem Lauf. Ohne Server und ohne gespeicherten Bericht bleibt er unsichtbar. */
@Composable
fun ReportPanel(runId: Long, state: AppState, onCreate: () -> Unit) {
    val report = state.reports[runId]
    val available = state.settings.reportServer.isNotEmpty()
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
    Text(report.text, style = MaterialTheme.typography.bodyLarge)
    if (report.suggestions.isNotEmpty()) {
        Text("Für den nächsten Lauf", style = MaterialTheme.typography.titleSmall)
        report.suggestions.forEach {
            Column {
                Text(it.text, style = MaterialTheme.typography.bodyLarge)
                Label(it.reason)
            }
        }
    }
    if (report.unknownNumbers.isNotEmpty()) {
        Label("Nicht in deinen Messwerten gefunden: ${report.unknownNumbers.joinToString(" · ")}")
    }
    Label("Von einer KI geschrieben (${report.model}). Kann Fehler enthalten.")
}

@Composable
fun ReportSettings(settings: SettingsState, test: ConnectionTest?, actions: AppActions) {
    var server by rememberSaveable(settings.reportServer) { mutableStateOf(settings.reportServer) }
    var goal by rememberSaveable(settings.goal) { mutableStateOf(settings.goal) }
    // Bewusst nicht "saveable": Der Schlüssel soll nicht im gesicherten Bildschirmzustand landen.
    var key by remember { mutableStateOf("") }
    // Ein Ergebnis gilt nur für die Eingaben, mit denen getestet wurde.
    var showTest by remember { mutableStateOf(false) }
    val testing = test != null && test.message.isEmpty()
    val address = ReportClient.normalizeAddress(server)
    val sameServer = address == settings.reportServer
    val changed = !sameServer || key.isNotBlank() || goal.trim() != settings.goal
    Panel {
        Text("KI-Berichte", style = MaterialTheme.typography.titleMedium)
        Label(
            "Ein Sprachmodell auf deinem Server wertet einzelne Läufe aus. Gesendet werden dein Ziel, Kennzahlen " +
                "und Verlauf des Laufs sowie die Kennzahlen des vorherigen, aber keine GPS-Positionen.",
        )
        OutlinedTextField(
            server, { server = it; showTest = false }, Modifier.fillMaxWidth(),
            label = { Text("Serveradresse") }, placeholder = { Text("https://…/v1") }, singleLine = true,
            isError = address == null,
            supportingText = if (address == null) ({ Text("Bitte eine gültige https-Adresse eingeben") }) else null,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
        )
        OutlinedTextField(
            key, { key = it; showTest = false }, Modifier.fillMaxWidth(),
            label = { Text("API-Schlüssel") }, singleLine = true,
            supportingText = {
                Text(
                    when {
                        !settings.reportKeySet -> "Nur nötig, wenn der Server einen verlangt"
                        sameServer -> "Gespeichert. Leer lassen, um ihn zu behalten"
                        else -> "Für die neue Adresse bitte erneut eingeben"
                    },
                )
            },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        )
        OutlinedTextField(
            goal, { goal = it.take(MAX_GOAL) }, Modifier.fillMaxWidth(),
            label = { Text("Dein Ziel") }, minLines = 2,
            supportingText = { Text("In eigenen Worten. Danach richten sich die Vorschläge.") },
        )
        OutlinedButton(
            {
                showTest = true
                actions.testReportServer(address.orEmpty(), key.trim())
            },
            enabled = !address.isNullOrEmpty() && !testing,
        ) { Text("Verbindung testen") }
        if (showTest && test != null) {
            if (testing) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Label("Wird geprüft. Muss der Server das Modell erst laden, dauert es etwas länger.")
            } else {
                Text(
                    test.message, style = MaterialTheme.typography.bodyMedium,
                    color = if (test.ok) LocalPaceColors.current.onTarget else MaterialTheme.colorScheme.error,
                )
            }
        }
        FilledTonalButton(
            {
                actions.saveReportSettings(address.orEmpty(), key.trim(), goal.trim())
                key = ""
            },
            enabled = changed && address != null,
        ) { Text("Übernehmen") }
    }
}
