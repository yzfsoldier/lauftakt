package de.lauftakt.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.lauftakt.R
import de.lauftakt.history.RunRecord
import de.lauftakt.stats.CalendarDay
import de.lauftakt.stats.Statistics
import de.lauftakt.tr
import java.time.LocalDate

/** Ein Monat mit markierten Lauftagen. Ein angetippter Tag zeigt darunter seine Läufe. */
@Composable
internal fun CalendarPanel(runs: List<RunRecord>, statistics: Statistics, today: LocalDate, name: (RunRecord) -> String, onOpen: (Long) -> Unit) {
    var offset by rememberSaveable { mutableIntStateOf(0) }
    /** Tag des Monats, 0 ohne Auswahl. */
    var chosen by rememberSaveable { mutableIntStateOf(0) }
    val month = remember(runs, offset, today) { statistics.calendar(offset, today, runs) }
    fun turn(by: Int) {
        offset += by
        chosen = 0
    }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ turn(-1) }, enabled = month.hasEarlier) { Icon(painterResource(R.drawable.ic_previous), tr("Früherer Monat", "Earlier month")) }
            Text(month.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            IconButton({ turn(1) }, enabled = offset < 0) { Icon(painterResource(R.drawable.ic_next), tr("Späterer Monat", "Later month")) }
        }
        Column {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp).clearAndSetSemantics {}) {
                month.weekdays.forEach { Text(it, Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center) }
            }
            (List<CalendarDay?>(month.blanks) { null } + month.days).chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth()) {
                    for (i in 0..6) Box(Modifier.weight(1f).height(44.dp), Alignment.Center) {
                        week.getOrNull(i)?.let { day -> Day(day, day.date == today, day.date > today, chosen == day.date.dayOfMonth) { chosen = if (chosen == it) 0 else it } }
                    }
                }
            }
        }
        Label(month.summary)
        month.days.getOrNull(chosen - 1)?.runs?.forEach { run ->
            Row(Modifier.fillMaxWidth().clickable { onOpen(run.id) }.padding(vertical = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(name(run), style = MaterialTheme.typography.bodyLarge)
                    Label(formatDate(run.startedAtMs))
                }
                Text("${formatKm(run.distanceM)} km", style = numberStyle(20))
            }
        }
    }
}

@Composable
private fun Day(day: CalendarDay, today: Boolean, future: Boolean, chosen: Boolean, onChoose: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val active = day.runs.isNotEmpty()
    val number = day.date.dayOfMonth
    Box(
        Modifier.size(40.dp).clip(CircleShape)
            .then(if (chosen) Modifier.border(2.dp, colors.onSurface, CircleShape) else if (today) Modifier.border(2.dp, colors.primary, CircleShape) else Modifier)
            .then(if (active) Modifier.clickable { onChoose(number) } else Modifier)
            .clearAndSetSemantics {
                contentDescription = if (today) tr("Heute, ", "Today, ") + day.name else day.name
                if (active) {
                    selected = chosen
                    onClick { onChoose(number); true }
                }
            },
        Alignment.Center,
    ) {
        // Der Abstand lässt den Ring um heute und um die Auswahl frei stehen.
        Box(Modifier.size(32.dp).background(if (active) colors.primary else Color.Transparent, CircleShape), Alignment.Center) {
            Text("$number", color = if (active) colors.onPrimary else if (future) colors.outline else colors.onSurface, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
        }
    }
}
