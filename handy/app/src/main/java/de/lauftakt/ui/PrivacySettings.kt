package de.lauftakt.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import de.lauftakt.social.Audience
import de.lauftakt.social.Privacy
import de.lauftakt.tr
import kotlinx.coroutines.launch

/** Dasselbe wie im Web in `Privacy.svelte`. Jede Auswahl gilt sofort. */
@Composable
internal fun PrivacySettings(privacy: Privacy, actions: AppActions) = Panel {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    fun save(runs: Audience? = null, open: Boolean? = null, picture: Audience? = null, bio: Audience? = null) {
        busy = true
        error = ""
        scope.launch {
            error = actions.savePrivacy(runs, open, picture, bio)
            busy = false
        }
    }

    Text(tr("Privatsphäre", "Privacy"), style = MaterialTheme.typography.titleMedium)
    Label(tr("Wer deine Läufe sehen darf, sieht Strecke, Werte und Bilder. Bewertung, Notizen und KI-Berichte siehst immer nur du.", "Anyone who may see your runs sees the route, values and pictures. Only you ever see ratings, notes and AI reports."))
    AudienceChoice(tr("Wer kann meine Läufe sehen?", "Who can see my runs?"), privacy.runs, !busy) { save(runs = it) }
    privacy.picture?.let { picture ->
        AudienceChoice(tr("Wer kann mein Profilbild sehen?", "Who can see my profile picture?"), picture, !busy) { save(picture = it) }
        Label(tr("Alle anderen sehen den ersten Buchstaben deines Vornamens.", "Everyone else sees the first letter of your first name."))
    }
    privacy.bio?.let { bio -> AudienceChoice(tr("Wer kann meine Bio lesen?", "Who can read my bio?"), bio, !busy) { save(bio = it) } }
    Column(Modifier.selectableGroup()) {
        Text(tr("Wer darf mir folgen?", "Who can follow me?"), style = MaterialTheme.typography.bodyLarge)
        Choice(tr("Offenes Konto", "Open account"), tr("Jeder kann dir sofort folgen, auch wer schon angefragt hat", "Anyone can follow you right away, including those who have already asked"), privacy.open, !busy) { save(open = true) }
        Choice(tr("Privates Konto", "Private account"), tr("Du musst jede Anfrage annehmen", "You have to approve every request"), !privacy.open, !busy) { save(open = false) }
    }
    if (privacy.open && privacy.runs == Audience.FOLLOWERS) Label(tr("Dein Konto ist offen: Jeder kann dir folgen und dann deine Läufe sehen, ohne dass du zustimmst.", "Your account is open: anyone can follow you and then see your runs without your approval."))
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
    Label(tr("Links, mit denen du einzelne Läufe teilst, funktionieren unabhängig davon.", "Links you use to share single runs work regardless of this."))
}

@Composable
private fun AudienceChoice(title: String, chosen: Audience, enabled: Boolean, onChoose: (Audience) -> Unit) = Column(Modifier.selectableGroup()) {
    Text(title, style = MaterialTheme.typography.bodyLarge)
    Choice(tr("Alle", "Everyone"), tr("Jeder mit einem Konto auf diesem Server", "Anyone with an account on this server"), chosen == Audience.EVERYONE, enabled) { onChoose(Audience.EVERYONE) }
    Choice(tr("Follower", "Followers"), tr("Nur wer dir folgt", "Only people who follow you"), chosen == Audience.FOLLOWERS, enabled) { onChoose(Audience.FOLLOWERS) }
    Choice(tr("Nur ich", "Only me"), tr("Niemand sonst, auch keine Follower", "Nobody else, not even followers"), chosen == Audience.ME, enabled) { onChoose(Audience.ME) }
}

@Composable
internal fun Choice(title: String, hint: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(selected, enabled, Role.RadioButton) { if (!selected) onClick() }.padding(vertical = 8.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    RadioButton(selected, null, enabled = enabled)
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Label(hint)
    }
}
