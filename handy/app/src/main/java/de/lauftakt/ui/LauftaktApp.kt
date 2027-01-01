package de.lauftakt.ui

import de.lauftakt.tr
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import de.lauftakt.R

/**
 * Hauptbereiche der App. Ein neuer Bereich (Auswertung, weitere Sportarten …) braucht
 * hier einen Eintrag und unten im `when` seinen Bildschirm.
 */
enum class Section(private val de: String, private val en: String, @DrawableRes val icon: Int) {
    RUN("Lauf", "Run", R.drawable.ic_run),
    HISTORY("Verlauf", "History", R.drawable.ic_history),
    STATS("Statistik", "Statistics", R.drawable.ic_stats),
    SETTINGS("Einstellungen", "Settings", R.drawable.ic_tune);

    val title get() = tr(de, en)
}

@Composable
fun LauftaktApp(state: AppState, actions: AppActions) {
    var section by rememberSaveable { mutableStateOf(Section.RUN) }
    LaunchedEffect(state.openRun) { if (state.openRun != null) section = Section.HISTORY }
    LaunchedEffect(state.openStats) { if (state.openStats > 0) section = Section.STATS }
    // Bei großer Systemschrift wächst die Leiste nur wenig mit, sonst wird „Einstellungen“ abgeschnitten.
    val labelSize = LocalDensity.current.fontScale.let { 11.sp * (minOf(it, 1.1f) / it) }
    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Section.entries.forEach {
                    NavigationBarItem(
                        selected = it == section,
                        onClick = { section = it },
                        icon = { Icon(painterResource(it.icon), null) },
                        // Etwas enger als üblich, damit „Einstellungen“ neben drei weiteren Einträgen in eine Zeile passt.
                        label = {
                            Text(
                                it.title, fontSize = labelSize, letterSpacing = 0.sp,
                                softWrap = false, overflow = TextOverflow.Visible,
                            )
                        },
                    )
                }
            }
        },
    ) { inset ->
        val modifier = Modifier.padding(inset).consumeWindowInsets(inset)
        when (section) {
            Section.RUN -> RunScreen(state, actions, modifier)
            // Die Karte eines Laufs reicht bis unter die Statusleiste, deshalb bleibt der obere Rand hier offen.
            Section.HISTORY -> {
                val direction = LocalLayoutDirection.current
                val open = PaddingValues(
                    start = inset.calculateStartPadding(direction), end = inset.calculateEndPadding(direction),
                    bottom = inset.calculateBottomPadding(),
                )
                HistoryScreen(state, actions, Modifier.padding(open).consumeWindowInsets(open))
            }
            Section.STATS -> StatsScreen(state, actions, modifier)
            Section.SETTINGS -> SettingsScreen(state, actions, modifier)
        }
    }
}
