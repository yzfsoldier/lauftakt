package de.lauftakt.ui

import de.lauftakt.Lang
import de.lauftakt.tr
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.unit.coerceIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.lauftakt.R
import de.lauftakt.history.RunFilter
import de.lauftakt.history.RunRecord
import androidx.compose.ui.graphics.ImageBitmap
import de.lauftakt.history.RouteLine
import de.lauftakt.map.MapSource
import de.lauftakt.map.MapTile
import de.lauftakt.place.RunName
import de.lauftakt.rating.RunRating
import de.lauftakt.weather.Weather
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Kürzere Aufzeichnungen sind meist Tests zu Hause. */
internal const val MIN_DISTANCE_M = 200

@Composable
fun HistoryScreen(state: AppState, actions: AppActions, modifier: Modifier = Modifier) {
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    // Gilt bewusst nur, bis der Nutzer den Verlauf verlässt.
    var showShort by remember { mutableStateOf(false) }
    var filter by rememberSaveable(stateSaver = FilterSaver) { mutableStateOf(RunFilter()) }
    // Beim Öffnen und sobald eine Aufzeichnung beginnt oder endet.
    LaunchedEffect(state.run == null) { actions.loadHistory() }
    LaunchedEffect(state.openRun) {
        if (state.openRun != null) {
            selected = state.openRun
            actions.runOpened()
        }
    }
    var trash by rememberSaveable { mutableStateOf(false) }
    val record = state.history?.find { it.id == selected }
    if (record != null) {
        BackHandler { selected = null }
        var sharing by rememberSaveable(record.id) { mutableStateOf(false) }
        if (sharing) ShareDialog(record.id, record.points.count { it.latitude != null } > 1, actions) { sharing = false }
        RunDetails(
            record, state, actions, onRate = { actions.saveRating(record.id, it) }, onTile = actions::mapTile, onReport = { actions.createReport(record) }, onShoe = { actions.chooseShoe(record.id, it) }, onBack = { selected = null }, onExport = { actions.exportRun(record) }, onShare = { sharing = true }, onRename = { actions.renameRun(record.id, it) },
            onDelete = {
                selected = null
                actions.deleteRun(record.id)
            },
            modifier,
        )
    } else if (trash && state.server.trash) {
        BackHandler { trash = false }
        TrashScreen(actions, { trash = false }, modifier.statusBarsPadding())
    } else {
        val onTrash = { trash = true }.takeIf { state.server.trash }
        // Vor der Zustimmung zum Abgleich gibt es nichts zu tun.
        if (state.server.confirmed) PullToSync(state.server, actions::syncRuns, modifier.statusBarsPadding()) { status ->
            RunList(state, actions, status, showShort, { showShort = !showShort }, filter, { filter = it }, { selected = it }, onTrash, Modifier)
        } else RunList(state, actions, "", showShort, { showShort = !showShort }, filter, { filter = it }, { selected = it }, onTrash, modifier.statusBarsPadding())
    }
}

