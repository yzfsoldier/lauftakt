package de.lauftakt.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.lauftakt.history.RouteLine
import de.lauftakt.social.Likes
import de.lauftakt.sync.FeedEntry
import de.lauftakt.sync.SeenRow
import de.lauftakt.tr
import kotlinx.coroutines.launch

/** Was der Feed geladen hat. Bleibt, solange der Bereich offen ist, damit man nach einem Lauf an derselben Stelle weiterliest. */
internal class FeedContent(private val actions: AppActions) {
    val scroll = LazyListState()
    var entries by mutableStateOf<List<FeedEntry>?>(null)
        private set
    var next by mutableStateOf<Long?>(null)
        private set
    var error by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set

    suspend fun load(before: Long? = null) {
        busy = true
        val answer = actions.feed(before)
        answer.value?.let {
            entries = if (before == null) it.entries else entries.orEmpty() + it.entries
            next = it.next
        }
        error = answer.error
        busy = false
    }

    /** Auch nach einem Like auf der Seite des Laufs soll hier der neue Stand stehen. */
    fun liked(person: Long, run: Long, likes: Likes) {
        entries = entries?.map { if (it.person?.id == person && it.run.id == run) it.copy(run = it.run.copy(likes = likes.count, liked = likes.mine)) else it }
    }
}

/** Eigene Läufe und die der Freunde, neueste zuerst. Herunterziehen lädt neu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedList(feed: FeedContent, state: AppState, actions: AppActions, pictures: PersonPictures, header: @Composable () -> Unit, onPerson: (Long) -> Unit, onRun: (person: Long, run: Long) -> Unit, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val map = previewMap(state.settings, actions)
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(feed) { if (feed.entries == null) feed.load() }
    val reload: () -> Unit = {
        pulled = true
        scope.launch {
            feed.load()
            pulled = false
        }
    }
    PullToRefreshBox(pulled, reload, modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), feed.scroll, PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "header") { header() }
            val entries = feed.entries
            if (entries == null && feed.error.isEmpty()) item { Panel { Label(tr("Läufe werden geladen …", "Loading runs …")) } }
            if (entries?.isEmpty() == true) item { Panel { Text(tr("Hier erscheinen deine Läufe und die deiner Freunde, sobald es welche gibt.", "Your runs and those of your friends appear here as soon as there are any.")) } }
            items(entries.orEmpty(), key = { "${it.person?.id} ${it.run.id}" }) { (person, run) ->
                SeenRunCard(run, map, person?.let { { on -> actions.like(it.id, run.id, on).also { answer -> answer.value?.let { likes -> feed.liked(it.id, run.id, likes) } } } }, {
                    Row(
                        Modifier.fillMaxWidth().then(if (person != null) Modifier.clickable { onPerson(person.id) } else Modifier).padding(horizontal = 20.dp, vertical = 12.dp),
                        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                    ) {
                        val profile = state.server.profile
                        if (person != null) PersonAvatar(person, pictures)
                        else if (profile != null) Avatar(profile, actions, 48.dp)
                        Text(person?.name ?: tr("Du", "You"), style = MaterialTheme.typography.titleMedium)
                    }
                }) { if (person != null) onRun(person.id, run.id) else actions.openRun(run.id) }
            }
            if (feed.error.isNotEmpty()) item {
                Panel {
                    Text(feed.error, color = MaterialTheme.colorScheme.error)
                    if (feed.next == null) FilledTonalButton({ scope.launch { feed.load() } }, enabled = !feed.busy) { Text(tr("Erneut versuchen", "Try again")) }
                }
            }
            feed.next?.let { before -> item(key = "more") { FilledTonalButton({ scope.launch { feed.load(before) } }, enabled = !feed.busy) { Text(tr("Ältere Läufe", "Older runs")) } } }
        }
    }
}

/** Lauf aus einer Liste des Servers. Ohne [onLike] steht nur die Anzahl der Likes da, etwa bei eigenen Läufen. */
@Composable
internal fun SeenRunCard(run: SeenRow, map: PreviewMap, onLike: (suspend (Boolean) -> Answer<Likes>)?, header: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val mine = run.liked.takeIf { onLike != null }
    RunCard(
        run.name, listOfNotNull(formatDate(run.id), if (mine == null) likeCount(run.likes) else null).joinToString(" · "), run.distanceM, run.durationMs, run.paceSeconds,
        remember(run.route) { RouteLine.decode(run.route) }, map, header = header,
        footer = if (mine != null && onLike != null) ({ LikeButton(Likes(run.likes, mine), onLike) }) else null, onClick = onClick,
    )
}
