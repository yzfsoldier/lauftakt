package de.lauftakt.ui

import de.lauftakt.Lang
import de.lauftakt.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.lauftakt.R
import de.lauftakt.stats.Period
import de.lauftakt.stats.Record
import de.lauftakt.stats.Statistics
import de.lauftakt.stats.Streak
import de.lauftakt.stats.Summary
import kotlin.math.roundToInt
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun StatsScreen(
    state: AppState, actions: AppActions, modifier: Modifier = Modifier, today: LocalDate = LocalDate.now(),
) {
    var period by rememberSaveable { mutableStateOf(Period.WEEK) }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(state.run == null) { actions.loadHistory() }
    val runs = remember(state.history) { state.history.orEmpty().filter { it.distanceM >= MIN_DISTANCE_M } }
    val statistics = remember { Statistics(ZoneId.systemDefault()) }
    val span = remember(runs, period, offset, today) { statistics.span(period, offset, today, runs) }
    val selected = remember(runs, span) { statistics.within(runs, span) }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(tr("Statistik", "Statistics"), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.headlineSmall)
        if (runs.isNotEmpty()) StreakPanel(remember(runs, today) { statistics.streak(runs, today) })
        if (runs.isNotEmpty()) CalendarPanel(runs, statistics, today, state::name, actions::openRun)
        if (runs.isNotEmpty()) WeeklyPanel(runs, statistics, today)
        PeriodPicker(period) {
            period = it
            offset = 0
        }
        if (runs.isEmpty()) {
            Panel {
                if (state.history == null) Label(tr("Läufe werden geladen …", "Loading runs …"))
                else {
                    Text(tr("Noch keine Läufe", "No runs yet"), style = MaterialTheme.typography.titleMedium)
                    Label(tr("Nach deinem ersten Lauf findest du hier Statistiken und Rekorde.", "After your first run you will find statistics and records here."))
                }
            }
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (period != Period.TOTAL) {
                IconButton({ offset-- }, enabled = runs.any { statistics.date(it) < span.start }) {
                    Icon(painterResource(R.drawable.ic_previous), tr("Früherer Zeitraum", "Earlier period"))
                }
            }
            Text(
                statistics.title(period, span), Modifier.weight(1f).padding(vertical = 8.dp),
                style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
            )
            if (period != Period.TOTAL) {
                IconButton({ offset++ }, enabled = offset < 0) {
                    Icon(painterResource(R.drawable.ic_next), tr("Späterer Zeitraum", "Later period"))
                }
            }
        }
        val summary = remember(selected) { statistics.summarize(selected) }
        Panel {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(formatKm(summary.distanceM), Modifier.alignByBaseline(), style = numberStyle(44))
                Label("km", Modifier.alignByBaseline())
            }
            if (period != Period.TOTAL) {
                val before = remember(runs, period, offset, today) {
                    statistics.within(runs, statistics.span(period, offset - 1, today, runs)).sumOf { it.distanceM }
                }
                Label("${period.previous}: ${formatKm(before)} km")
            }
            if (selected.isEmpty()) Label(tr("Keine Läufe in diesem Zeitraum", "No runs in this period"))
            else DistanceBars(remember(period, span, selected) { statistics.buckets(period, span, selected) })
        }
        if (selected.isNotEmpty()) Metrics(period, statistics.weeks(span), summary)
        val records = remember(runs) { statistics.records(runs) }
        Panel {
            Text(tr("Rekorde", "Records"), style = MaterialTheme.typography.titleMedium)
            Label(tr("Aus allen Läufen. Bestzeiten zählen auch innerhalb längerer Läufe, Pausen eingerechnet.", "From all runs. Best times also count within longer runs, breaks included."))
            records.forEach { RecordRow(it) { id -> actions.openRun(id) } }
        }
    }
}

