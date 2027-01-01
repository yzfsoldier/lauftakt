package de.lauftakt.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.lauftakt.R
import de.lauftakt.social.Bio
import de.lauftakt.sync.RemoteProfile
import de.lauftakt.sync.Training
import de.lauftakt.tr
import kotlinx.coroutines.launch

private val RemoteProfile.shown get() = firstName.ifEmpty { name }

/** Profil in den Einstellungen, öffnet die Profilseite. Ohne [profile] gibt es dort nur Training und Schuhe. */
@Composable
internal fun ProfilePanel(profile: RemoteProfile?, actions: AppActions, onOpen: () -> Unit) = Panel {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (profile != null) {
            Avatar(profile, actions, 56.dp)
            Text(profile.shown, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        } else Column(Modifier.weight(1f)) {
            Text(tr("Profil", "Profile"), style = MaterialTheme.typography.titleMedium)
            Label(tr("Training und Schuhe", "Training and shoes"))
        }
        FilledTonalButton(onOpen) { Text(tr("Öffnen", "Open")) }
    }
}

/** Dasselbe wie im Web unter „Profil“: Bild, Name, Bio, Privatsphäre, Benachrichtigungen, Training, Schuhe und Zeitzone. Nur das Zieltempo steht in der App bei „Lauf“. */
@Composable
internal fun ProfileScreen(state: AppState, actions: AppActions, onBack: () -> Unit, modifier: Modifier = Modifier) =
    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), tr("Zurück zu den Einstellungen", "Back to the settings")) }
            Text(tr("Profil", "Profile"), style = MaterialTheme.typography.headlineSmall)
        }
        // Beim Öffnen der App liegt der letzte Abgleich oft erst Minuten zurück. Was der Server inzwischen Neues kann, soll hier trotzdem stehen.
        LaunchedEffect(Unit) { if (state.server.confirmed) actions.syncRuns() }
        val profile = state.server.profile
        if (profile != null) Identity(profile, actions)
        profile?.bio?.let { BioPanel(it, actions) }
        profile?.privacy?.let { PrivacySettings(it, actions) }
        state.server.notices?.let { NoticeSettings(it, state.settings.silenced, actions) }
        TrainingSettings(state.settings, actions)
        ShoeSettings(state, actions)
        if (profile != null && profile.timezone.isNotEmpty()) TimezoneSettings(profile.timezone, actions)
        if (profile == null) Label(
            tr("Profilbild, Name und Privatsphäre kommen dazu, wenn die App mit deinem eigenen Server verbunden ist.", "A profile picture, your name and privacy are added once the app is connected to your own server."),
            Modifier.padding(horizontal = 4.dp),
        )
    }

/** Bild und Name. Beides liegt auf dem Server. */
@Composable
private fun Identity(profile: RemoteProfile, actions: AppActions) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var pictureError by remember { mutableStateOf("") }
    var nameError by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    // Ändert sich der Name woanders, gilt der neue.
    var first by rememberSaveable(profile.firstName) { mutableStateOf(profile.firstName) }
    var last by rememberSaveable(profile.lastName) { mutableStateOf(profile.lastName) }
    val same = first.trim() == profile.firstName && last.trim() == profile.lastName

    fun run(show: (String) -> Unit, action: suspend () -> String) {
        busy = true
        show("")
        scope.launch {
            val error = action()
            show(error)
            busy = false
        }
    }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) run({ pictureError = it }) { actions.savePicture(uri) } }

    Panel {
        Text(tr("Profilbild", "Profile picture"), style = MaterialTheme.typography.titleMedium)
        Avatar(profile, actions, 120.dp, Modifier.align(Alignment.CenterHorizontally))
        Label(
            tr("Wird quadratisch aus der Mitte zugeschnitten. ", "Is cropped to a square from the centre. ") +
                if (profile.privacy?.picture == null) tr("Nur du siehst es.", "Only you can see it.") else tr("Wer es sehen kann, stellst du unter „Privatsphäre“ ein.", "You choose who can see it under “Privacy”."),
        )
        if (pictureError.isNotEmpty()) Text(pictureError, color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }, enabled = !busy) {
                Text(if (profile.picture == 0L) tr("Bild auswählen", "Choose picture") else tr("Bild ändern", "Change picture"))
            }
            if (profile.picture != 0L) TextButton({ run({ pictureError = it }, actions::removePicture) }, enabled = !busy) { Text(tr("Entfernen", "Remove")) }
        }
    }
    Panel {
        Text(tr("Dein Name", "Your name"), style = MaterialTheme.typography.titleMedium)
        Label(tr("Im Web und in der App steht dein Vorname. Ohne ihn erscheint der Benutzername „${profile.name}“, mit dem du dich weiterhin anmeldest.", "Your first name is shown on the web and in the app. Without it, your username “${profile.name}” appears, which you still use to sign in."))
        NameField(first, tr("Vorname (freiwillig)", "First name (optional)")) { first = it; saved = false }
        NameField(last, tr("Nachname (freiwillig)", "Last name (optional)")) { last = it; saved = false }
        if (nameError.isNotEmpty()) Text(nameError, color = MaterialTheme.colorScheme.error)
        if (saved && same) Label(tr("Der Name ist gespeichert.", "The name has been saved."))
        Button({ run({ nameError = it }) { actions.saveName(first, last).also { saved = it.isEmpty() } } }, enabled = !busy && !same) { Text(tr("Namen speichern", "Save name")) }
    }
}

