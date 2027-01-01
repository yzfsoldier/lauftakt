package de.lauftakt.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.lauftakt.R
import de.lauftakt.social.Likes
import de.lauftakt.tr
import kotlinx.coroutines.launch

/** Für die Zeilen im Verlauf; null ohne Likes. Die Textvariante des Herzens passt zur übrigen Schrift. */
internal fun likeCount(count: Int): String? = if (count > 0) "\u2665\uFE0E $count" else null

/** Unter eigenen Läufen: wem er gefällt. */
@Composable
internal fun LikedBy(names: List<String>) {
    if (names.isNotEmpty()) Row(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_heart), null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary)
        Text(Likes.by(names), style = MaterialTheme.typography.bodyLarge)
    }
}

/** Unter Läufen anderer. [onChange] fragt den Server und liefert den neuen Stand. */
@Composable
internal fun LikeButton(start: Likes, onChange: suspend (Boolean) -> Answer<Likes>) {
    var likes by remember(start) { mutableStateOf(start) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val toggle: () -> Unit = {
        busy = true
        scope.launch {
            val answer = onChange(!likes.mine)
            answer.value?.let { likes = it }
            error = answer.error
            busy = false
        }
    }
    val content = @Composable {
        Icon(painterResource(R.drawable.ic_heart), null, Modifier.padding(end = ButtonDefaults.IconSpacing).size(ButtonDefaults.IconSize))
        Text(tr("Gefällt mir", "Like"))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        val modifier = Modifier.semantics { selected = likes.mine }
        if (likes.mine) Button(toggle, modifier, enabled = !busy) { content() } else FilledTonalButton(toggle, modifier, enabled = !busy) { content() }
        if (likes.count > 0) Label(if (likes.count == 1) "1 Like" else "${likes.count} Likes")
    }
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
}