/** Hängt nicht vom gewählten Zeitraum ab und steht deshalb darüber. */
@Composable
private fun StreakPanel(streak: Streak) = Panel {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${streak.weeks}", Modifier.alignByBaseline(), style = numberStyle(44))
        Text(streak.unit, Modifier.alignByBaseline(), style = MaterialTheme.typography.titleMedium)
    }
    val weeks = tr("In ${streak.recent.count { it }} der letzten ${streak.recent.size} Wochen gelaufen", "Ran in ${streak.recent.count { it }} of the last ${streak.recent.size} weeks")
    Row(Modifier.fillMaxWidth().semantics { contentDescription = weeks }, Arrangement.spacedBy(6.dp)) {
        streak.recent.forEachIndexed { i, ran ->
            val color = if (ran) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest
            // Diese Woche ist noch offen.
            val open = !ran && i == streak.recent.lastIndex
            Box(Modifier.weight(1f).height(12.dp).then(if (open) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier.background(color, CircleShape)))
        }
    }
    Label(streak.hint)
    Label(streak.record)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeriodPicker(selected: Period, onSelect: (Period) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Period.entries.forEachIndexed { i, period ->
            SegmentedButton(
                period == selected, { onSelect(period) },
                SegmentedButtonDefaults.itemShape(i, Period.entries.size), icon = {},
            ) { Text(period.label, maxLines = 1) }
        }
    }
}

@Composable
private fun Metrics(period: Period, weeks: Int, summary: Summary) {
    val metrics = listOfNotNull(
        Triple(tr("Läufe", "Runs"), "${summary.runs}", ""),
        Triple(tr("Laufzeit", "Time"), formatDuration(summary.durationMs), ""),
        summary.paceSeconds?.let { Triple(tr("Tempo", "Pace"), formatPace(it), "min/km") },
        Triple(tr("Pro Lauf", "Per run"), formatKm(summary.distanceM / summary.runs), "km"),
        if (period == Period.TOTAL) Triple(tr("Pro Woche", "Per week"), formatKm(summary.distanceM / weeks), "km") else null,
        summary.onTarget?.let { Triple(tr("Tempo passte", "On pace"), "${(it * 100).roundToInt()}", "%") },
        summary.heartRate?.let { Triple(tr("Puls im Schnitt", "Average heart rate"), "$it", "/min") },
        summary.ascentM?.let { Triple(tr("Anstieg", "Ascent"), "$it", "m") },
    )
    metrics.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { (label, value, unit) -> Metric(label, value, unit, Modifier.weight(1f)) }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun RecordRow(record: Record, onOpen: (Long) -> Unit) {
    val id = record.runId
    Row(
        (if (id != null) Modifier.clickable { onOpen(id) } else Modifier).fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(recordName(record.kind), style = MaterialTheme.typography.bodyLarge)
            Label((if (id == null) tr("ab ", "from ") else "") + record.date.format(recordDate))
        }
        Text(recordValue(record.kind, record.value), style = numberStyle(20))
    }
}

private val recordDate get() = Lang.date("d. MMM yyyy", "d MMM yyyy")

internal fun recordName(kind: Record.Kind) = when (kind) {
    is Record.BestTime -> when (kind.meters) {
        21_098 -> tr("Schnellster Halbmarathon", "Fastest half marathon")
        42_195 -> tr("Schnellster Marathon", "Fastest marathon")
        1000 -> tr("Schnellster Kilometer", "Fastest kilometre")
        else -> tr("Schnellste ${kind.meters / 1000} km", "Fastest ${kind.meters / 1000} km")
    }
    Record.Other.LONGEST_RUN -> tr("Längster Lauf", "Longest run")
    Record.Other.BEST_WEEK -> tr("Stärkste Woche", "Best week")
    Record.Other.WEEK_STREAK -> tr("Wochen in Folge gelaufen", "Weeks in a row with a run")
    Record.Other.MOST_ASCENT -> tr("Meiste Höhenmeter", "Most ascent")
    Record.Other.BEST_ON_TARGET -> tr("Beste Tempotreue (ab 3 km)", "Best pace accuracy (from 3 km)")
}

internal fun recordValue(kind: Record.Kind, value: Int) = when (kind) {
    is Record.BestTime -> formatDuration(value * 1000L)
    Record.Other.LONGEST_RUN, Record.Other.BEST_WEEK -> "${formatKm(value)} km"
    Record.Other.WEEK_STREAK -> "$value"
    Record.Other.MOST_ASCENT -> "$value m"
    Record.Other.BEST_ON_TARGET -> "$value %"
}
