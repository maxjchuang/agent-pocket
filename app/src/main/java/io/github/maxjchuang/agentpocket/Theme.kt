package io.github.maxjchuang.agentpocket

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/* v2.9 色板：以 docs/design-compare/prototype.html 为准（黑/白/灰 + 少量语义色）。 */

private val LightColors = lightColorScheme(
    primary = Color(0xFF111211),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEFEFEC),
    onPrimaryContainer = Color(0xFF111211),
    secondary = Color(0xFF73747A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEFEFEC),
    onSecondaryContainer = Color(0xFF111211),
    tertiary = Color(0xFFA85B00),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFF3DD),
    onTertiaryContainer = Color(0xFF7A4300),
    background = Color(0xFFF7F7F5),
    onBackground = Color(0xFF111211),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111211),
    surfaceVariant = Color(0xFFEFEFEC),
    onSurfaceVariant = Color(0xFF73747A),
    outline = Color(0xFFA1A2A8),
    outlineVariant = Color(0xFFE5E5E1),
    error = Color(0xFFD92D20),
    errorContainer = Color(0xFFFDECEA),
    onErrorContainer = Color(0xFF8A1F16),
    surfaceContainerLow = Color(0xFFF2F2EF),
    surfaceContainer = Color(0xFFEFEFEC),
    surfaceContainerHigh = Color(0xFFE9E9E5),
    surfaceContainerHighest = Color(0xFFE3E3DF),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFF1F1F2),
    onPrimary = Color(0xFF161618),
    primaryContainer = Color(0xFF29292D),
    onPrimaryContainer = Color(0xFFF1F1F2),
    secondary = Color(0xFF9B9CA3),
    onSecondary = Color(0xFF161618),
    secondaryContainer = Color(0xFF29292D),
    onSecondaryContainer = Color(0xFFF1F1F2),
    tertiary = Color(0xFFFFB65C),
    onTertiary = Color(0xFF161618),
    tertiaryContainer = Color(0xFF33260F),
    onTertiaryContainer = Color(0xFFFFC777),
    background = Color(0xFF161618),
    onBackground = Color(0xFFF1F1F2),
    surface = Color(0xFF1E1E21),
    onSurface = Color(0xFFF1F1F2),
    surfaceVariant = Color(0xFF29292D),
    onSurfaceVariant = Color(0xFF9B9CA3),
    outline = Color(0xFF6F7076),
    outlineVariant = Color(0xFF333337),
    error = Color(0xFFFF6B61),
    errorContainer = Color(0xFF361B19),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceContainerLow = Color(0xFF1D1D20),
    surfaceContainer = Color(0xFF232326),
    surfaceContainerHigh = Color(0xFF29292D),
    surfaceContainerHighest = Color(0xFF303034),
)

/** 当前是否深色（代码里要按主题取语义色时用它）。 */
val LocalAppDark = staticCompositionLocalOf { false }

@Composable
fun CodexTheme(dark: Boolean? = null, content: @Composable () -> Unit) {
    val d = dark ?: isSystemInDarkTheme()
    CompositionLocalProvider(LocalAppDark provides d) {
        MaterialTheme(
            colorScheme = if (d) DarkColors else LightColors,
            content = content,
        )
    }
}

object StateColors {
    val running: Color @Composable get() = if (LocalAppDark.current) Color(0xFF8AB4FF) else Color(0xFF2563EB)
    val waiting: Color @Composable get() = if (LocalAppDark.current) Color(0xFFFFB65C) else Color(0xFFA85B00)
    val done: Color @Composable get() = if (LocalAppDark.current) Color(0xFF4CD07D) else Color(0xFF0A8A48)
    val failed: Color @Composable get() = if (LocalAppDark.current) Color(0xFFFF6B61) else Color(0xFFD92D20)
    val stopped: Color @Composable get() = if (LocalAppDark.current) Color(0xFF8E9098) else Color(0xFF9A9CA3)
    val online: Color @Composable get() = Color(0xFF00B73E)
    val waitingBg: Color @Composable get() = if (LocalAppDark.current) Color(0xFF33260F) else Color(0xFFFFF3DD)
    val waitingLine: Color @Composable get() = if (LocalAppDark.current) Color(0xFF5A4320) else Color(0xFFF0D6A6)
    val greenBg: Color @Composable get() = if (LocalAppDark.current) Color(0xFF12281C) else Color(0xFFE7F5EC)

    @Composable
    fun of(state: String): Color = when (state) {
        "running" -> running
        "waiting" -> waiting
        "done" -> done
        "failed" -> failed
        else -> stopped
    }
}
