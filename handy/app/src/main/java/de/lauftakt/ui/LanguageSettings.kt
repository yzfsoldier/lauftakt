package de.lauftakt.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import de.lauftakt.Language
import de.lauftakt.tr

/** [chosen] ist das Kürzel der Sprache; leer heißt: wie das Handy. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LanguageSettings(chosen: String, actions: AppActions) {
    Panel {
        Text(tr("Sprache", "Language"), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(chosen.isEmpty(), { actions.setLanguage("") }, { Text(tr("Wie das Handy", "Same as the phone")) })
            for (language in Language.entries) {
                FilterChip(chosen == language.code, { actions.setLanguage(language.code) }, { Text(language.ownName) })
            }
        }
        Label(tr("Gilt auch für Ansagen und neue KI-Berichte.", "Also applies to spoken cues and new AI reports."))
    }
}
