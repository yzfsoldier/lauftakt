package de.lauftakt.ui

import de.lauftakt.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import de.lauftakt.sync.SharedLink
import kotlinx.coroutines.launch

/** Antwort des Servers; bei [error] ist [link] unbekannt. */
class ShareResult(val link: SharedLink?, val error: String = "")

/** Teilt den Lauf [id] über einen Link zum eigenen Server. [located]: Er hat eine Strecke. */
@Composable
internal fun ShareDialog(id: Long, located: Boolean, actions: AppActions, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf<SharedLink?>(null) }
    var hideEnds by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }

    suspend fun ask(action: suspend () -> ShareResult): SharedLink? {
        busy = true
        error = ""
        val result = action()
        busy = false
        error = result.error
        result.link?.let {
            link = it
            hideEnds = it.hideEnds
        }
        return result.link
    }
    LaunchedEffect(id) { ask { actions.sharedLink(id) } }

    val url = link?.url
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Lauf teilen", "Share run")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    (if (url != null) tr("Jeder mit dem Link sieht diesen Lauf, auch ohne Konto. ", "Anyone with the link can see this run, even without an account. ") else tr("Mit einem Link kann jeder diesen Lauf ohne Konto im Browser ansehen. ", "A link lets anyone view this run in the browser without an account. ")) +
                        tr("Auch deine Bilder zum Lauf sind dort zu sehen. Bewertung, Notizen und KI-Bericht sind nicht dabei.", "Your pictures of the run can be seen there too. Rating, notes and AI report are not included."),
                )
                val until = link?.until
                val hours = link?.hours
                if (url != null && until != null) Text(tr("Der Link gilt bis ${formatDate(until)}.", "The link works until ${formatDate(until)}."))
                else if (url == null && hours != null) Text(tr("Der Link gilt $hours Stunden.", "The link works for $hours hours."))
                if (located) {
                    Row(
                        Modifier.toggleable(hideEnds, enabled = !busy && link != null, role = Role.Checkbox) { on ->
                            hideEnds = on
                            if (url != null) scope.launch { if (ask { actions.shareRun(id, on) } == null) hideEnds = !on }
                        },
                        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                    ) {
                        Checkbox(hideEnds, null, enabled = !busy && link != null)
                        Column(Modifier.weight(1f)) {
                            Text(tr("Start und Ziel verbergen", "Hide start and finish"), style = MaterialTheme.typography.bodyLarge)
                            Label(tr("Strecke im Umkreis von 200 m, etwa um dein Zuhause", "Route within 200 m, for example around your home"))
                        }
                    }
                }
                if (busy) Label(tr("Frage den Server …", "Asking the server …"))
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                if (url != null) TextButton({ scope.launch { ask { actions.unshareRun(id) } } }, enabled = !busy) { Text(tr("Nicht mehr teilen", "Stop sharing")) }
            }
        },
        confirmButton = {
            TextButton(
                {
                    if (url != null) actions.sendLink(url)
                    else scope.launch { ask { actions.shareRun(id, hideEnds) }?.url?.let(actions::sendLink) }
                },
                enabled = !busy && link != null,
            ) { Text(if (url != null) tr("Link senden", "Send link") else tr("Link erstellen", "Create link")) }
        },
        dismissButton = { TextButton(onDismiss) { Text(tr("Schließen", "Close")) } },
    )
}
