package de.lauftakt.ui

import de.lauftakt.tr
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.lauftakt.R

/** Ziffern gleicher Breite, damit laufende Werte nicht hin- und herspringen. */
fun numberStyle(size: Int) = TextStyle(
    fontSize = size.sp, lineHeight = (size * 1.1f).sp, fontWeight = FontWeight.SemiBold,
    fontFeatureSettings = "tnum",
)

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
fun Label(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier,
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Einzelner Messwert mit Einheit. */
@Composable
fun Metric(label: String, value: String, unit: String, modifier: Modifier = Modifier) {
    Surface(modifier, RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Label(label)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(value, Modifier.alignByBaseline(), style = numberStyle(28))
                Label(unit, Modifier.alignByBaseline())
            }
        }
    }
}

/** Zeile mit Bezeichnung links und Wert rechts. */
@Composable
fun ValueRow(name: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Label(name)
        Text(value, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
    }
}

/** Wert mit Tasten zum Verringern und Erhöhen. */
@Composable
fun Stepper(
    name: String, value: String, unit: String, size: Int, onStep: (Int) -> Unit, modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        StepButton(R.drawable.ic_remove, tr("$name verringern", "Decrease ${name.lowercase()}")) { onStep(-1) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = numberStyle(size))
            Label(unit)
        }
        StepButton(R.drawable.ic_add, tr("$name erhöhen", "Increase ${name.lowercase()}")) { onStep(1) }
    }
}

@Composable
private fun StepButton(@DrawableRes icon: Int, description: String, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick, Modifier.size(56.dp),
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) { Icon(painterResource(icon), description) }
}

/** Zeile mit Schalter; die ganze Zeile reagiert auf Tippen. */
@Composable
fun SwitchRow(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Label(hint)
        }
        Switch(checked, onCheckedChange = null)
    }
}
