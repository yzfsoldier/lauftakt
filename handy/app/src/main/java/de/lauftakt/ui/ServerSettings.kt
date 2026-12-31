package de.lauftakt.ui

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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** Was das erste Hochladen bewirken würde. */
data class UploadPreview(
    val new: Int, val changed: Int, /** Läufe, die schon dort liegen. */ val onServer: Int,
    /** Anderes Konto, in das dieses Handy bisher hochgeladen hat. */ val otherAccount: String? = null,
)

/** Verbindung zum eigenen Server; [user] fehlt ohne Anmeldung. */
data class ServerState(
    val address: String = "", val user: String? = null, val confirmed: Boolean = false, val busy: Boolean = false,
    val status: String = "", val preview: UploadPreview? = null, /** Sicherung von vor dem ersten Hochladen. */ val backup: Boolean = false,
)

@Composable
fun ServerSettings(server: ServerState, actions: AppActions) {
    Panel {
        Text("Eigener Server", style = MaterialTheme.typography.titleMedium)
        when {
            server.user == null -> Login(server, actions)
            !server.confirmed -> Preview(server, server.user, actions)
            else -> {
                Label("Angemeldet als ${server.user} bei ${server.address}")
                Label("Neue Läufe und Bewertungen lädt die App von selbst hoch. Löschst du hier einen Lauf, bleibt er auf dem Server.")
                if (server.status.isNotEmpty()) Label(server.status)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(actions::uploadRuns, enabled = !server.busy) { Text("Jetzt hochladen") }
                    TextButton(actions::leaveServer, enabled = !server.busy) { Text("Abmelden") }
                }
            }
        }
        if (server.backup && server.user != null) {
            TextButton(actions::restoreBackup, enabled = !server.busy) { Text("Sicherung von der Anmeldung einlesen") }
        }
    }
}

@Composable
private fun Login(server: ServerState, actions: AppActions) {
    var address by rememberSaveable { mutableStateOf(server.address) }
    Label("Lädt deine Läufe samt Strecken und Bewertungen auf deinen Lauftakt-Server. Auf dem Handy ändert sich dadurch nichts.")
    OutlinedTextField(
        address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Adresse des Servers") }, singleLine = true,
        placeholder = { Text("lauf.example.de") },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
    )
    if (server.status.isNotEmpty()) Label(server.status)
    Button({ actions.loginToServer(address) }, enabled = address.isNotBlank() && !server.busy) { Text("Im Browser anmelden") }
}

@Composable
private fun Preview(server: ServerState, user: String, actions: AppActions) {
    Label("Angemeldet als $user bei ${server.address}. Hochgeladen ist noch nichts.")
    val preview = server.preview
    if (preview != null) {
        Text(
            when {
                preview.new + preview.changed == 0 -> "Alle Läufe dieses Handys sind schon auf dem Server."
                preview.changed == 0 -> "Neu für den Server: ${runs(preview.new)}"
                else -> "Neu für den Server: ${runs(preview.new)}. Mit Abweichungen: ${runs(preview.changed)}, dort bleibt die vollständigere Fassung."
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        Label("Auf dem Server liegen bisher ${runs(preview.onServer)}. Eine Sicherung deiner Läufe ist in der App angelegt.")
        preview.otherAccount?.let { Text("Achtung: Bisher gingen die Läufe an $it. Jetzt kämen alle auch in dieses Konto.", color = MaterialTheme.colorScheme.error) }
    }
    if (server.status.isNotEmpty()) Label(server.status)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (preview != null) Button(actions::confirmUpload, enabled = !server.busy) { Text("Hochladen starten") }
        else FilledTonalButton(actions::checkServer, enabled = !server.busy) { Text("Erneut vergleichen") }
        TextButton(actions::leaveServer, enabled = !server.busy) { Text("Abmelden") }
    }
}

private fun runs(count: Int) = if (count == 1) "1 Lauf" else "$count Läufe"