/** Herunterziehen startet den Abgleich. Danach erfährt [content], wie er steht; Abgleiche im Hintergrund bleiben unsichtbar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PullToSync(server: ServerState, onSync: () -> Unit, modifier: Modifier, content: @Composable (status: String) -> Unit) {
    var pulled by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(pulled, server.busy) {
        if (pulled && !server.busy) {
            // Auch ein sehr schneller Abgleich soll kurz zu sehen sein.
            delay(400)
            pulled = false
        }
    }
    PullToRefreshBox(
        pulled,
        {
            pulled = true
            asked = true
            onSync()
        },
        modifier.fillMaxSize(),
    ) { content(if (asked) server.status else "") }
}

@Composable
private fun RunList(
    state: AppState, actions: AppActions, /** Ergebnis des Abgleichs, leer ohne. */ status: String, showShort: Boolean, onToggleShort: () -> Unit,
    filter: RunFilter, onFilter: (RunFilter) -> Unit, onOpen: (Long) -> Unit, /** null: Es gibt gerade keinen. */ onTrash: (() -> Unit)?, modifier: Modifier,
) {
    val history = state.history
    val short = history.orEmpty().count { it.distanceM < MIN_DISTANCE_M }
    val zone = ZoneId.systemDefault()
    val all = remember(history, showShort) { history.orEmpty().filter { showShort || it.distanceM >= MIN_DISTANCE_M } }
    val years = remember(all, filter.year) { (all.map { RunFilter.year(it, zone) } + listOfNotNull(filter.year)).distinct().sortedDescending() }
    val runs = remember(all, filter, state.places, state.weather, state.ratings, state.names) {
        if (!filter.active) all
        else all.filter { filter.matches(it, state.name(it), state.weather[it.id]?.description, state.ratings[it.id]?.note, zone) }
    }
    val map = previewMap(state.settings, actions)
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(Modifier.padding(horizontal = 4.dp)) {
                Text(tr("Verlauf", "History"), style = MaterialTheme.typography.headlineSmall)
                if (all.isNotEmpty()) {
                    val count = (if (runs.size == 1) tr("1 Lauf", "1 run") else tr("${runs.size} Läufe", "${runs.size} runs")) + if (filter.active) tr(" von ${all.size}", " of ${all.size}") else ""
                    Label(tr("$count, zusammen ${formatKm(runs.sumOf { it.distanceM })} km", "$count, ${formatKm(runs.sumOf { it.distanceM })} km in total"))
                }
                if (status.isNotEmpty()) Label(status)
            }
        }
        if (all.isNotEmpty()) item(key = "filter") { HistoryFilter(filter, years, onFilter) }
        if (all.isNotEmpty() && runs.isEmpty()) item { Panel { Text(tr("Kein Lauf passt zu dieser Auswahl.", "No run matches this selection.")) } }
        if (all.isEmpty()) {
            item {
                Panel {
                    if (history == null) Label(tr("Läufe werden geladen …", "Loading runs …"))
                    else {
                        Text(tr("Noch keine Läufe", "No runs yet"), style = MaterialTheme.typography.titleMedium)
                        Label(tr("Nach deinem nächsten Lauf erscheint er hier.", "Your next run will appear here."))
                    }
                }
            }
        }
        items(runs, key = { it.id }) { RunRow(it, state.name(it), state.weather[it.id], state.ratings[it.id], state.server.likes[it.id].orEmpty().size, map) { onOpen(it.id) } }
        if (short > 0) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                ) {
                    Label(
                        (if (short == 1) tr("1 Aufzeichnung", "1 recording") else tr("$short Aufzeichnungen", "$short recordings")) +
                            tr(" unter $MIN_DISTANCE_M m", " under $MIN_DISTANCE_M m") + if (showShort) "" else tr(" ausgeblendet", " hidden"),
                        Modifier.weight(1f),
                    )
                    TextButton(onToggleShort) { Text(if (showShort) tr("Ausblenden", "Hide") else tr("Anzeigen", "Show")) }
                }
            }
        }
        if (onTrash != null && history != null) item(key = "trash") { TextButton(onTrash) { Text(tr("Papierkorb", "Trash")) } }
    }
}

@Composable
private fun RunRow(run: RunRecord, name: String, weather: Weather?, rating: RunRating?, likes: Int, map: PreviewMap, onClick: () -> Unit) =
    RunCard(name, listOfNotNull(formatDate(run.startedAtMs), rating?.feeling?.symbol, likeCount(likes)).joinToString(" · "), run.distanceM, run.durationMs, run.paceSeconds, remember(run) { RouteLine.of(run) }, map, { if (weather != null) WeatherBadge(run, weather, 28.dp) }, onClick = onClick)

/** Zeile für einen eigenen oder fremden Lauf. */
@Composable
internal fun RunCard(name: String, info: String, distanceM: Int, durationMs: Long, paceSeconds: Int, /** Leer ohne Strecke. */ route: List<Pair<Double, Double>>, map: PreviewMap, badge: @Composable () -> Unit = {}, header: (@Composable () -> Unit)? = null, footer: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Surface(
        Modifier.fillMaxWidth().clip(shape).clickable(onClick = onClick), shape,
        MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            header?.invoke()
            if (route.isNotEmpty()) RoutePreview(route, map, Modifier.fillMaxWidth().height(150.dp))
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(name, style = MaterialTheme.typography.titleMedium)
                        Label(info)
                    }
                    badge()
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom,
                ) {
                    Text("${formatKm(distanceM)} km", style = numberStyle(28))
                    Label("${formatDuration(durationMs)}   ${formatPace(paceSeconds)} min/km")
                }
                footer?.invoke()
            }
        }
    }
}

