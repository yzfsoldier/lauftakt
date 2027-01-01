package de.lauftakt.ui

import de.lauftakt.Lang
import de.lauftakt.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.lauftakt.history.RunRecord
import de.lauftakt.weather.Headwind
import de.lauftakt.weather.Weather
import kotlin.math.roundToInt

/** Wetter zu einem Lauf; ohne GPS-Position bleibt es unsichtbar. */
@Composable
fun WeatherPanel(run: RunRecord, state: AppState) {
    val weather = state.weather[run.id]
    if (weather == null && (!state.settings.weather || run.points.none { it.latitude != null })) return
    Panel {
        Text(tr("Wetter", "Weather"), style = MaterialTheme.typography.titleMedium)
        if (weather == null) {
            Label(tr("Noch nicht abgerufen. Mit Internet holt die App es beim Öffnen des Verlaufs nach.", "Not fetched yet. The app catches up when you open the history while online."))
            return@Panel
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(formatTemperature(weather.temperature), Modifier.alignByBaseline(), style = numberStyle(28))
            Text(weather.description, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyLarge)
        }
        ValueRow(tr("Gefühlt", "Feels like"), formatTemperature(weather.apparent))
        ValueRow(tr("Wind (Böen)", "Wind (gusts)"), "${weather.wind.roundToInt()} (${weather.gusts.roundToInt()}) km/h")
        weather.windOrigin?.let { ValueRow(tr("Windrichtung", "Wind direction"), tr("aus $it", "from the $it")) }
        remember(run, weather) { Headwind.of(run, weather) }?.let {
            ValueRow(tr("Gegenwind", "Headwind"), tr("etwa ${(it.against * 100).roundToInt()} % der Strecke", "about ${(it.against * 100).roundToInt()} % of the route"))
            ValueRow(tr("Rückenwind", "Tailwind"), tr("etwa ${(it.behind * 100).roundToInt()} % der Strecke", "about ${(it.behind * 100).roundToInt()} % of the route"))
        }
        ValueRow(tr("Luftfeuchtigkeit", "Humidity"), "${weather.humidity} %")
        ValueRow(tr("Niederschlag", "Precipitation"), formatRain(weather))
        Text(
            tr("Wetterdaten von Open-Meteo.com (CC BY 4.0)", "Weather data from Open-Meteo.com (CC BY 4.0)"), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

fun formatTemperature(value: Double) = "${value.roundToInt()} °C"

private fun formatRain(weather: Weather) =
    if (weather.precipitation <= 0) tr("keiner", "none") else Lang.number("%.1f mm/h", weather.precipitation)
