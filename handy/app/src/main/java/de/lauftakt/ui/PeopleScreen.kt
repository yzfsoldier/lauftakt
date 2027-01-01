package de.lauftakt.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import de.lauftakt.R
import de.lauftakt.history.RunRecord
import de.lauftakt.photo.Photo
import de.lauftakt.social.Likes
import de.lauftakt.sync.FollowChange
import de.lauftakt.sync.People
import de.lauftakt.sync.Person
import de.lauftakt.sync.PersonRuns
import de.lauftakt.tr
import de.lauftakt.weather.Weather
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Antwort des Servers; ohne [value] steht in [error] der Grund. */
class Answer<T : Any>(val value: T?, val error: String = "")

/** Lauf eines anderen Kontos. Er bleibt nicht auf dem Handy. */
class SeenRun(val run: RunRecord, val name: String, val weather: Weather?, val photos: List<Photo>, val captions: Map<Photo, String>, /** null bei Servern vor 0.28. */ val likes: Likes? = null)

/** Dasselbe wie im Web unter „Freunde“: der Feed, und mit [friends] finden, folgen und Anfragen beantworten. */
@Composable
internal fun PeopleScreen(state: AppState, actions: AppActions, friends: Boolean, onFriends: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    var person by rememberSaveable { mutableStateOf<Long?>(null) }
    var run by rememberSaveable { mutableStateOf<Long?>(null) }
    /** Der Lauf wurde im Feed geöffnet, dorthin geht es auch zurück. */
    var direct by rememberSaveable { mutableStateOf(false) }
    val pictures = remember { PersonPictures(actions) }
    val feed = remember { FeedContent(actions) }
    val header = @Composable { if (state.server.feed) FriendsTabs(friends, state.server.requests ?: 0, onFriends) }
    val owner = person
    val open = run
    when {
        owner == null && friends -> PeopleList(actions, pictures, header, { person = it }, modifier.statusBarsPadding())
        owner == null -> FeedList(feed, state, actions, pictures, header, { person = it }, { who, what -> person = who; run = what; direct = true }, modifier.statusBarsPadding())
        open == null -> {
            BackHandler { person = null }
            PersonScreen(owner, state.settings, actions, pictures, feed::liked, { person = null }, { run = it }, modifier.statusBarsPadding())
        }
        else -> {
            val back = {
                run = null
                if (direct) person = null
                direct = false
            }
            BackHandler(onBack = back)
            SeenRunScreen(owner, open, state, actions, feed::liked, back, modifier)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FriendsTabs(friends: Boolean, requests: Int, onChange: (Boolean) -> Unit) = SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
    SegmentedButton(!friends, { onChange(false) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Feed") }
    SegmentedButton(friends, { onChange(true) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(tr("Freunde", "Friends") + if (requests > 0) " ($requests)" else "") }
}

@Composable
private fun PeopleList(actions: AppActions, pictures: PersonPictures, header: @Composable () -> Unit, onOpen: (Long) -> Unit, modifier: Modifier) {
    var people by remember { mutableStateOf<People?>(null) }
    var text by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<Person>?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    /** Steigt nach jeder Änderung, damit auch die Treffer neu geladen werden. */
    var round by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    suspend fun load() = actions.people().let { answer ->
        answer.value?.let { people = it }
        error = answer.error
    }
    LaunchedEffect(Unit) { load() }
    LaunchedEffect(text, round) {
        if (text.trim().length < 2) {
            hits = null
            return@LaunchedEffect
        }
        // Nicht bei jedem Buchstaben fragen.
        delay(300)
        val answer = actions.findPeople(text.trim())
        hits = answer.value
        if (answer.error.isNotEmpty()) error = answer.error
    }

    fun change(person: Person, change: FollowChange) {
        busy = true
        scope.launch {
            val problem = actions.changeFollow(person.id, change)
            load()
            if (problem.isNotEmpty()) error = problem
            round++
            busy = false
        }
    }
    val following = @Composable { it: Person -> FollowButton(it, !busy) { change -> change(it, change) } }

    LazyColumn(modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { header() }
        item { Text(tr("Freunde", "Friends"), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.headlineSmall) }
        if (error.isNotEmpty()) item {
            Panel {
                Text(error, color = MaterialTheme.colorScheme.error)
                FilledTonalButton({ scope.launch { load() } }, enabled = !busy) { Text(tr("Erneut versuchen", "Try again")) }
            }
        }
        val found = people
        if (found != null && found.requests.isNotEmpty()) item(key = "requests") {
            PersonPanel(tr("Möchten dir folgen", "Want to follow you"), found.requests, "", pictures, onOpen) {
                Button({ change(it, FollowChange.ACCEPT) }, enabled = !busy) { Text(tr("Annehmen", "Accept")) }
                TextButton({ change(it, FollowChange.REMOVE) }, enabled = !busy) { Text(tr("Ablehnen", "Decline")) }
            }
        }
        item(key = "search") {
            Panel {
                Text(tr("Freunde finden", "Find friends"), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth(), label = { Text(tr("Vorname oder Benutzername", "First name or username")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                )
                hits?.let { PersonRows(it, tr("Niemanden gefunden.", "Nobody found."), pictures, onOpen, following) }
            }
        }
        if (found == null) {
            if (error.isEmpty()) item { Panel { Label(tr("Frage den Server …", "Asking the server …")) } }
        } else {
            item(key = "following") { PersonPanel(tr("Du folgst", "You follow"), found.following, tr("Noch niemandem.", "Nobody yet."), pictures, onOpen, following) }
            item(key = "followers") {
                PersonPanel(tr("Deine Follower", "Your followers"), found.followers, tr("Noch keine.", "None yet."), pictures, onOpen) {
                    TextButton({ change(it, FollowChange.REMOVE) }, enabled = !busy) { Text(tr("Entfernen", "Remove")) }
                }
            }
            item { Label(tr("Wer deine Läufe sehen darf, stellst du unter „Einstellungen“ im Profil ein.", "You choose who can see your runs in your profile under “Settings”."), Modifier.padding(horizontal = 4.dp)) }
        }
    }
}

@Composable
private fun PersonPanel(title: String, people: List<Person>, empty: String, pictures: PersonPictures, onOpen: (Long) -> Unit, buttons: @Composable (Person) -> Unit) = Panel {
    Text(title, style = MaterialTheme.typography.titleMedium)
    PersonRows(people, empty, pictures, onOpen, buttons)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonRows(people: List<Person>, empty: String, pictures: PersonPictures, onOpen: (Long) -> Unit, buttons: @Composable (Person) -> Unit) {
    if (people.isEmpty()) Label(empty)
    for (person in people) Column {
        Row(Modifier.fillMaxWidth().clickable { onOpen(person.id) }.padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            PersonAvatar(person, pictures)
            Column {
                Text(person.name, style = MaterialTheme.typography.bodyLarge)
                Label("@${person.username}")
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons(person) }
    }
}

/** Profilbilder, solange der Bereich offen ist. Sie bleiben nicht auf dem Handy liegen. */
internal class PersonPictures(private val actions: AppActions) {
    private val loaded = mutableMapOf<Pair<Long, Long>, ImageBitmap>()
    suspend fun load(person: Person): ImageBitmap? = (person.id to person.picture).let { key -> loaded[key] ?: actions.personPicture(person.id)?.also { loaded[key] = it } }
}

/** Der Server nennt ein Bild nur, wenn ich es sehen darf. */
@Composable
internal fun PersonAvatar(person: Person, pictures: PersonPictures) = key(person.id) {
    Avatar(person.name, person.picture, tr("Profilbild von ${person.name}", "Profile picture of ${person.name}"), 48.dp) { pictures.load(person) }
}

/** Folgen, anfragen oder beides beenden. */
@Composable
private fun FollowButton(person: Person, enabled: Boolean, onChange: (FollowChange) -> Unit) =
    if (person.following || person.requested) FilledTonalButton({ onChange(FollowChange.UNFOLLOW) }, enabled = enabled) { Text(if (person.following) tr("Nicht mehr folgen", "Unfollow") else tr("Anfrage zurückziehen", "Withdraw request")) }
    else Button({ onChange(FollowChange.FOLLOW) }, enabled = enabled) { Text(if (person.open) tr("Folgen", "Follow") else tr("Folgen anfragen", "Request to follow")) }

@Composable
private fun PersonScreen(id: Long, settings: SettingsState, actions: AppActions, pictures: PersonPictures, onLiked: (Long, Long, Likes) -> Unit, onBack: () -> Unit, onRun: (Long) -> Unit, modifier: Modifier) {
    var found by remember { mutableStateOf<PersonRuns?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        busy = true
        val answer = actions.person(id)
        answer.value?.let { found = it }
        error = answer.error
        busy = false
    }
    LaunchedEffect(id) { load() }
    val map = previewMap(settings, actions)

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val person = found?.person
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), tr("Zurück zu den Freunden", "Back to friends")) }
                if (person != null) PersonAvatar(person, pictures)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(person?.name.orEmpty(), style = MaterialTheme.typography.headlineSmall)
                    if (person != null) Label("@${person.username}" + if (person.followsMe) tr(" · folgt dir", " · follows you") else "")
                }
            }
        }
        if (error.isNotEmpty()) item {
            Panel {
                Text(error, color = MaterialTheme.colorScheme.error)
                FilledTonalButton({ scope.launch { load() } }, enabled = !busy) { Text(tr("Erneut versuchen", "Try again")) }
            }
        }
        if (person == null) {
            if (busy) item { Panel { Label(tr("Frage den Server …", "Asking the server …")) } }
            return@LazyColumn
        }
        if (person.bio.isNotEmpty()) item { Text(person.bio, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyLarge) }
        item {
            FollowButton(person, !busy) { change ->
                busy = true
                scope.launch {
                    val problem = actions.changeFollow(id, change)
                    // Mit dem Folgen ändert sich auch, was zu sehen ist.
                    load()
                    if (problem.isNotEmpty()) error = problem
                }
            }
        }
        val runs = found?.runs
        if (runs.isNullOrEmpty()) item {
            Panel {
                Text(
                    when {
                        runs != null -> tr("Hier gibt es noch keine Läufe.", "There are no runs here yet.")
                        person.requested -> tr("Deine Anfrage ist noch offen.", "Your request is still pending.")
                        person.following -> tr("Diese Läufe sind privat.", "These runs are private.")
                        else -> tr("Diese Läufe sind für dich nicht freigegeben.", "These runs are not visible to you.")
                    },
                )
            }
        }
        items(runs.orEmpty(), key = { it.id }) { row ->
            SeenRunCard(row, map, { on -> actions.like(id, row.id, on).also { answer -> answer.value?.let { onLiked(id, row.id, it) } } }) { onRun(row.id) }
        }
    }
}

@Composable
private fun SeenRunScreen(person: Long, id: Long, state: AppState, actions: AppActions, onLiked: (Long, Long, Likes) -> Unit, onBack: () -> Unit, modifier: Modifier) {
    var seen by remember { mutableStateOf<SeenRun?>(null) }
    var error by remember { mutableStateOf("") }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(person, id, round) {
        error = ""
        val answer = actions.seenRun(person, id)
        seen = answer.value
        error = answer.error
    }
    val found = seen
    if (found == null) {
        Column(modifier.statusBarsPadding().padding(16.dp), Arrangement.spacedBy(12.dp)) {
            IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), tr("Zurück", "Back")) }
            Panel {
                if (error.isEmpty()) Label(tr("Lauf wird geladen …", "Loading run …"))
                else {
                    Text(error, color = MaterialTheme.colorScheme.error)
                    FilledTonalButton({ round++ }) { Text(tr("Erneut versuchen", "Try again")) }
                }
            }
        }
        return
    }
    // Dieselbe Laufseite wie bei eigenen Läufen, aber nur mit den Angaben zu diesem. Derselbe Startzeitpunkt darf nichts Eigenes zeigen.
    val shown = remember(state.settings, state.server, found) {
        AppState(
            settings = state.settings, server = state.server, names = mapOf(found.run.id to found.name), weather = listOfNotNull(found.weather?.let { found.run.id to it }).toMap(),
            photos = mapOf(found.run.id to found.photos), captions = found.captions,
        )
    }
    val theirs = remember(actions, person) {
        object : AppActions by actions {
            override suspend fun photo(photo: Photo, side: Int): ImageBitmap? = actions.seenPhoto(person, photo, side)
        }
    }
    RunDetails(found.run, shown, theirs, {}, actions::mapTile, {}, {}, onBack, {}, {}, {}, {}, modifier, readOnly = true) {
        found.likes?.let { likes -> LikeButton(likes) { on -> actions.like(person, id, on).also { answer -> answer.value?.let { onLiked(person, id, it) } } } }
    }
}
