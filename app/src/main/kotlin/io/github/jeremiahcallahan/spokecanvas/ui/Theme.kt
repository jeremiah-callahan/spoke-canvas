package io.github.jeremiahcallahan.spokecanvas.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val SpokeCanvasDarkColors = darkColorScheme(
    primary = Color(0xFF00E5FF),
    onPrimary = Color(0xFF002026),
    primaryContainer = Color(0xFF004F59),
    onPrimaryContainer = Color(0xFFA6F7FF),
    secondary = Color(0xFFFF40A0),
    onSecondary = Color(0xFF3E0020),
    secondaryContainer = Color(0xFF630037),
    onSecondaryContainer = Color(0xFFFFD8E8),
    tertiary = Color(0xFFFFB300),
    onTertiary = Color(0xFF2B1C00),
    background = Color(0xFF0B0E14),
    onBackground = Color(0xFFE9EEF5),
    surface = Color(0xFF131822),
    onSurface = Color(0xFFE9EEF5),
    surfaceVariant = Color(0xFF1E2636),
    onSurfaceVariant = Color(0xFFB4C0D3),
    outline = Color(0xFF39465E),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF370006),
    errorContainer = Color(0xFF5C151B),
    onErrorContainer = Color(0xFFFFDAD9),
)

@Composable
fun SpokeCanvasTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SpokeCanvasDarkColors,
        content = content,
    )
}