/** Ein paar Worte für alle, die sie lesen dürfen. */
@Composable
private fun BioPanel(bio: String, actions: AppActions) = Panel {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    // Ändert sie sich woanders, gilt die neue.
    var text by rememberSaveable(bio) { mutableStateOf(bio) }
    val same = text.trim() == bio
    Text("Bio", style = MaterialTheme.typography.titleMedium)
    Label(tr("Ein paar Worte über dich. Wer sie lesen kann, stellst du unter „Privatsphäre“ ein.", "A few words about you. You choose who can read them under “Privacy”."))
    OutlinedTextField(
        text, { if (it.length <= Bio.MAX) { text = it; saved = false } }, Modifier.fillMaxWidth(), label = { Text(tr("Über dich", "About you")) }, minLines = 3,
        supportingText = { Text("${text.length} / ${Bio.MAX}") }, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    )
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
    if (saved && same) Label(tr("Die Bio ist gespeichert.", "The bio has been saved."))
    Button({
        busy = true
        error = ""
        scope.launch {
            error = actions.saveBio(text)
            saved = error.isEmpty()
            busy = false
        }
    }, enabled = !busy && !same) { Text(tr("Bio speichern", "Save bio")) }
}

/** Persönliche Werte für Takt und KI-Berichte, auch ohne Server. */
@Composable
private fun TrainingSettings(settings: SettingsState, actions: AppActions) {
    var goal by rememberSaveable(settings.goal) { mutableStateOf(settings.goal) }
    Panel {
        Text(tr("Training", "Training"), style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            goal, { goal = it.take(Training.MAX_GOAL) }, Modifier.fillMaxWidth(),
            label = { Text(tr("Dein Ziel", "Your goal")) }, minLines = 2,
            supportingText = { Text(tr("In eigenen Worten. Danach richten sich die Vorschläge im KI-Bericht.", "In your own words. The suggestions in the AI report follow it.")) },
        )
        FilledTonalButton({ actions.saveGoal(goal.trim()) }, enabled = goal.trim() != settings.goal) { Text(tr("Übernehmen", "Apply")) }
        Text(tr("Gewohnte Schrittfrequenz", "Usual cadence"), style = MaterialTheme.typography.bodyLarge)
        Label(tr("Startwert für den Takt. Beim Laufen passt er sich deinen Schritten an.", "Starting value for the beat. It adapts to your steps while you run."))
        Stepper(tr("Schrittfrequenz", "Cadence"), settings.usualCadence.toString(), tr("Schritte/min", "steps/min"), 36, actions::changeCadence)
    }
}

@Composable
private fun NameField(value: String, label: String, onChange: (String) -> Unit) = OutlinedTextField(
    value, { onChange(it.take(60)) }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false),
)

@Composable
internal fun Avatar(profile: RemoteProfile, actions: AppActions, size: Dp, modifier: Modifier = Modifier) =
    Avatar(profile.shown, profile.picture, tr("Dein Profilbild", "Your profile picture"), size, modifier) { actions.profilePicture(profile.picture) }

/** Rundes Profilbild, ohne Bild der Anfangsbuchstabe. [version] ist 0 ohne Bild, [load] holt es. */
@Composable
internal fun Avatar(name: String, version: Long, description: String, size: Dp, modifier: Modifier = Modifier, load: suspend () -> ImageBitmap?) {
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(version) { image = if (version == 0L) null else load() }
    val shown = image
    if (shown != null) Image(shown, description, modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop)
    else Surface(modifier.size(size).clearAndSetSemantics {}, CircleShape, MaterialTheme.colorScheme.primaryContainer) {
        Box(contentAlignment = Alignment.Center) {
            Text(name.take(1).uppercase(), style = if (size > 80.dp) MaterialTheme.typography.displayMedium else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}
