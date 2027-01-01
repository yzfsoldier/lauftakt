package de.lauftakt.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import de.lauftakt.tr
import kotlinx.coroutines.launch
import java.time.ZoneId

private const val MAX_HITS = 6

/** Zeitzone des Kontos auf dem Server. Die App selbst richtet sich nach dem Handy. */
@Composable
internal fun TimezoneSettings(current: String, actions: AppActions) = Panel {
    val scope = rememberCoroutineScope()
    val phone = ZoneId.systemDefault().id
    var choosing by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    fun save(zone: String) {
        busy = true
        error = ""
        scope.launch {
            error = actions.saveTimezone(zone)
            busy = false
            if (error.isEmpty()) {
                choosing = false
                search = ""
            }
        }
    }

    Text(tr("Zeitzone", "Time zone"), style = MaterialTheme.typography.titleMedium)
    Text(label(current), style = MaterialTheme.typography.bodyLarge)
    Label(tr("Sie bestimmt Uhrzeiten, Tage und Wochen im Web. Auf dem Handy gilt dessen eigene.", "It sets times, days and weeks on the web. Your phone uses its own."))
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
    if (!choosing) {
        FilledTonalButton({ choosing = true }, enabled = !busy) { Text(tr("Zeitzone ändern", "Change time zone")) }
        return@Panel
    }
    OutlinedTextField(
        search, { search = it }, Modifier.fillMaxWidth(), label = { Text(tr("Suchen, etwa Berlin", "Search, for example London")) }, singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
    )
    // Ohne Eingabe liegt die des Handys am nächsten.
    val hits = remember(search, phone) { if (search.isBlank()) listOf(phone) else zones().filter { label(it).contains(search.trim(), ignoreCase = true) } }
    for (zone in hits.take(MAX_HITS)) Text(
        label(zone) + if (zone == phone) tr(" (dieses Handy)", " (this phone)") else "",
        Modifier.fillMaxWidth().clickable(enabled = !busy, role = Role.Button) { save(zone) }.padding(vertical = 12.dp),
    )
    if (hits.isEmpty()) Label(tr("Nichts gefunden. Suche nach einer großen Stadt in der Nähe.", "Nothing found. Search for a large city nearby."))
    if (hits.size > MAX_HITS) Label(tr("${hits.size - MAX_HITS} weitere, bitte genauer suchen", "${hits.size - MAX_HITS} more, please search more precisely"))
    TextButton({ choosing = false; search = ""; error = "" }, enabled = !busy) { Text(tr("Abbrechen", "Cancel")) }
}

private fun label(zone: String) = zone.replace('_', ' ')

/** Nur Orte, ohne technische Bezeichnungen wie Etc/GMT+1. */
private fun zones() = ZoneId.getAvailableZoneIds().filter { '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/") }.sorted()
