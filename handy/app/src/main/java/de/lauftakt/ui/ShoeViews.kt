package de.lauftakt.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.lauftakt.shoes.Shoe
import de.lauftakt.shoes.ShoeBox
import java.util.UUID

/** Alle Schuhe mit ihrem Kilometerstand. */
@Composable
internal fun ShoeSettings(state: AppState, actions: AppActions) {
    val history = state.history
    // Ohne Läufe wäre der Kilometerstand falsch.
    val missing = history == null && state.shoes.shoes.isNotEmpty()
    LaunchedEffect(missing) { if (missing) actions.loadHistory() }
    /** Kennung des Schuhs im Formular, leer für einen neuen. */
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val box = state.shoes
    val runs = remember(history) { history.orEmpty().map { it.id to it.distanceM } }
    val distances = remember(box, runs) { box.distances(runs) }
    Panel {
        Text("Schuhe", style = MaterialTheme.typography.titleMedium)
        Label("Neue Läufe zählen automatisch für den aktiven Schuh. Bei jedem Lauf kannst du auch einen anderen wählen.")
        for (shoe in box.shoes) {
            Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = "Bearbeiten") { editing = shoe.id }.padding(vertical = 8.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(shoe.model, style = MaterialTheme.typography.bodyLarge)
                    Label(
                        listOfNotNull(
                            shoe.size.takeIf { it.isNotEmpty() }?.let { "Größe $it" },
                            if (history == null) "Kilometer werden geladen …" else "${formatKm(distances.getValue(shoe.id))} km",
                        ).joinToString(" · "),
                    )
                }
                if (shoe == box.active) Text("Aktiv", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
        val id = editing
        if (id == null) FilledTonalButton({ editing = "" }) { Text("Schuh hinzufügen") }
        // Je Schuh ein eigenes Formular, sonst blieben beim Wechsel die Eingaben des vorigen stehen.
        else key(id) { ShoeForm(box[id], box, actions) { editing = null } }
    }
}

@Composable
private fun ShoeForm(shoe: Shoe?, box: ShoeBox, actions: AppActions, onClose: () -> Unit) {
    var model by rememberSaveable { mutableStateOf(shoe?.model.orEmpty()) }
    var size by rememberSaveable { mutableStateOf(shoe?.size.orEmpty()) }
    var start by rememberSaveable { mutableStateOf(shoe?.startM?.takeIf { it > 0 }?.let(::formatKm).orEmpty()) }
    var active by rememberSaveable { mutableStateOf(if (shoe == null) box.active == null else shoe == box.active) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val startM = Shoe.parseKm(start)
    if (deleting && shoe != null) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Schuh löschen?") },
            text = { Text("${shoe.label} wird gelöscht. Die Läufe bleiben, sind aber keinem Schuh mehr zugeordnet.") },
            confirmButton = { TextButton({ actions.deleteShoe(shoe.id); onClose() }) { Text("Löschen") } },
            dismissButton = { TextButton({ deleting = false }) { Text("Abbrechen") } },
        )
    }
    Text(if (shoe == null) "Neuer Schuh" else "Schuh bearbeiten", style = MaterialTheme.typography.titleSmall)
    OutlinedTextField(model, { model = it.take(Shoe.MAX_MODEL) }, Modifier.fillMaxWidth(), label = { Text("Modell") }, singleLine = true)
    OutlinedTextField(size, { size = it.take(Shoe.MAX_SIZE) }, Modifier.fillMaxWidth(), label = { Text("Größe") }, singleLine = true)
    OutlinedTextField(
        start, { start = it.take(8) }, Modifier.fillMaxWidth(), label = { Text("Schon gelaufene Kilometer") }, singleLine = true, isError = startM == null,
        supportingText = { Text(if (startM == null) "Bitte als Zahl, etwa 412,5" else "Bevor Lauftakt mitgezählt hat") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
    SwitchRow("Aktiv", "Gilt für Läufe ab jetzt", active) { active = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            {
                actions.saveShoe(Shoe(shoe?.id ?: UUID.randomUUID().toString(), model.trim(), size.trim(), startM!!), active)
                onClose()
            },
            enabled = model.isNotBlank() && startM != null,
        ) { Text("Speichern") }
        TextButton(onClose) { Text("Abbrechen") }
        if (shoe != null) TextButton({ deleting = true }) { Text("Löschen") }
    }
}

/** Mit welchem Schuh der Lauf zählt. Ohne Schuhe unsichtbar. */
@Composable
internal fun RunShoePanel(runId: Long, box: ShoeBox, /** Null heißt ohne Schuh. */ onChoose: (String?) -> Unit) {
    if (box.shoes.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Panel {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Schuh", style = MaterialTheme.typography.titleMedium)
                Label(box.of(runId)?.label ?: "Kein Schuh")
            }
            Box {
                FilledTonalButton({ open = true }) { Text("Schuh ändern") }
                DropdownMenu(open, { open = false }) {
                    for (shoe in box.shoes) DropdownMenuItem({ Text(shoe.label) }, onClick = { open = false; onChoose(shoe.id) })
                    DropdownMenuItem({ Text("Ohne Schuh") }, onClick = { open = false; onChoose(null) })
                }
            }
        }
    }
}
