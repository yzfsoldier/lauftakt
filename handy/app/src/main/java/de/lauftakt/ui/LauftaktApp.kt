package de.lauftakt.ui

import de.lauftakt.tr
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
    PEOPLE("Freunde", "Friends", R.drawable.ic_people),
    SETTINGS("Einstellungen", "Settings", R.drawable.ic_tune);

    val title get() = tr(de, en)
}

@Composable
fun LauftaktApp(state: AppState, actions: AppActions) {
    var section by rememberSaveable { mutableStateOf(Section.RUN) }
    val requests = state.server.requests
    LaunchedEffect(state.openRun) { if (state.openRun != null) section = Section.HISTORY }
    // Nach dem Abmelden gibt es den Bereich nicht mehr.
    LaunchedEffect(requests == null) { if (requests == null && section == Section.PEOPLE) section = Section.RUN }
    /** Zuletzt gewählter Teil von „Freunde“. */
    var friends by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.openFriends) {
        if (state.openFriends > 0 && requests != null) {
            section = Section.PEOPLE
            friends = true
        }
    }
    LaunchedEffect(state.openStats) { if (state.openStats > 0) section = Section.STATS }
    // Bei großer Systemschrift wächst die Leiste nur wenig mit, sonst wird „Einstellungen“ abgeschnitten.
    // Mit fünf Einträgen ist für das Wort noch weniger Platz.
    val labelSize = LocalDensity.current.fontScale.let { if (requests == null) 11.sp * (minOf(it, 1.1f) / it) else 10.sp * (minOf(it, 1f) / it) }
    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Section.entries.filter { it != Section.PEOPLE || requests != null }.forEach {
                    NavigationBarItem(
                        selected = it == section,
                        onClick = { section = it },
                        icon = {
                            val waiting = if (it == Section.PEOPLE) requests ?: 0 else 0
                            BadgedBox({ if (waiting > 0) Badge { Text("$waiting") } }) {
                                Icon(painterResource(it.icon), if (waiting == 0) null else if (waiting == 1) tr("1 Anfrage", "1 request") else tr("$waiting Anfragen", "$waiting requests"))
                            }
                        },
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
            Section.HISTORY, Section.PEOPLE -> {
                val direction = LocalLayoutDirection.current
                val open = PaddingValues(
                    start = inset.calculateStartPadding(direction), end = inset.calculateEndPadding(direction),
                    bottom = inset.calculateBottomPadding(),
                )
                val upToTop = Modifier.padding(open).consumeWindowInsets(open)
                if (section == Section.HISTORY) HistoryScreen(state, actions, upToTop) else key(state.openFriends) { PeopleScreen(state, actions, friends || !state.server.feed, { friends = it }, upToTop) }
            }
            Section.STATS -> StatsScreen(state, actions, modifier)
            Section.SETTINGS -> SettingsScreen(state, actions, modifier)
        }
    }
}
