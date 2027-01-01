package de.lauftakt.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import de.lauftakt.Lang
import de.lauftakt.R
import de.lauftakt.sync.TrashedRun
import de.lauftakt.tr
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** Antwort des Servers; bei [error] ist der Inhalt unbekannt. */
class TrashResult(val runs: List<TrashedRun>?, val error: String = "")

/** Gelöschte Läufe auf dem eigenen Server. Er hebt sie 30 Tage auf. */
@Composable
internal fun TrashScreen(actions: AppActions, onBack: () -> Unit, modifier: Modifier = Modifier) {
    var runs by remember { mutableStateOf<List<TrashedRun>?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    /** Lauf, dessen endgültiges Löschen noch zu bestätigen ist. */
    var asked by remember { mutableStateOf<TrashedRun?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun ask(request: suspend () -> TrashResult) {
        busy = true
        error = ""
        val result = request()
        result.runs?.let { runs = it }
        error = result.error
        busy = false
    }
    LaunchedEffect(Unit) { ask(actions::trash) }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), tr("Zurück zum Verlauf", "Back to the history")) }
                Text(tr("Papierkorb", "Trash"), style = MaterialTheme.typography.headlineSmall)
            }
            Label(
                tr("Gelöschte Läufe bleiben 30 Tage auf deinem Server. Stellst du einen wieder her, kommt er auch zurück auf dein Handy.", "Deleted runs stay on your server for 30 days. If you restore one, it also comes back to your phone."),
                Modifier.padding(horizontal = 4.dp),
            )
        }
        if (error.isNotEmpty()) item {
            Panel {
                Text(error, color = MaterialTheme.colorScheme.error)
                FilledTonalButton({ scope.launch { ask(actions::trash) } }, enabled = !busy) { Text(tr("Erneut versuchen", "Try again")) }
            }
        }
        val found = runs
        if (found == null && busy) item { Panel { Label(tr("Frage den Server …", "Asking the server …")) } }
        if (found != null && found.isEmpty()) item { Panel { Text(tr("Der Papierkorb ist leer.", "The trash is empty.")) } }
        items(found.orEmpty(), key = { it.id }) { run ->
            TrashPanel(run, !busy, onRestore = { scope.launch { ask { actions.restoreRun(run.id) } } }, onPurge = { asked = run })
        }
    }
    asked?.let { run ->
        AlertDialog(
            onDismissRequest = { asked = null },
            title = { Text(tr("Endgültig löschen?", "Delete permanently?")) },
            text = { Text(tr("Der Lauf vom ${formatDate(run.id)} mit ${formatKm(run.distanceM)} km lässt sich danach nicht mehr zurückholen.", "The run of ${formatDate(run.id)} with ${formatKm(run.distanceM)} km cannot be brought back afterwards.")) },
            confirmButton = {
                TextButton({
                    asked = null
                    scope.launch { ask { actions.purgeRun(run.id) } }
                }) { Text(tr("Löschen", "Delete"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ asked = null }) { Text(tr("Abbrechen", "Cancel")) } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrashPanel(run: TrashedRun, enabled: Boolean, onRestore: () -> Unit, onPurge: () -> Unit) = Panel {
    Text(run.name, style = MaterialTheme.typography.titleMedium)
    Label("${formatDate(run.id)} · ${formatKm(run.distanceM)} km")
    val until = Instant.ofEpochMilli(run.until).atZone(ZoneId.systemDefault()).format(Lang.date("d. MMMM yyyy", "d MMMM yyyy"))
    Label(tr("Wird am $until endgültig gelöscht", "Will be deleted permanently on $until"))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onRestore, enabled = enabled) { Text(tr("Wiederherstellen", "Restore")) }
        TextButton(onPurge, enabled = enabled) { Text(tr("Endgültig löschen", "Delete permanently")) }
    }
}
