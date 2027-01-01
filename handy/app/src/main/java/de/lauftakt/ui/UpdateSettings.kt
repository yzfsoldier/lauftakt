package de.lauftakt.ui

import de.lauftakt.tr
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** Stand der Updates; [version] ist die neuere Version, falls es eine gibt. */
data class UpdateState(
    /** Es gibt einen Schlüssel für GitHub, meist vom eigenen Server. */ val keySet: Boolean = false,
    val automatic: Boolean = true, val status: String = "", val busy: Boolean = false,
    val version: String? = null, val notes: String = "", val ready: Boolean = false,
)

@Composable
fun UpdateSettings(update: UpdateState, running: Boolean, actions: AppActions) {
    Panel {
        Text("Updates", style = MaterialTheme.typography.titleMedium)
        if (update.keySet) {
            SwitchRow(
                tr("Automatisch aktualisieren", "Update automatically"),
                tr("Sucht beim Öffnen nach einer neuen Version, lädt sie im WLAN und installiert sie, wenn du die App verlassen hast. Nie während eines Laufs.", "Looks for a new version when you open the app, downloads it over Wi-Fi and installs it once you have left the app. Never during a run."),
                update.automatic, actions::setAutoUpdate,
            )
            if (update.status.isNotEmpty()) Label(update.status)
            if (update.version != null && update.notes.isNotEmpty()) Text(update.notes, style = MaterialTheme.typography.bodyMedium)
            if (update.ready) {
                Button(actions::installUpdate, enabled = !update.busy && !running) { Text(tr("Version ${update.version} installieren", "Install version ${update.version}")) }
            } else {
                FilledTonalButton(actions::checkForUpdate, enabled = !update.busy) { Text(tr("Nach Updates suchen", "Check for updates")) }
            }
        } else {
            Label(tr("Updates gibt es, wenn die App mit deinem Lauftakt-Server verbunden und dort ein Schlüssel für GitHub eingetragen ist.", "Updates are available when the app is connected to your Lauftakt server and a key for GitHub is set there."))
        }
    }
}
