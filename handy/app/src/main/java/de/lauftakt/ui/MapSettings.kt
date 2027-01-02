package de.lauftakt.ui

import de.lauftakt.tr
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

@Composable
fun MapSettings(settings: SettingsState, actions: AppActions) {
    Panel {
        Text(tr("Karte", "Map"), style = MaterialTheme.typography.titleMedium)
        SwitchRow(
            tr("Strecken auf einer Karte zeigen", "Show routes on a map"),
            tr("Lädt Kartenausschnitte von ${if (settings.carto) "CARTO" else "OpenStreetMap"}, wenn du einen Lauf ", "Loads map tiles from ${if (settings.carto) "CARTO" else "OpenStreetMap"} when you open a run. ") +
                tr("öffnest. Der Dienst erfährt dadurch, in welcher Gegend du läufst, aber nicht deine genaue Strecke.", "The service learns which area you run in, but not your exact route."),
            settings.map, actions::setMap,
        )
        if (!settings.map) return@Panel
        SwitchRow(
            tr("Dunkle Karte", "Dark map"), tr("Im hellen und im dunklen Design. Mit eigenem Server gilt sie auch im Web.", "In the light and the dark theme. With your own server it also applies on the web."), settings.darkMap, actions::setDarkMap,
        )
        Label(
            if (settings.carto) tr("Den Schlüssel für CARTO liefert dein Server.", "The key for CARTO comes from your server.")
            else tr("Hat dein Server einen Schlüssel für CARTO, kommt die Karte nach dem Verbinden von dort, im ruhigeren Stil.", "If your server has a key for CARTO, the map comes from there once connected, in a calmer style."),
        )
    }
}
