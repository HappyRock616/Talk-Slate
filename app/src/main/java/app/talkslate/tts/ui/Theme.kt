package app.talkslate.tts.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import app.talkslate.tts.R
import app.talkslate.tts.data.AccentColor
import app.talkslate.tts.data.ThemeMode

@Immutable
data class SlateColors(
    val dark: Boolean,
    val background: Color,
    val surface: Color,
    /** Buttons, chips and the empty part of sliders. */
    val control: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val second: Color,
) {
    val onAccent: Color get() = Ink

    /** Text one can tap: the accent itself is too pale on a light background. */
    val link: Color get() = if (dark) lerp(accent, Color.White, 0.15f) else text
    val highlight: Color get() = accent.copy(alpha = if (dark) 0.25f else 0.30f)
}

private val Ink = Color(0xFF1E2124)

/** First and second colour of each accent. */
fun AccentColor.colors(): Pair<Color, Color> = when (this) {
    AccentColor.Turquoise -> Color(0xFF19D3C5) to Color(0xFFFFD84D)
    AccentColor.Purple -> Color(0xFFBD93F9) to Color(0xFF7CC8FF)
    AccentColor.Orange -> Color(0xFFFF8A1F) to Color(0xFF4DABF7)
    AccentColor.Yellow -> Color(0xFFF5B841) to Color(0xFF2E9E5B)
    AccentColor.Forest -> Color(0xFF2E9E5B) to Color(0xFFF5B841)
}

/** For the voices' round initials. */
val VoiceColors = listOf(Color(0xFF4DABF7), Color(0xFFBD93F9), Color(0xFF2E9E5B), Color(0xFFFF8A1F), Color(0xFFF5B841), Color(0xFF19D3C5))

val Brand = FontFamily(Font(R.font.audiowide))

private val LocalSlate = staticCompositionLocalOf<SlateColors> { error("no theme") }

object Slate {
    val colors: SlateColors
        @Composable @ReadOnlyComposable
        get() = LocalSlate.current
}

@Composable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.Dark -> true
    ThemeMode.Light -> false
    ThemeMode.System -> isSystemInDarkTheme()
}

@Composable
fun SlateTheme(dark: Boolean, accent: AccentColor, content: @Composable () -> Unit) {
    val (first, second) = accent.colors()
    val c = if (dark) {
        SlateColors(true, Ink, Color(0xFF2B2F33), Color(0xFF3A3F44), Color(0xFFD9DDE0), Color(0xFFA3ABB3), first, second)
    } else {
        SlateColors(false, Color(0xFFE4E7EA), Color(0xFFF5F6F7), Color(0xFFDDE1E5), Color(0xFF3D4852), Color(0xFF5C6873), first, second)
    }
    // For what Material draws itself: menus, dialogs, the text cursor.
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.accent, onPrimary = c.onAccent, secondary = c.second,
        background = c.background, onBackground = c.text,
        surface = c.surface, onSurface = c.text, onSurfaceVariant = c.muted,
        surfaceContainer = c.control, surfaceContainerHigh = c.surface, surfaceContainerHighest = c.control,
        outline = c.muted, outlineVariant = c.control,
    )
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalSlate provides c, content = content)
    }
}
