package de.lauftakt.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import de.lauftakt.R
import de.lauftakt.history.RunRecord
import de.lauftakt.stats.Statistics
import de.lauftakt.tr
import java.time.ZoneId

/** Rekorde, die dieser Lauf aufgestellt hat; ohne welche steht hier nichts. */
@Composable
internal fun NewRecordsPanel(run: RunRecord, history: List<RunRecord>?) {
    val records = remember(run, history) {
        if (run.distanceM < MIN_DISTANCE_M) emptyList()
        else Statistics(ZoneId.systemDefault()).newRecords(run, history.orEmpty().filter { it.distanceM >= MIN_DISTANCE_M })
    }
    if (records.isEmpty()) return
    Panel {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_trophy), null, Modifier.size(28.dp), MaterialTheme.colorScheme.primary)
            Text(if (records.size == 1) tr("Neuer Rekord", "New record") else tr("${records.size} neue Rekorde", "${records.size} new records"), style = MaterialTheme.typography.titleMedium)
        }
        records.forEach {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(recordName(it.kind), style = MaterialTheme.typography.bodyLarge)
                    Label(tr("Vorher ", "Before: ") + recordValue(it.kind, it.previous) + if (it.beaten) tr(", inzwischen überboten", ", beaten since") else "")
                }
                Text(recordValue(it.kind, it.value), style = numberStyle(20))
            }
        }
    }
}
