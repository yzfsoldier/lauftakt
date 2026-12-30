package de.lauftakt.test.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Farben für die Bewertung von Messwerten, unabhängig von der Akzentfarbe. */
@Immutable
data class PaceColors(val onTarget: Color, val tooFast: Color, val tooSlow: Color)

val LocalPaceColors = staticCompositionLocalOf {
    PaceColors(Color.Unspecified, Color.Unspecified, Color.Unspecified)
}

// Akzent: das Ziegelrot einer Tartanbahn.
private val Light = lightColorScheme(
    primary = Color(0xFFB53A20), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDAD1), onPrimaryContainer = Color(0xFF3D0700),
    secondaryContainer = Color(0xFFFFDAD1), onSecondaryContainer = Color(0xFF3D0700),
    background = Color(0xFFF7F5F2), onBackground = Color(0xFF1B1D1F),
    surface = Color(0xFFF7F5F2), onSurface = Color(0xFF1B1D1F),
    onSurfaceVariant = Color(0xFF565C61),
    surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFECE9E4),
    surfaceContainerHighest = Color(0xFFE3DFD9),
    outline = Color(0xFF7B8186), outlineVariant = Color(0xFFD5D1CA),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFFF8A6B), onPrimary = Color(0xFF4A1204),
    primaryContainer = Color(0xFF7A2814), onPrimaryContainer = Color(0xFFFFDAD1),
    secondaryContainer = Color(0xFF7A2814), onSecondaryContainer = Color(0xFFFFDAD1),
    background = Color(0xFF121517), onBackground = Color(0xFFF0F1F2),
    surface = Color(0xFF121517), onSurface = Color(0xFFF0F1F2),
    onSurfaceVariant = Color(0xFFAEB5BA),
    surfaceContainer = Color(0xFF1D2225), surfaceContainerHigh = Color(0xFF2A3034),
    surfaceContainerHighest = Color(0xFF353C41),
    outline = Color(0xFF8A9298), outlineVariant = Color(0xFF3B4247),
)

@Composable
fun LauftaktTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val pace = if (dark) PaceColors(Color(0xFF6FD6A5), Color(0xFFFFC24D), Color(0xFF7FC4FF))
    else PaceColors(Color(0xFF15734A), Color(0xFF8A5600), Color(0xFF17609C))
    CompositionLocalProvider(LocalPaceColors provides pace) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
    }
}
