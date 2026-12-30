package com.localmind.app.core.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.localmind.app.core.domain.model.ThemeMode

private val DarkScheme = darkColorScheme(
    primary = OneUiBlueDark,
    onPrimary = OnAccentDark,
    primaryContainer = OneUiBlueDarkContainer,
    onPrimaryContainer = Color(0xFFD8E9FF),
    secondary = SignalTeal,
    onSecondary = Color(0xFF06201D),
    secondaryContainer = Color(0xFF143028),
    onSecondaryContainer = Color(0xFFB8F2DA),
    tertiary = SignalAmber,
    onTertiary = Color(0xFF281506),
    tertiaryContainer = Color(0xFF332011),
    onTertiaryContainer = Color(0xFFFFD8BD),
    background = Ink,
    onBackground = TextPrimary,
    surface = InkRaised,
    onSurface = TextPrimary,
    surfaceVariant = InkSurfaceHigh,
    onSurfaceVariant = TextSecondary,
    surfaceContainer = InkSurface,
    surfaceContainerHigh = InkSurfaceHigh,
    surfaceContainerLow = InkRaised,
    surfaceContainerLowest = InkWell,
    outline = InkBorder,
    outlineVariant = InkBorderSubtle,
    error = SignalRed,
    onError = Color(0xFF3B0908),
    errorContainer = Color(0xFF3B1615),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = TextPrimary,
    inverseOnSurface = Ink,
    inversePrimary = OneUiBlueLight,
    scrim = Color.Black,
)

private val LightScheme = lightColorScheme(
    primary = OneUiBlueLight,
    onPrimary = Color.White,
    primaryContainer = OneUiBlueLightContainer,
    onPrimaryContainer = Color(0xFF06254A),
    secondary = SignalTealDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCDEFE0),
    onSecondaryContainer = Color(0xFF052B1D),
    tertiary = SignalAmberDeep,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE5D3),
    onTertiaryContainer = Color(0xFF2F1400),
    background = Paper,
    onBackground = TextDark,
    surface = PaperSurface,
    onSurface = TextDark,
    surfaceVariant = PaperSurfaceHigh,
    onSurfaceVariant = TextDarkSecondary,
    surfaceContainer = PaperSurface,
    surfaceContainerHigh = PaperSurfaceHigh,
    surfaceContainerLow = PaperRaised,
    surfaceContainerLowest = PaperWell,
    outline = PaperBorder,
    outlineVariant = PaperBorderSubtle,
    error = SignalRedDeep,
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    inverseSurface = TextDark,
    inverseOnSurface = Paper,
    inversePrimary = OneUiBlueDark,
    scrim = Color.Black,
)

/** Extra semantic roles for One UI Technical + Restrained Frosted Glass surfaces. */
data class LocalMindExtraColors(
    val isDark: Boolean,
    val codeBackground: Color,
    val border: Color,
    val borderSubtle: Color,
    val mutedText: Color,
    val userBubble: Color,
    val success: Color,
    val warning: Color,
    val running: Color,
    val glassCard: Color,
    val glassBar: Color,
    val glassComposer: Color,
    val glassBorder: Color,
    val glassSpecular: Color,
    val ambientPrimary: Color,
    val ambientSecondary: Color,
)

private val DarkExtras = LocalMindExtraColors(
    isDark = true,
    codeBackground = InkWell,
    border = InkBorder,
    borderSubtle = InkBorderSubtle,
    mutedText = TextMuted,
    userBubble = Color(0x363E91FF),
    success = SignalTeal,
    warning = SignalAmber,
    running = OneUiBlueDark,
    glassCard = GlassCardDark,
    glassBar = GlassBarDark,
    glassComposer = GlassComposerDark,
    glassBorder = GlassBorderDark,
    glassSpecular = GlassSpecularDark,
    ambientPrimary = Color(0x2E3E91FF),
    ambientSecondary = Color(0x1C5AD69E),
)

private val LightExtras = LocalMindExtraColors(
    isDark = false,
    codeBackground = PaperWell,
    border = PaperBorder,
    borderSubtle = PaperBorderSubtle,
    mutedText = TextDarkMuted,
    userBubble = Color(0x240068D6),
    success = SignalTealDeep,
    warning = SignalAmberDeep,
    running = OneUiBlueLight,
    glassCard = GlassCardLight,
    glassBar = GlassBarLight,
    glassComposer = GlassComposerLight,
    glassBorder = GlassBorderLight,
    glassSpecular = GlassSpecularLight,
    ambientPrimary = Color(0x210068D6),
    ambientSecondary = Color(0x17128A55),
)

val LocalMindExtras = staticCompositionLocalOf { DarkExtras }

@Composable
fun LocalMindTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (darkTheme) DarkScheme else LightScheme
    val extras = if (darkTheme) DarkExtras else LightExtras

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(LocalMindExtras provides extras) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = LocalMindTypography,
            shapes = LocalMindShapes,
            content = content,
        )
    }
}
