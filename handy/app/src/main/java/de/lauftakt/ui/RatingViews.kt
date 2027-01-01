package de.lauftakt.ui

import de.lauftakt.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.lauftakt.rating.Feeling
import de.lauftakt.rating.RunRating
import kotlin.math.roundToInt

@Composable
fun RatingPanel(rating: RunRating?, onSave: (RunRating) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Panel {
        Text(tr("Deine Bewertung", "Your rating"), style = MaterialTheme.typography.titleMedium)
        if (editing) {
            RatingForm(rating ?: RunRating(), { editing = false; onSave(it) }) { editing = false }
            return@Panel
        }
        if (rating == null) Label(tr("Wie anstrengend war der Lauf, und wie hast du dich gefühlt?", "How hard was the run, and how did you feel?"))
        else {
            rating.effort?.let { ValueRow(tr("Anstrengung", "Effort"), effortText(it)) }
            rating.feeling?.let { ValueRow(tr("Gefühl", "Feeling"), "${it.symbol} ${it.label}") }
            if (rating.note.isNotBlank()) Text(rating.note, style = MaterialTheme.typography.bodyMedium)
        }
        FilledTonalButton({ editing = true }) { Text(if (rating == null) tr("Lauf bewerten", "Rate this run") else tr("Bearbeiten", "Edit")) }
    }
}

@Composable
private fun RatingForm(rating: RunRating, onSave: (RunRating) -> Unit, onCancel: () -> Unit) {
    /** 0 steht für "keine Angabe". */
    var effort by rememberSaveable { mutableIntStateOf(rating.effort ?: 0) }
    var feeling by rememberSaveable { mutableStateOf(rating.feeling) }
    var note by rememberSaveable { mutableStateOf(rating.note) }
    ValueRow(tr("Anstrengung", "Effort"), if (effort == 0) tr("keine Angabe", "not set") else effortText(effort))
    Slider(
        effort.toFloat(), { effort = it.roundToInt() },
        Modifier.semantics { contentDescription = tr("Anstrengung", "Effort") },
        valueRange = 0f..RunRating.MAX_EFFORT.toFloat(), steps = RunRating.MAX_EFFORT - 1,
    )
    ValueRow(tr("Gefühl", "Feeling"), feeling?.label ?: tr("keine Angabe", "not set"))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Feeling.entries.forEach { option ->
            // Nochmaliges Tippen nimmt die Auswahl zurück.
            FeelingButton(option, option == feeling, Modifier.weight(1f)) {
                feeling = if (feeling == option) null else option
            }
        }
    }
    OutlinedTextField(
        note, { note = it.take(RunRating.MAX_NOTE) }, Modifier.fillMaxWidth(),
        label = { Text(tr("Notizen", "Notes")) }, minLines = 3, maxLines = 6,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ onSave(RunRating(effort.takeIf { it > 0 }, feeling, note.trim())) }) { Text(tr("Speichern", "Save")) }
        TextButton(onCancel) { Text(tr("Abbrechen", "Cancel")) }
    }
}

@Composable
private fun FeelingButton(feeling: Feeling, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier.height(52.dp).clip(shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = feeling.label },
        shape, if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
    ) {
        Box(contentAlignment = Alignment.Center) { Text(feeling.symbol, fontSize = 26.sp) }
    }
}

private fun effortText(effort: Int) = tr("$effort von ${RunRating.MAX_EFFORT}, ${RunRating.effortLabel(effort)}", "$effort of ${RunRating.MAX_EFFORT}, ${RunRating.effortLabel(effort)}")
