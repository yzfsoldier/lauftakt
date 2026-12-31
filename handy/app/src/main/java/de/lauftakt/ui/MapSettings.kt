package de.lauftakt.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

@Composable
fun MapSettings(settings: SettingsState, actions: AppActions) {
    Panel {
        Text("Karte", style = MaterialTheme.typography.titleMedium)
        SwitchRow(
            "Strecken auf einer Karte zeigen",
            "Lädt Kartenausschnitte von ${if (settings.carto) "CARTO" else "OpenStreetMap"}, wenn du einen Lauf " +
                "öffnest. Der Dienst erfährt dadurch, in welcher Gegend du läufst, aber nicht deine genaue Strecke.",
            settings.map, actions::setMap,
        )
        if (!settings.map) return@Panel
        SwitchRow(
            "Dunkle Karte im dunklen Design", "Sonst bleibt die Karte immer hell.", settings.darkMap, actions::setDarkMap,
        )
        Label(
            if (settings.carto) "Den Schlüssel für CARTO liefert dein Server."
            else "Hat dein Server einen Schlüssel für CARTO, kommt die Karte nach dem Verbinden von dort, im ruhigeren Stil.",
        )
    }
}
