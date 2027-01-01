package de.lauftakt.ui

import de.lauftakt.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import de.lauftakt.history.RunFilter

internal val FilterSaver = listSaver<RunFilter, Any?>(
    { listOf(it.text, it.year, it.length?.name) },
    { (text, year, length) -> RunFilter(text as String, year as Int?, (length as String?)?.let(RunFilter.Length::valueOf)) },
)

/** Suche und Filter über dem Verlauf, wie im Web. [years] sind die Jahre mit Läufen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HistoryFilter(filter: RunFilter, years: List<Int>, onChange: (RunFilter) -> Unit) {
    val focus = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            filter.text, { onChange(filter.copy(text = it.take(100))) }, Modifier.fillMaxWidth(),
            label = { Text(tr("Suche", "Search")) }, placeholder = { Text(tr("Ort, Monat, Wetter, Notiz", "Place, month, weather, note")) }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice(tr("Jahr", "Year"), filter.year, years, Int::toString) { onChange(filter.copy(year = it)) }
            Choice(tr("Länge", "Distance"), filter.length, RunFilter.Length.entries, { it.label }) { onChange(filter.copy(length = it)) }
            if (filter.active) {
                TextButton({
                    focus.clearFocus()
                    onChange(RunFilter())
                }) { Text(tr("Zurücksetzen", "Reset")) }
            }
        }
    }
}

@Composable
private fun <T : Any> Choice(name: String, chosen: T?, options: List<T>, label: (T) -> String, onChoose: (T?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(chosen != null, { open = true }, { Text(if (chosen == null) "$name ▾" else "${label(chosen)} ▾") })
        DropdownMenu(open, { open = false }) {
            for (option in listOf(null) + options) {
                DropdownMenuItem({ Text(option?.let(label) ?: tr("Alle", "All")) }, {
                    open = false
                    onChoose(option)
                })
            }
        }
    }
}