/** Laufseite. [readOnly] zeigt den Lauf eines anderen Kontos: nur ansehen, ohne alles Persönliche. */
@Composable
internal fun RunDetails(
    run: RunRecord, state: AppState, actions: AppActions, onRate: (RunRating) -> Unit, onTile: suspend (MapSource, MapTile) -> ImageBitmap?, onReport: () -> Unit, onShoe: (String?) -> Unit, onBack: () -> Unit, onExport: () -> Unit, onShare: () -> Unit, onRename: (String) -> Unit,
    onDelete: () -> Unit, modifier: Modifier, readOnly: Boolean = false, /** Steht über den Werten. */ top: @Composable () -> Unit = { LikedBy(state.server.likes[run.id].orEmpty()) },
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    if (confirming) DeleteDialog(run, state.server.twoWay, onDelete) { confirming = false }
    val name = remember(run, state.places, state.names) { state.name(run) }
    var renaming by rememberSaveable(run.id) { mutableStateOf(false) }
    val renamePanel = @Composable { if (renaming) RenamePanel(name, automaticName(run, state.places), onRename) { renaming = false } }
    val located = run.points.count { it.latitude != null } > 1
    val wind = state.weather[run.id]?.windDirection
    if (!located || !state.settings.map) {
        Column(
            modifier.statusBarsPadding().fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), if (readOnly) tr("Zurück", "Back") else tr("Zurück zum Verlauf", "Back to the history")) }
                RunTitle(name, run, state.weather[run.id], Modifier.weight(1f))
                if (!readOnly) RunMenu(onExport, onShare.takeIf { state.server.sharing }, { renaming = true }) { confirming = true }
            }
            renamePanel()
            RunContent(run, state, actions, onRate, onReport, onShoe, readOnly, top)
        }
        return
    }
    val darkApp = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val darkMap = darkApp && state.settings.darkMap
    val source = MapSource.of(state.settings.carto, darkMap)
    var incomplete by remember(run.id) { mutableStateOf(false) }
    // Beim Drehen des Handys nicht noch einmal abspielen.
    var played by rememberSaveable(run.id) { mutableStateOf(false) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val bar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + BAR_HEIGHT
        val free = (maxHeight * 0.55f).coerceIn(minOf(260.dp, maxHeight), 520.dp)
        // Farben der Strecke und Beschriftung richten sich nach der Karte, nicht nach der App.
        LauftaktTheme(darkMap) {
            RouteMap(
                run.points, wind, source, onTile, Modifier.fillMaxWidth().height(free + SHEET_CORNER),
                top = bar, bottom = SHEET_CORNER, onIncomplete = { incomplete = it },
                animate = !played, onPlayed = { played = true },
            )
        }
        val scroll = rememberScrollState()
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(scroll)) {
            // Durch diese Lücke ist die Karte zu sehen, bis das Blatt darüber gescrollt ist.
            Box(Modifier.fillMaxWidth().height(free)) {
                LauftaktTheme(darkMap) { MapAttribution(source, Modifier.align(Alignment.BottomEnd)) }
            }
            Surface(
                Modifier.fillMaxWidth().heightIn(min = this@BoxWithConstraints.maxHeight - bar),
                RoundedCornerShape(topStart = SHEET_CORNER, topEnd = SHEET_CORNER), MaterialTheme.colorScheme.background,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    RunTitle(name, run, state.weather[run.id], Modifier.padding(horizontal = 4.dp).padding(top = 4.dp))
                    renamePanel()
                    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RouteLegend(run.points, darkMap)
                        Label(tr("Ring: Start, Punkt: Ziel.", "Ring: start, dot: finish.") + if (wind != null) tr(" Pfeil: Windrichtung.", " Arrow: wind direction.") else "")
                        if (incomplete) Label(tr("Die Karte ist unvollständig. Öffne den Lauf mit Internetverbindung noch einmal.", "The map is incomplete. Open the run once more while online."))
                    }
                    RunContent(run, state, actions, onRate, onReport, onShoe, readOnly, top)
                }
            }
        }
        // Sobald das Blatt die Leiste erreicht, braucht sie einen eigenen Hintergrund und den Namen.
        val edge = with(LocalDensity.current) { (free - bar).toPx() }
        val covered by remember(edge) { derivedStateOf { scroll.value >= edge } }
        StatusBarIcons(dark = if (covered) !darkApp else !darkMap, normal = !darkApp)
        Row(
            Modifier.fillMaxWidth()
                .then(if (covered) Modifier.background(MaterialTheme.colorScheme.background) else Modifier)
                .statusBarsPadding().height(BAR_HEIGHT).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            val plate = if (covered) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.9f)
            Surface(shape = CircleShape, color = plate) {
                IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), if (readOnly) tr("Zurück", "Back") else tr("Zurück zum Verlauf", "Back to the history")) }
            }
            Text(
                if (covered) name else "", Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!readOnly) Surface(shape = CircleShape, color = plate) { RunMenu(onExport, onShare.takeIf { state.server.sharing }, { renaming = true }) { confirming = true } }
        }
    }
}

