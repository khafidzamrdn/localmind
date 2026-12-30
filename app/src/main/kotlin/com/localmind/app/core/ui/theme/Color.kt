package com.localmind.app.core.ui.theme

import androidx.compose.ui.graphics.Color

// One UI Technical + Restrained Frosted Glass palette.
// Colors adapted from One UI tonal hierarchy with One UI Blue accent
// and high-contrast semantic functional states.

// Dark palette (AMOLED-friendly true canvas + elevated tonal cards).
val Ink = Color(0xFF010101)
val InkWell = Color(0xFF0B0E11)
val InkRaised = Color(0xFF121418)
val InkSurface = Color(0xFF171717)
val InkSurfaceHigh = Color(0xFF222222)
val InkBorder = Color(0x1FFFFFFF)       // ~12% white hairline
val InkBorderSubtle = Color(0x14FFFFFF) // ~8% white inset divider

val OneUiBlueDark = Color(0xFF3E91FF)
val OneUiBlueDarkContainer = Color(0xFF132944)
val SignalTeal = Color(0xFF5AD69E)
val SignalAmber = Color(0xFFF6874F)
val SignalRed = Color(0xFFF76F68)
val OnAccentDark = Color(0xFF061426)

val TextPrimary = Color(0xFFFAFAFA)
val TextSecondary = Color(0xFFA6A6A6)
val TextMuted = Color(0xFF828791)

// Light palette.
val Paper = Color(0xFFF6F6F6)
val PaperWell = Color(0xFFF2F4F8)
val PaperRaised = Color(0xFFFAFAFA)
val PaperSurface = Color(0xFFFFFFFF)
val PaperSurfaceHigh = Color(0xFFECEFF3)
val PaperBorder = Color(0x1F000000)       // ~12% black hairline
val PaperBorderSubtle = Color(0x14000000) // ~8% black inset divider

val OneUiBlueLight = Color(0xFF0068D6)
val OneUiBlueLightContainer = Color(0xFFDDEBFD)
val SignalTealDeep = Color(0xFF128A55)
val SignalAmberDeep = Color(0xFFC94D0E)
val SignalRedDeep = Color(0xFFC42B23)

val TextDark = Color(0xFF010101)
val TextDarkSecondary = Color(0xFF565B63)
val TextDarkMuted = Color(0xFF707680)

// Restrained Frosted Glass overlays.
val GlassCardDark = Color(0x14FFFFFF)
val GlassBarDark = Color(0xCC0C0F14)
val GlassComposerDark = Color(0xD61C212A)
val GlassBorderDark = Color(0x28FFFFFF)
val GlassSpecularDark = Color(0x36FFFFFF)

val GlassCardLight = Color(0xD9FFFFFF)
val GlassBarLight = Color(0xDBF6F8FC)
val GlassComposerLight = Color(0xEBFFFFFF)
val GlassBorderLight = Color(0xE6FFFFFF)
val GlassSpecularLight = Color(0xFFFFFFFF)

// Compatibility aliases kept for existing references.
val SteelBlue = OneUiBlueDark
val SteelBlueContainer = OneUiBlueDarkContainer
val SteelBlueDeep = OneUiBlueLight
val SteelBlueDeepContainer = OneUiBlueLightContainer
val BlueMist = OneUiBlueDark
val BlueMistDeep = OneUiBlueDarkContainer
val Teal = SignalTeal
val Violet = OneUiBlueDark
val ErrorRed = SignalRed
val OnAccent = OnAccentDark
val BlueDeep = OneUiBlueLight
val BlueDeepContainer = OneUiBlueLightContainer
val TealDeep = SignalTealDeep
val VioletDeep = OneUiBlueLight
val ErrorDeep = SignalRedDeep
