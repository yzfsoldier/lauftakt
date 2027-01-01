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

/** Was der erste Abgleich ändern würde, jeweils als Zahl der Läufe. */
data class SyncPreview(
    /** Neu für den Server. */ val upload: Int = 0, /** Neu für das Handy. */ val download: Int = 0, val different: Int = 0,
    val deleteHere: Int = 0, val deleteThere: Int = 0, /** Alle, die dort liegen. */ val onServer: Int = 0,
    /** Anderes Konto, mit dem dieses Handy bisher verbunden war. */ val otherAccount: String? = null,
)

/** Verbindung zum eigenen Server; [user] fehlt ohne Anmeldung. */
data class ServerState(
    val address: String = "", val user: String? = null, val confirmed: Boolean = false, /** Sonst lädt die App nur hoch. */ val twoWay: Boolean = false,
    val busy: Boolean = false, val status: String = "", val preview: SyncPreview? = null, /** Sicherung von vor dem ersten Abgleich. */ val backup: Boolean = false,
    /** Der Server kann Läufe per Link teilen. */ val sharing: Boolean = false,
)

@Composable
fun ServerSettings(server: ServerState, actions: AppActions) {
    Panel {
        Text("Eigener Server", style = MaterialTheme.typography.titleMedium)
        when {
            server.user == null -> Login(server, actions)
            !server.confirmed || server.preview != null -> Preview(server, server.user, actions)
            else -> {
                Label("Angemeldet als ${server.user} bei ${server.address}")
                Label(
                    if (server.twoWay) "Läufe, Bewertungen, Berichte und Trainingseinstellungen gleichen sich von selbst ab. Gelöschte Läufe liegen 30 Tage im Papierkorb auf dem Server."
                    else "Bisher lädt die App nur hoch. Neu ist der Abgleich in beide Richtungen: Dann kommen auch Läufe vom Server auf das Handy, und Löschen gilt auf beiden Seiten.",
                )
                if (server.status.isNotEmpty()) Label(server.status)
                if (!server.twoWay) Button(actions::checkServer, enabled = !server.busy) { Text("Abgleich einrichten") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(actions::syncRuns, enabled = !server.busy) { Text(if (server.twoWay) "Jetzt abgleichen" else "Jetzt hochladen") }
                    TextButton(actions::leaveServer, enabled = !server.busy) { Text("Abmelden") }
                }
            }
        }
        if (server.backup && server.user != null) {
            TextButton(actions::restoreBackup, enabled = !server.busy) { Text("Sicherung von der Einrichtung einlesen") }
        }
    }
}

@Composable
private fun Login(server: ServerState, actions: AppActions) {
    var address by rememberSaveable { mutableStateOf(server.address) }
    Label("Gleicht deine Läufe samt Strecken und Bewertungen mit deinem Lauftakt-Server ab. Vorher zeigt die App, was sich ändern würde.")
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
    Label("Angemeldet als $user bei ${server.address}. Der Abgleich hat noch nicht begonnen.")
    val preview = server.preview
    if (preview != null) {
        val changes = listOfNotNull(
            "${runs(preview.upload)} auf den Server".takeIf { preview.upload > 0 },
            "${runs(preview.download)} vom Server auf das Handy".takeIf { preview.download > 0 },
            "${runs(preview.different)} mit Abweichungen, es gilt die vollständigere Fassung und die spätere Bewertung".takeIf { preview.different > 0 },
            "${runs(preview.deleteThere)} auf dem Server in den Papierkorb".takeIf { preview.deleteThere > 0 },
        )
        if (changes.isEmpty() && preview.deleteHere == 0) Text("Handy und Server haben schon denselben Stand.")
        changes.forEach { Text("• $it") }
        if (preview.deleteHere > 0) Text("• ${runs(preview.deleteHere)} auf dem Handy löschen, weil auf dem Server gelöscht", color = MaterialTheme.colorScheme.error)
        Label("Auf dem Server liegen bisher ${runs(preview.onServer)}. Eine Sicherung deiner Läufe ist in der App angelegt.")
        preview.otherAccount?.let {
            Text("Achtung: Bisher war das Handy mit $it verbunden. Jetzt kämen alle Läufe auch in dieses Konto.", color = MaterialTheme.colorScheme.error)
        }
    }
    if (server.status.isNotEmpty()) Label(server.status)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (preview != null) Button(actions::confirmSync, enabled = !server.busy) { Text("Abgleich starten") }
        else FilledTonalButton(actions::checkServer, enabled = !server.busy) { Text("Erneut vergleichen") }
        TextButton(actions::leaveServer, enabled = !server.busy) { Text("Abmelden") }
    }
}

private fun runs(count: Int) = if (count == 1) "1 Lauf" else "$count Läufe"
