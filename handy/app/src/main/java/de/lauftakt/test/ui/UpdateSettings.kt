package de.lauftakt.test.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

/** Stand der Updates; [version] ist die neuere Version, falls es eine gibt. */
data class UpdateState(
    val keySet: Boolean = false, val automatic: Boolean = true, val status: String = "", val busy: Boolean = false,
    val version: String? = null, val notes: String = "", val ready: Boolean = false,
)

@Composable
fun UpdateSettings(update: UpdateState, running: Boolean, actions: AppActions) {
    // Bewusst nicht "saveable": Der Schlüssel soll nicht im gesicherten Bildschirmzustand landen.
    var key by remember { mutableStateOf("") }
    Panel {
        Text("Updates", style = MaterialTheme.typography.titleMedium)
        if (update.keySet) {
            SwitchRow(
                "Automatisch aktualisieren",
                "Sucht beim Öffnen nach einer neuen Version, lädt sie im WLAN und installiert sie, wenn du die App verlassen hast. Nie während eines Laufs.",
                update.automatic, actions::setAutoUpdate,
            )
            if (update.status.isNotEmpty()) Label(update.status)
            if (update.version != null && update.notes.isNotEmpty()) Text(update.notes, style = MaterialTheme.typography.bodyMedium)
            if (update.ready) {
                Button(actions::installUpdate, enabled = !update.busy && !running) { Text("Version ${update.version} installieren") }
            } else {
                FilledTonalButton(actions::checkForUpdate, enabled = !update.busy) { Text("Nach Updates suchen") }
            }
        }
        OutlinedTextField(
            key, { key = it }, Modifier.fillMaxWidth(),
            label = { Text("GitHub-Schlüssel") }, singleLine = true,
            supportingText = {
                Text(
                    if (update.keySet) "Gespeichert. Läuft er ab, hier einen neuen eintragen."
                    else "Zugriff nur auf das Repository „lauftakt“, Berechtigung „Contents: Read-only“.",
                )
            },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                {
                    actions.saveUpdateKey(key.trim())
                    key = ""
                },
                enabled = key.isNotBlank(),
            ) { Text("Speichern") }
            if (update.keySet) TextButton({ actions.saveUpdateKey("") }) { Text("Löschen") }
        }
    }
}
