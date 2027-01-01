package de.lauftakt.ui

import de.lauftakt.tr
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
        Text(tr("Einstellungen", "Settings"), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.headlineSmall)

        LanguageSettings(settings.language, actions)
        Panel {
            Text(tr("Automatik", "Automation"), style = MaterialTheme.typography.titleMedium)
            SwitchRow(
                tr("Mit dem Lauf starten", "Start with the run"), tr("Beginnt und endet mit dem Lauf auf der Uhr", "Begins and ends with the run on your watch"),
                settings.autoStart, actions::setAutoStart,
            )
            if (settings.autoStart && settings.batteryRestricted) {
                Label(tr("Damit das zuverlässig klappt, stelle den Akkuverbrauch der App auf „Nicht eingeschränkt“.", "For this to work reliably, set the battery usage of the app to “Unrestricted”."))
                FilledTonalButton(actions::openBatterySettings) { Text(tr("App-Einstellungen öffnen", "Open app settings")) }
            }
        }
        Panel {
            Text(tr("Läufe von der Uhr", "Runs from the watch"), style = MaterialTheme.typography.titleMedium)
            SwitchRow(
                tr("Automatisch abrufen", "Fetch automatically"),
                tr("Holt gespeicherte Läufe direkt per Bluetooth, auch solche ohne Handy. Ergänzt Laufwerte wie die Bodenkontaktzeit und schließt Lücken.", "Fetches saved runs directly via Bluetooth, including those without your phone. Adds running form such as ground contact time and fills gaps."),
                settings.watchFetch, actions::setWatchFetch,
            )
            if (settings.watchFetch) {
                Label(settings.watchFetchStatus)
                FilledTonalButton(actions::fetchFromWatch, enabled = !settings.watchFetchBusy && state.run == null) { Text(tr("Jetzt abrufen", "Fetch now")) }
            }
        }
        Panel {
            Text(tr("Live-Daten", "Live data"), style = MaterialTheme.typography.titleMedium)
            SwitchRow(
                tr("Ohne Garmin Connect empfangen", "Receive without Garmin Connect"),
                tr("Die App verbindet sich selbst mit der Uhr. Garmin Connect darf daneben weiterlaufen. Kommt nichts Lesbares an, wechselt sie zurück.", "The app connects to the watch by itself. Garmin Connect may keep running alongside. If nothing readable arrives, it switches back."),
                settings.liveDirect, actions::setLiveDirect,
            )
            if (settings.liveDirect) {
                if (settings.liveProblem.isNotEmpty()) Label(tr("${settings.liveProblem}. Bis zum nächsten Start läuft es über Garmin Connect.", "${settings.liveProblem}. Until the next start it runs through Garmin Connect."))
                FilledTonalButton(actions::shareLiveProtocol) { Text(tr("Protokoll teilen", "Share log")) }
            }
        }
        Panel {
            Text(tr("Takt und Ansagen", "Beat and cues"), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(tr("Lautstärke des Takts", "Volume of the beat"), style = MaterialTheme.typography.bodyLarge)
                Label("${settings.volume} %")
            }
            Slider(
                settings.volume.toFloat(), { actions.setVolume(it.roundToInt()) },
                Modifier.semantics { contentDescription = tr("Lautstärke des Takts", "Volume of the beat") }, valueRange = 0f..100f,
            )
            SwitchRow(tr("Ansagen", "Spoken cues"), tr("Sagt an, wenn das Tempo nicht passt", "Tells you when your pace is off"), settings.speech, actions::setSpeech)
        }
        Panel {
            Text(tr("Gewohnte Schrittfrequenz", "Usual cadence"), style = MaterialTheme.typography.titleMedium)
            Label(tr("Startwert für den Takt. Beim Laufen passt er sich deinen Schritten an.", "Starting value for the beat. It adapts to your steps while you run."))
            Stepper(
                tr("Schrittfrequenz", "Cadence"), settings.usualCadence.toString(), tr("Schritte/min", "steps/min"), 36, actions::changeCadence,
            )
        }
        ShoeSettings(state, actions)
        Panel {
            Text(tr("Wetter", "Weather"), style = MaterialTheme.typography.titleMedium)
            SwitchRow(
                tr("Wetter zu Läufen abrufen", "Fetch weather for runs"),
                tr("Fragt Open-Meteo nach Tag und Ort des Laufs. Die Position wird dafür auf etwa 10 km gerundet.", "Asks Open-Meteo by day and place of the run. The position is rounded to about 10 km for this."),
                settings.weather, actions::setWeather,
            )
        }
        Panel {
            Text(tr("Namen der Läufe", "Names of the runs"), style = MaterialTheme.typography.titleMedium)
            SwitchRow(
                tr("Ort im Namen abrufen", "Fetch the place for the name"),
                tr("Fragt OpenStreetMap einmal je Gegend nach dem Ort. Der Startpunkt wird dafür auf etwa 1 km gerundet.", "Asks OpenStreetMap for the place once per area. The starting point is rounded to about 1 km for this."),
                settings.places, actions::setPlaces,
            )
            Label(tr("Ortsnamen: © OpenStreetMap-Mitwirkende", "Place names: © OpenStreetMap contributors"))
        }
        MapSettings(settings, actions)
        ReportSettings(settings, actions)
        ServerSettings(state.server, actions)
        Panel {
            Text(tr("Datensicherung", "Backup"), style = MaterialTheme.typography.titleMedium)
            Label((if (state.server.confirmed) tr("Sichere deine Läufe", "Back up your runs") else tr("Deine Läufe liegen nur in der App. Sichere sie", "Your runs are only in the app. Back them up")) + tr(" vor einem Handywechsel oder einer Deinstallation. ", " before you change phones or uninstall the app. ") +
                tr("Sicherungen enthalten auch deine Strecken, also Start und Ziel.", "Backups also contain your routes, including start and finish."))
            Label(tr("Importieren liest Sicherungen und Läufe aus Garmin Connect, dort auf der Website als „Original“ exportiert (FIT oder ZIP).", "Importing reads backups and runs from Garmin Connect, exported on its website as “Original” (FIT or ZIP)."))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(actions::exportAll, Modifier.weight(1f)) { Text(tr("Sichern", "Back up")) }
                FilledTonalButton(actions::importRuns, Modifier.weight(1f)) { Text(tr("Importieren", "Import")) }
            }
        }
        Connection(state, actions)
        UpdateSettings(state.update, state.run != null, actions)
        Label(tr("Version ${state.version}", "Version ${state.version}"), Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
private fun Connection(state: AppState, actions: AppActions) {
    var open by rememberSaveable { mutableStateOf(false) }
    Panel {
        Text(tr("Verbindung zur Uhr", "Connection to the watch"), style = MaterialTheme.typography.titleMedium)
        Label(state.status)
        TextButton({ open = !open }) { Text(if (open) tr("Messwerte ausblenden", "Hide readings") else tr("Messwerte anzeigen", "Show readings")) }
        if (open) {
            // Endet auch, wenn das Handy gesperrt oder die App verlassen wird.
            LifecycleResumeEffect(Unit) {
                actions.watchValues(true)
                onPauseOrDispose { actions.watchValues(false) }
            }
            Text(tr("Direkt von der Uhr", "Directly from the watch"), style = MaterialTheme.typography.titleSmall)
            val realtime = state.realtime
            when {
                realtime == null && !state.settings.liveDirect -> Label(tr("Schalte dafür oben „Ohne Garmin Connect empfangen“ ein.", "To use this, switch on “Receive without Garmin Connect” above."))
                realtime == null -> Label(tr("Gerade keine direkte Verbindung zur Uhr.", "No direct connection to the watch right now."))
                realtime.isEmpty() -> Label(tr("Warte auf die ersten Werte …", "Waiting for the first values …"))
                else -> realtime.forEach { (name, value) -> ValueRow(name, value) }
            }
            Text(tr("Vom Datenfeld beim Laufen", "From the data field while running"), style = MaterialTheme.typography.titleSmall)
            if (!state.receiving) Label(when {
                state.run != null -> tr("Gerade kommen keine Messwerte an.", "No readings are arriving right now.")
                !state.settings.autoStart -> tr("Vor einem Lauf kommen Messwerte nur an, wenn „Mit dem Lauf starten“ eingeschaltet ist.", "Before a run, readings only arrive if “Start with the run” is switched on.")
                else -> tr("Öffne auf der Uhr eine Laufaktivität mit dem Datenfeld. Starten musst du den Lauf dafür nicht.", "Open a running activity with the data field on your watch. You do not need to start the run for this.")
            })
            state.diagnostics.forEach { (name, value) -> ValueRow(name, value) }
        }
    }
    if (state.lastCrash.isNotEmpty()) {
        Panel {
            Text(tr("Letzter Absturz", "Last crash"), style = MaterialTheme.typography.titleMedium)
            SelectionContainer { Text(state.lastCrash, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
