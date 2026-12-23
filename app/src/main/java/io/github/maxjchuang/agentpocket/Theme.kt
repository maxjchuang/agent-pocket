package io.github.maxjchuang.agentpocket

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF3B5BDB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE4FF),
    onPrimaryContainer = Color(0xFF12244F),
    secondary = Color(0xFF5A6377),
    secondaryContainer = Color(0xFFE3E7F1),
    onSecondaryContainer = Color(0xFF1B2130),
    background = Color(0xFFF7F8FB),
    onBackground = Color(0xFF17191E),
    surface = Color(0xFFFDFDFF),
    onSurface = Color(0xFF17191E),
    surfaceVariant = Color(0xFFEEF0F6),
    onSurfaceVariant = Color(0xFF5A6070),
    outline = Color(0xFF8A90A0),
    outlineVariant = Color(0xFFDDE1EA),
    error = Color(0xFFC62828),
    errorContainer = Color(0xFFFFE1E0),
    onErrorContainer = Color(0xFF4A0D0B),
    surfaceContainerLow = Color(0xFFF2F4F9),
    surfaceContainer = Color(0xFFEEF1F7),
    surfaceContainerHigh = Color(0xFFE9ECF3),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA9C0FF),
    onPrimary = Color(0xFF102A5E),
    primaryContainer = Color(0xFF27447F),
    onPrimaryContainer = Color(0xFFDCE4FF),
    secondary = Color(0xFFB8C0D4),
    secondaryContainer = Color(0xFF2B3140),
    onSecondaryContainer = Color(0xFFDDE2EE),
    background = Color(0xFF0E0F12),
    onBackground = Color(0xFFE3E5EA),
    surface = Color(0xFF14161A),
    onSurface = Color(0xFFE3E5EA),
    surfaceVariant = Color(0xFF1D2027),
    onSurfaceVariant = Color(0xFFA7ABB5),
    outline = Color(0xFF6E7484),
    outlineVariant = Color(0xFF333842),
    error = Color(0xFFFF8A80),
    errorContainer = Color(0xFF5C1A17),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceContainerLow = Color(0xFF181A1F),
    surfaceContainer = Color(0xFF1C1F25),
    surfaceContainerHigh = Color(0xFF22262D),
)

@Composable
fun CodexTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}

object StateColors {
    val running: Color @Composable get() = Color(0xFF3B82F6)
    val waiting: Color @Composable get() = Color(0xFFF59E0B)
    val done: Color @Composable get() = Color(0xFF22A06B)
    val failed: Color @Composable get() = Color(0xFFE5484D)
    val stopped: Color @Composable get() = Color(0xFF9AA0AE)

    @Composable
    fun of(state: String): Color = when (state) {
        "running" -> running
        "waiting" -> waiting
        "done" -> done
        "failed" -> failed
        else -> stopped
    }
}
