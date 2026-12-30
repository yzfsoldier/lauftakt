package de.lauftakt.test.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.lauftakt.test.history.RunRecord
import de.lauftakt.test.weather.Headwind
import de.lauftakt.test.weather.Weather
import java.util.Locale
import kotlin.math.roundToInt

/** Wetter zu einem Lauf; ohne GPS-Position bleibt es unsichtbar. */
@Composable
fun WeatherPanel(run: RunRecord, state: AppState) {
    val weather = state.weather[run.id]
    if (weather == null && (!state.settings.weather || run.points.none { it.latitude != null })) return
    Panel {
        Text("Wetter", style = MaterialTheme.typography.titleMedium)
        if (weather == null) {
            Label("Noch nicht abgerufen. Mit Internet holt die App es beim Öffnen des Verlaufs nach.")
            return@Panel
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(formatTemperature(weather.temperature), Modifier.alignByBaseline(), style = numberStyle(28))
            Text(weather.description, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyLarge)
        }
        ValueRow("Gefühlt", formatTemperature(weather.apparent))
        ValueRow("Wind (Böen)", "${weather.wind.roundToInt()} (${weather.gusts.roundToInt()}) km/h")
        weather.windOrigin?.let { ValueRow("Windrichtung", "aus $it") }
        remember(run, weather) { Headwind.of(run, weather) }?.let {
            ValueRow("Gegenwind", "etwa ${(it.against * 100).roundToInt()} % der Strecke")
            ValueRow("Rückenwind", "etwa ${(it.behind * 100).roundToInt()} % der Strecke")
        }
        ValueRow("Luftfeuchtigkeit", "${weather.humidity} %")
        ValueRow("Niederschlag", formatRain(weather))
        Text(
            "Wetterdaten von Open-Meteo.com (CC BY 4.0)", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

fun formatTemperature(value: Double) = "${value.roundToInt()} °C"

private fun formatRain(weather: Weather) =
    if (weather.precipitation <= 0) "keiner" else String.format(Locale.GERMANY, "%.1f mm/h", weather.precipitation)
