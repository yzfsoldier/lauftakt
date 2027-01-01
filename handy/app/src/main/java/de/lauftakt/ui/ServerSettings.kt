package de.lauftakt.ui

import de.lauftakt.sync.RemoteProfile
import de.lauftakt.tr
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
import de.lauftakt.social.Notices

/** Was der erste Abgleich ändern würde, jeweils als Zahl der Läufe. */
data class SyncPreview(
    /** Neu für den Server. */ val upload: Int = 0, /** Neu für das Handy. */ val download: Int = 0, val different: Int = 0,
    val deleteHere: Int = 0, val deleteThere: Int = 0, /** Alle, die dort liegen. */ val onServer: Int = 0,
    /** Anderes Konto, mit dem dieses Handy bisher verbunden war. */ val otherAccount: String? = null,
)

/** Verbindung zum eigenen Server; [user] ist der angezeigte Name und fehlt ohne Anmeldung. */
data class ServerState(
    val address: String = "", val user: String? = null, val confirmed: Boolean = false, /** Sonst lädt die App nur hoch. */ val twoWay: Boolean = false,
    val busy: Boolean = false, val status: String = "", val preview: SyncPreview? = null, /** Sicherung von vor dem ersten Abgleich. */ val backup: Boolean = false,
    /** Der Server kann Läufe per Link teilen. */ val sharing: Boolean = false,
    /** Der Server zeigt der App seinen Papierkorb. */ val trash: Boolean = false,
    /** null, solange der Server der App kein Profil zeigt. */ val profile: RemoteProfile? = null,
    /** Offene Anfragen zum Folgen; null: Es gibt den Bereich „Freunde“ nicht. */ val requests: Int? = null,
    /** null, solange der Server keine kennt. */ val notices: Notices? = null,
    /** Wem ein eigener Lauf gefällt, nach seiner Kennung. */ val likes: Map<Long, List<String>> = emptyMap(),
    /** Der Server kennt den Feed. */ val feed: Boolean = false,
)

@Composable
fun ServerSettings(server: ServerState, actions: AppActions) {
    Panel {
        Text(tr("Eigener Server", "Your own server"), style = MaterialTheme.typography.titleMedium)
        when {
            server.user == null -> Login(server, actions)
            !server.confirmed || server.preview != null -> Preview(server, server.user, actions)
            else -> {
                Label(tr("Angemeldet als ${server.user} bei ${server.address}", "Signed in as ${server.user} at ${server.address}"))
                Label(
                    if (server.twoWay) tr("Läufe, Bewertungen, Berichte und Trainingseinstellungen gleichen sich von selbst ab. Gelöschte Läufe liegen 30 Tage im Papierkorb auf dem Server.", "Runs, ratings, reports and training settings sync by themselves. Deleted runs stay in the trash on the server for 30 days.")
                    else tr("Bisher lädt die App nur hoch. Neu ist der Abgleich in beide Richtungen: Dann kommen auch Läufe vom Server auf das Handy, und Löschen gilt auf beiden Seiten.", "So far the app only uploads. Syncing in both directions is new: runs then also come from the server to your phone, and deleting applies to both sides."),
                )
                if (server.status.isNotEmpty()) Label(server.status)
                if (!server.twoWay) Button(actions::checkServer, enabled = !server.busy) { Text(tr("Abgleich einrichten", "Set up syncing")) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(actions::syncRuns, enabled = !server.busy) { Text(if (server.twoWay) tr("Jetzt abgleichen", "Sync now") else tr("Jetzt hochladen", "Upload now")) }
                    TextButton(actions::leaveServer, enabled = !server.busy) { Text(tr("Abmelden", "Sign out")) }
                }
            }
        }
        if (server.backup && server.user != null) {
            TextButton(actions::restoreBackup, enabled = !server.busy) { Text(tr("Sicherung von der Einrichtung einlesen", "Restore the backup from the setup")) }
        }
    }
}

@Composable
private fun Login(server: ServerState, actions: AppActions) {
    var address by rememberSaveable { mutableStateOf(server.address) }
    Label(tr("Gleicht deine Läufe samt Strecken und Bewertungen mit deinem Lauftakt-Server ab. Vorher zeigt die App, was sich ändern würde.", "Syncs your runs, including routes and ratings, with your Lauftakt server. The app first shows you what would change."))
    OutlinedTextField(
        address, { address = it }, Modifier.fillMaxWidth(), label = { Text(tr("Adresse des Servers", "Address of the server")) }, singleLine = true,
        placeholder = { Text("lauf.example.de") },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
    )
    if (server.status.isNotEmpty()) Label(server.status)
    Button({ actions.loginToServer(address) }, enabled = address.isNotBlank() && !server.busy) { Text(tr("Im Browser anmelden", "Sign in in the browser")) }
}

@Composable
private fun Preview(server: ServerState, user: String, actions: AppActions) {
    Label(tr("Angemeldet als $user bei ${server.address}. Der Abgleich hat noch nicht begonnen.", "Signed in as $user at ${server.address}. Syncing has not started yet."))
    val preview = server.preview
    if (preview != null) {
        val changes = listOfNotNull(
            tr("${runs(preview.upload)} auf den Server", "${runs(preview.upload)} to the server").takeIf { preview.upload > 0 },
            tr("${runs(preview.download)} vom Server auf das Handy", "${runs(preview.download)} from the server to your phone").takeIf { preview.download > 0 },
            tr("${runs(preview.different)} mit Abweichungen, es gilt die vollständigere Fassung und die spätere Bewertung", "${runs(preview.different)} with differences, the more complete version and the later rating count").takeIf { preview.different > 0 },
            tr("${runs(preview.deleteThere)} auf dem Server in den Papierkorb", "${runs(preview.deleteThere)} on the server to the trash").takeIf { preview.deleteThere > 0 },
        )
        if (changes.isEmpty() && preview.deleteHere == 0) Text(tr("Handy und Server haben schon denselben Stand.", "Phone and server are already up to date."))
        changes.forEach { Text("• $it") }
        if (preview.deleteHere > 0) Text(tr("• ${runs(preview.deleteHere)} auf dem Handy löschen, weil auf dem Server gelöscht", "• Delete ${runs(preview.deleteHere)} on your phone, because deleted on the server"), color = MaterialTheme.colorScheme.error)
        Label(tr("Auf dem Server liegen bisher ${runs(preview.onServer)}. Eine Sicherung deiner Läufe ist in der App angelegt.", "The server has ${runs(preview.onServer)} so far. A backup of your runs has been made in the app."))
        preview.otherAccount?.let {
            Text(tr("Achtung: Bisher war das Handy mit $it verbunden. Jetzt kämen alle Läufe auch in dieses Konto.", "Careful: so far this phone was connected with $it. All runs would now also go into this account."), color = MaterialTheme.colorScheme.error)
        }
    }
    if (server.status.isNotEmpty()) Label(server.status)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (preview != null) Button(actions::confirmSync, enabled = !server.busy) { Text(tr("Abgleich starten", "Start syncing")) }
        else FilledTonalButton(actions::checkServer, enabled = !server.busy) { Text(tr("Erneut vergleichen", "Compare again")) }
        TextButton(actions::leaveServer, enabled = !server.busy) { Text(tr("Abmelden", "Sign out")) }
    }
}

private fun runs(count: Int) = if (count == 1) tr("1 Lauf", "1 run") else tr("$count Läufe", "$count runs")
