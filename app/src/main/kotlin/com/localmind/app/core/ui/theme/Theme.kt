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
    primary = SteelBlue,
    onPrimary = OnAccentDark,
    primaryContainer = SteelBlueContainer,
    onPrimaryContainer = Color(0xFFDCEAFF),
    secondary = SignalTeal,
    onSecondary = Color(0xFF06201D),
    secondaryContainer = Color(0xFF15322D),
    onSecondaryContainer = Color(0xFFB8F0E8),
    tertiary = SignalAmber,
    onTertiary = Color(0xFF281B00),
    tertiaryContainer = Color(0xFF332610),
    onTertiaryContainer = Color(0xFFFADCA0),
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
    errorContainer = Color(0xFF3E1816),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = TextPrimary,
    inverseOnSurface = Ink,
    inversePrimary = SteelBlueDeep,
    scrim = Color.Black,
)

private val LightScheme = lightColorScheme(
    primary = SteelBlueDeep,
    onPrimary = Color.White,
    primaryContainer = SteelBlueDeepContainer,
    onPrimaryContainer = Color(0xFF0B2545),
    secondary = SignalTealDeep,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCDEEE6),
    onSecondaryContainer = Color(0xFF052C28),
    tertiary = SignalAmberDeep,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF8E8C8),
    onTertiaryContainer = Color(0xFF2B1C00),
    background = Paper,
    onBackground = TextDark,
    surface = PaperRaised,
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
    inversePrimary = SteelBlue,
    scrim = Color.Black,
)

/** Extra semantic roles for the Technical Modernism workstation UI. */
data class LocalMindExtraColors(
    val codeBackground: Color,
    val border: Color,
    val borderSubtle: Color,
    val mutedText: Color,
    val userBubble: Color,
    val success: Color,
    val warning: Color,
    val running: Color,
)

private val DarkExtras = LocalMindExtraColors(
    codeBackground = InkWell,
    border = InkBorder,
    borderSubtle = InkBorderSubtle,
    mutedText = TextMuted,
    userBubble = Color(0xFF19222E),
    success = SignalTeal,
    warning = SignalAmber,
    running = SteelBlue,
)

private val LightExtras = LocalMindExtraColors(
    codeBackground = PaperWell,
    border = PaperBorder,
    borderSubtle = PaperBorderSubtle,
    mutedText = TextDarkMuted,
    userBubble = Color(0xFFE4ECF7),
    success = SignalTealDeep,
    warning = SignalAmberDeep,
    running = SteelBlueDeep,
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