@Composable
private fun RunTitle(name: String, run: RunRecord, weather: Weather?, modifier: Modifier) {
    Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleLarge)
            Label(formatDate(run.startedAtMs))
        }
        if (weather != null) WeatherBadge(run, weather, 36.dp)
    }
}

/** Uhrzeit und Akku des Handys liegen über der Karte und müssen dort lesbar bleiben. [normal] gilt danach wieder. */
@Composable
private fun StatusBarIcons(dark: Boolean, normal: Boolean) {
    val view = LocalView.current
    val window = (view.context as? Activity)?.window ?: return
    DisposableEffect(window, dark, normal) {
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = dark
        onDispose { controller.isAppearanceLightStatusBars = normal }
    }
}

private val BAR_HEIGHT = 64.dp
private val SHEET_CORNER = 24.dp

/** Alles zu einem Lauf unterhalb von Datum und Karte. */
@Composable
private fun RunContent(run: RunRecord, state: AppState, actions: AppActions, onRate: (RunRating) -> Unit, onReport: () -> Unit, onShoe: (String?) -> Unit, readOnly: Boolean, top: @Composable () -> Unit) {
    top()
    if (!readOnly) NewRecordsPanel(run, state.history)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Metric(tr("Distanz", "Distance"), formatKm(run.distanceM), "km", Modifier.weight(1f))
        Metric(tr("Laufzeit", "Time"), formatDuration(run.durationMs), "", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Metric(tr("Tempo", "Pace"), formatPace(run.paceSeconds), "min/km", Modifier.weight(1f))
        Metric(tr("Schritte", "Steps"), run.cadence?.toString() ?: "–", "/min", Modifier.weight(1f))
    }
    if (run.heartRate != null || run.ascentM != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Metric(tr("Puls im Schnitt", "Average heart rate"), run.heartRate?.toString() ?: "–", "/min", Modifier.weight(1f))
            Metric(tr("Anstieg", "Ascent"), run.ascentM?.toString() ?: "–", "m", Modifier.weight(1f))
        }
    }
    if (!readOnly) RatingPanel(state.ratings[run.id], onRate)
    PhotoPanel(run.id, state.photos[run.id].orEmpty(), state.captions, actions, readOnly)
    if (!readOnly) {
        ReportPanel(run.id, state, onReport)
        RunShoePanel(run.id, state.shoes, onShoe)
    }
    Panel {
        Text(tr("Tempoverlauf", "Pace over distance"), style = MaterialTheme.typography.titleMedium)
        PaceChart(run.points, run.paceSeconds.toFloat())
    }
    if (run.heartRate != null) {
        Panel {
            Text(tr("Pulsverlauf", "Heart rate over distance"), style = MaterialTheme.typography.titleMedium)
            HeartRateChart(run.points, run.heartRate?.toFloat())
        }
    }
    RunningForm(run)
    if (run.points.any { it.altitudeM != null }) {
        Panel {
            Text(tr("Höhenprofil", "Elevation"), style = MaterialTheme.typography.titleMedium)
            AltitudeChart(run.points)
        }
    }
    if (!state.settings.map && run.points.count { it.latitude != null } > 1) {
        Panel {
            Text(tr("Strecke", "Route"), style = MaterialTheme.typography.titleMedium)
            RouteOutline(run.points, state.weather[run.id]?.windDirection)
        }
    }
    WeatherPanel(run, state)
    val more = listOfNotNull(
        run.maxHeartRate?.let { tr("Höchster Puls", "Highest heart rate") to "$it/min" },
        run.descentM?.let { tr("Abstieg", "Descent") to "$it m" },
        run.calories?.let { tr("Kalorien", "Calories") to "$it kcal" },
        run.powerW?.let { tr("Leistung im Schnitt", "Average power") to "$it W" },
        run.trainingEffect?.let { "Training Effect (1–5)" to Lang.number("%.1f", it) },
    )
    if (more.isNotEmpty()) {
        Panel {
            Text(tr("Weitere Werte", "More values"), style = MaterialTheme.typography.titleMedium)
            more.forEach { (name, value) -> ValueRow(name, value) }
        }
    }
    val onTarget = run.onTarget
    val tooFast = run.tooFast
    val target = run.targetPaceSeconds
    if (onTarget != null && tooFast != null && target != null) {
        val fast = (tooFast * 100).roundToInt()
        val good = (onTarget * 100).roundToInt()
        Panel {
            Text(tr("Zieltempo ${formatPace(target)} min/km", "Target pace ${formatPace(target)} min/km"), style = MaterialTheme.typography.titleMedium)
            ValueRow(tr("Tempo passt (±3 %)", "On pace (±3 %)"), "$good %")
            ValueRow(tr("Zu schnell", "Too fast"), "$fast %")
            ValueRow(tr("Zu langsam", "Too slow"), "${(100 - good - fast).coerceAtLeast(0)} %")
        }
    }
    if (run.splits.isNotEmpty()) {
        Panel {
            Text(tr("Kilometer", "Kilometres"), style = MaterialTheme.typography.titleMedium)
            run.splits.forEach { ValueRow(it.label, "${formatPace(it.paceSeconds)} min/km") }
        }
    }
}

