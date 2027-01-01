package de.lauftakt.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(state: AppState, actions: AppActions, modifier: Modifier = Modifier) {
    val settings = state.settings
    Column(
        modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Einstellungen", Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.headlineSmall)

        Panel {
            Text("Automatik", style = MaterialTheme.typography.titleMedium)
            SwitchRow(
                "Mit dem Lauf starten", "Beginnt und endet mit dem Lauf auf der Uhr",
                settings.autoStart, actions::setAutoStart,
            )
            if (settings.autoStart && settings.batteryRestricted) {
                Label("Damit das zuverlässig klappt, stelle den Akkuverbrauch der App auf „Nicht eingeschränkt“.")
                FilledTonalButton(actions::openBatterySettings) { Text("App-Einstellungen öffnen") }
            }
        }
        Panel {
            Text("Läufe von der Uhr", style = MaterialTheme.typography.titleMedium)
            SwitchRow(
                "Automatisch abrufen",
                "Holt gespeicherte Läufe direkt per Bluetooth, auch solche ohne Handy. Ergänzt Laufwerte wie die Bodenkontaktzeit und schließt Lücken.",
                settings.watchFetch, actions::setWatchFetch,
            )
            if (settings.watchFetch) {
                Label(settings.watchFetchStatus)
                FilledTonalButton(actions::fetchFromWatch, enabled = !settings.watchFetchBusy && state.run == null) { Text("Jetzt abrufen") }
            }
        }
        Panel {
            Text("Live-Daten", style = MaterialTheme.typography.titleMedium)
            SwitchRow(
                "Ohne Garmin Connect empfangen",
                "Die App verbindet sich selbst mit der Uhr. Garmin Connect darf daneben weiterlaufen. Kommt nichts Lesbares an, wechselt sie zurück.",
                settings.liveDirect, actions::setLiveDirect,
            )
            if (settings.liveDirect) {
                if (settings.liveProblem.isNotEmpty()) Label("${settings.liveProblem}. Bis zum nächsten Start läuft es über Garmin Connect.")
                FilledTonalButton(actions::shareLiveProtocol) { Text("Protokoll teilen") }
            }
        }
        Panel {
            Text("Takt und Ansagen", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Lautstärke des Takts", style = MaterialTheme.typography.bodyLarge)
                Label("${settings.volume} %")
            }
            Slider(
                settings.volume.toFloat(), { actions.setVolume(it.roundToInt()) },
                Modifier.semantics { contentDescription = "Lautstärke des Takts" }, valueRange = 0f..100f,
            )
            SwitchRow("Ansagen", "Sagt an, wenn das Tempo nicht passt", settings.speech, actions::setSpeech)
        }
        Panel {
            Text("Gewohnte Schrittfrequenz", style = MaterialTheme.typography.titleMedium)
            Label("Startwert für den Takt. Beim Laufen passt er sich deinen Schritten an.")
            Stepper(
                "Schrittfrequenz", settings.usualCadence.toString(), "Schritte/min", 36, actions::changeCadence,
            )
        }
        ShoeSettings(state, actions)
        Panel {
            Text("Wetter", style = MaterialTheme.typography.titleMedium)
            SwitchRow(
                "Wetter zu Läufen abrufen",
                "Fragt Open-Meteo nach Tag und Ort des Laufs. Die Position wird dafür auf etwa 10 km gerundet.",
                settings.weather, actions::setWeather,
            )
        }
        Panel {
            Text("Namen der Läufe", style = MaterialTheme.typography.titleMedium)
            SwitchRow(
                "Ort im Namen abrufen",
                "Fragt OpenStreetMap einmal je Gegend nach dem Ort. Der Startpunkt wird dafür auf etwa 1 km gerundet.",
                settings.places, actions::setPlaces,
            )
            Label("Ortsnamen: © OpenStreetMap-Mitwirkende")
        }
        MapSettings(settings, actions)
        ReportSettings(settings, actions)
        ServerSettings(state.server, actions)
        Panel {
            Text("Datensicherung", style = MaterialTheme.typography.titleMedium)
            Label((if (state.server.confirmed) "Sichere deine Läufe" else "Deine Läufe liegen nur in der App. Sichere sie") + " vor einem Handywechsel oder einer Deinstallation. " +
                "Sicherungen enthalten auch deine Strecken, also Start und Ziel.")
            Label("Importieren liest Sicherungen und Läufe aus Garmin Connect, dort auf der Website als „Original“ exportiert (FIT oder ZIP).")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(actions::exportAll, Modifier.weight(1f)) { Text("Sichern") }
                FilledTonalButton(actions::importRuns, Modifier.weight(1f)) { Text("Importieren") }
            }
        }
        Connection(state, actions)
        UpdateSettings(state.update, state.run != null, actions)
        Label("Version ${state.version}", Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
private fun Connection(state: AppState, actions: AppActions) {
    var open by rememberSaveable { mutableStateOf(false) }
    Panel {
        Text("Verbindung zur Uhr", style = MaterialTheme.typography.titleMedium)
        Label(state.status)
        TextButton({ open = !open }) { Text(if (open) "Messwerte ausblenden" else "Messwerte anzeigen") }
        if (open) {
            // Endet auch, wenn das Handy gesperrt oder die App verlassen wird.
            LifecycleResumeEffect(Unit) {
                actions.watchValues(true)
                onPauseOrDispose { actions.watchValues(false) }
            }
            Text("Direkt von der Uhr", style = MaterialTheme.typography.titleSmall)
            val realtime = state.realtime
            when {
                realtime == null && !state.settings.liveDirect -> Label("Schalte dafür oben „Ohne Garmin Connect empfangen“ ein.")
                realtime == null -> Label("Gerade keine direkte Verbindung zur Uhr.")
                realtime.isEmpty() -> Label("Warte auf die ersten Werte …")
                else -> realtime.forEach { (name, value) -> ValueRow(name, value) }
            }
            Text("Vom Datenfeld beim Laufen", style = MaterialTheme.typography.titleSmall)
            if (!state.receiving) Label(when {
                state.run != null -> "Gerade kommen keine Messwerte an."
                !state.settings.autoStart -> "Vor einem Lauf kommen Messwerte nur an, wenn „Mit dem Lauf starten“ eingeschaltet ist."
                else -> "Öffne auf der Uhr eine Laufaktivität mit dem Datenfeld. Starten musst du den Lauf dafür nicht."
            })
            state.diagnostics.forEach { (name, value) -> ValueRow(name, value) }
        }
    }
    if (state.lastCrash.isNotEmpty()) {
        Panel {
            Text("Letzter Absturz", style = MaterialTheme.typography.titleMedium)
            SelectionContainer { Text(state.lastCrash, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
