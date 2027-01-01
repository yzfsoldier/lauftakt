package de.lauftakt.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import de.lauftakt.social.MailBlock
import de.lauftakt.social.Notice
import de.lauftakt.social.Notices
import de.lauftakt.tr
import kotlinx.coroutines.launch

/** Dasselbe wie im Web in `Notices.svelte`. Jede Auswahl gilt sofort. [silenced]: Android zeigt von Lauftakt keine Benachrichtigungen. */
@Composable
internal fun NoticeSettings(notices: Notices, silenced: Boolean, actions: AppActions) = Panel {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    fun save(follow: Notice) {
        busy = true
        error = ""
        scope.launch {
            error = actions.saveFollowNotice(follow)
            busy = false
        }
    }

    Text(tr("Benachrichtigungen", "Notifications"), style = MaterialTheme.typography.titleMedium)
    Column(Modifier.selectableGroup()) {
        Text(tr("Bei Freundschaftsanfragen", "For friend requests"), style = MaterialTheme.typography.bodyLarge)
        Choice(tr("Aus", "Off"), tr("Anfragen siehst du nur unter „Freunde“", "You only see requests under “Friends”"), notices.follow == Notice.OFF, !busy) { save(Notice.OFF) }
        Choice(tr("App-Benachrichtigung", "App notification"), tr("Die App fragt etwa jede halbe Stunde nach", "The app checks about every half hour"), notices.follow == Notice.APP, !busy) { save(Notice.APP) }
        val mail = when (notices.blocked) {
            null -> tr("An ${notices.address}", "To ${notices.address}")
            MailBlock.SERVER -> tr("Dein Server kann keine E-Mails verschicken", "Your server cannot send emails")
            MailBlock.ADDRESS -> tr("Hinterlege dafür zuerst im Web unter „Konto“ eine E-Mail-Adresse", "First add an email address on the web under “Account”")
            MailBlock.PASSWORD -> tr("Zu deinem Konto gehört keine E-Mail-Adresse", "Your account has no email address")
        }
        val possible = !busy && notices.blocked == null
        Choice(tr("E-Mail", "Email"), mail, notices.follow == Notice.EMAIL, possible) { save(Notice.EMAIL) }
        Choice(tr("App und E-Mail", "App and email"), if (notices.blocked == null) tr("Beides zugleich", "Both at once") else mail, notices.follow == Notice.BOTH, possible) { save(Notice.BOTH) }
    }
    if (silenced && notices.follow.app) {
        Text(tr("Android zeigt gerade keine Benachrichtigungen von Lauftakt.", "Android is currently not showing notifications from Lauftakt."), color = MaterialTheme.colorScheme.error)
        FilledTonalButton(actions::openNotificationSettings) { Text(tr("In Android erlauben", "Allow in Android")) }
    }
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
}