@Composable
private fun RunMenu(onExport: () -> Unit, /** null: Teilen geht gerade nicht. */ onShare: (() -> Unit)?, onRename: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), tr("Weitere Optionen", "More options")) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(tr("Umbenennen", "Rename")) }, onClick = { open = false; onRename() })
            if (onShare != null) DropdownMenuItem({ Text(tr("Link teilen", "Share link")) }, onClick = { open = false; onShare() })
            DropdownMenuItem({ Text(tr("Als CSV exportieren", "Export as CSV")) }, onClick = { open = false; onExport() })
            DropdownMenuItem(
                { Text(tr("Lauf löschen", "Delete run"), color = MaterialTheme.colorScheme.error) },
                onClick = { open = false; onDelete() },
            )
        }
    }
}

private fun automaticName(run: RunRecord, places: Map<String, String>) = RunName.of(run, places, ZoneId.systemDefault())

internal fun AppState.name(run: RunRecord) = names[run.id] ?: automaticName(run, places)

@Composable
private fun RenamePanel(name: String, automatic: String, onRename: (String) -> Unit, onClose: () -> Unit) {
    // Markiert, damit sich der bisherige Name gleich überschreiben lässt.
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
    val focus = remember { FocusRequester() }
    // Rückt das Feld auch ins Bild, wenn die Seite weiter unten steht.
    LaunchedEffect(Unit) { focus.requestFocus() }
    Panel {
        OutlinedTextField(
            field, { if (it.text.length <= RunName.MAX) field = it }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(tr("Name des Laufs", "Name of the run")) }, singleLine = true,
            supportingText = { Text(tr("Leer lassen für „$automatic“", "Leave empty for “$automatic”")) },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({
                // Der automatische Name soll sich weiter nach Ort und Sprache richten.
                val text = field.text.trim()
                if (text != name) onRename(if (text == automatic) "" else text)
                onClose()
            }) { Text(tr("Speichern", "Save")) }
            TextButton(onClose) { Text(tr("Abbrechen", "Cancel")) }
        }
    }
}

@Composable
private fun DeleteDialog(run: RunRecord, onServer: Boolean, onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Lauf löschen?", "Delete run?")) },
        text = {
            Text(
                tr("Der Lauf vom ${formatDate(run.startedAtMs)} mit ${formatKm(run.distanceM)} km wird ", "The run of ${formatDate(run.startedAtMs)} with ${formatKm(run.distanceM)} km will be ") +
                    (if (onServer) tr("in der App gelöscht. Auf dem Server liegt er noch 30 Tage im Papierkorb.", "deleted from the app. It stays in the trash on the server for 30 days.")
                    else tr("endgültig aus der App gelöscht. Bereits exportierte Dateien bleiben erhalten.", "permanently deleted from the app. Files you have already exported are kept.")),
            )
        },
        confirmButton = {
            TextButton(onDelete) { Text(tr("Löschen", "Delete"), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onDismiss) { Text(tr("Abbrechen", "Cancel")) } },
    )
}

fun formatKm(meters: Int): String = Lang.number("%.2f", meters / 1000.0)

internal fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}

private val dateFormat get() = Lang.date("d. MMM yyyy, HH:mm", "d MMM yyyy, HH:mm")

internal fun formatDate(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(dateFormat)
