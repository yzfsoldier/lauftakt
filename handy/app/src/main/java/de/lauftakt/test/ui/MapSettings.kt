package de.lauftakt.test.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun MapSettings(settings: SettingsState, actions: AppActions) {
    // Bewusst nicht "saveable": Der Schlüssel soll nicht im gesicherten Bildschirmzustand landen.
    var key by remember { mutableStateOf("") }
    Panel {
        Text("Karte", style = MaterialTheme.typography.titleMedium)
        SwitchRow(
            "Strecken auf einer Karte zeigen",
            "Lädt Kartenausschnitte von ${if (settings.mapKeySet) "CARTO" else "OpenStreetMap"}, wenn du einen Lauf " +
                "öffnest. Der Dienst erfährt dadurch, in welcher Gegend du läufst, aber nicht deine genaue Strecke.",
            settings.map, actions::setMap,
        )
        if (!settings.map) return@Panel
        SwitchRow(
            "Dunkle Karte im dunklen Design", "Sonst bleibt die Karte immer hell.", settings.darkMap, actions::setDarkMap,
        )
        OutlinedTextField(
            key, { key = it }, Modifier.fillMaxWidth(),
            label = { Text("CARTO-Schlüssel") }, singleLine = true,
            supportingText = {
                Text(
                    if (settings.mapKeySet) "Gespeichert. Steht „API KEY REQUIRED“ auf der Karte, stimmt er nicht."
                    else "Für den ruhigeren Kartenstil von CARTO. Ohne Schlüssel erscheint OpenStreetMap.",
                )
            },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                {
                    actions.saveMapKey(key.trim())
                    key = ""
                },
                enabled = key.isNotBlank(),
            ) { Text("Schlüssel speichern") }
            if (settings.mapKeySet) TextButton({ actions.saveMapKey("") }) { Text("Entfernen") }
        }
    }
}
