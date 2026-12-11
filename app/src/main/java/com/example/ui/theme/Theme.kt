package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class LiquidGlassPalette(
    val isDark: Boolean,
    val glassTop: Color,
    val glassBottom: Color,
    val specularTop: Color,
    val rimHighlight: Color,
    val rimSecondary: Color,
    val pillBackground: Color,
    val codeSurface: Color,
    val inputSurface: Color,
    val primaryText: Color,
    val mutedText: Color,
    val divider: Color,
    val cyan: Color,
    val activeCyan: Color,
    val blue: Color,
    val emerald: Color,
    val amber: Color,
    val coral: Color,
    val indigo: Color,
    val slate: Color,
    val signalRed: Color,
    val hairline: Color,
    val insetDivider: Color,
    val heroSurface: Color,
    val groupedSurface: Color,
    val surfaceElevated: Color,
    val invertedSurface: Color,
    val invertedText: Color,
    val dotGridColor: Color
)

private val DarkTactilePalette = LiquidGlassPalette(
    isDark = true,
    glassTop = ObsidianCard,
    glassBottom = ObsidianSurface,
    specularTop = Color(0x16FFFFFF),
    rimHighlight = ObsidianHairline,
    rimSecondary = ObsidianHairline,
    pillBackground = Color(0xF00D0D11),
    codeSurface = Color(0xFF07070A),
    inputSurface = Color(0xFF0C0C10),
    primaryText = IceTextPrimary,
    mutedText = IceTextSecondary,
    divider = ObsidianDivider,
    cyan = Color(0xFFFAFAFA),
    activeCyan = ActiveCyan,
    blue = Color(0xFFD4D4D8),
    emerald = LedGreen,
    amber = LedAmber,
    coral = SignalRed,
    indigo = Color(0xFFA1A1AA),
    slate = Color(0xFF71717A),
    signalRed = SignalRed,
    hairline = ObsidianHairline,
    insetDivider = ObsidianDivider,
    heroSurface = Color(0xFF111116),
    groupedSurface = ObsidianCard,
    surfaceElevated = ObsidianElevated,
    invertedSurface = Color(0xFFFAFAFA),
    invertedText = Color(0xFF09090B),
    dotGridColor = Color(0x12FFFFFF)
)

private val LightTactilePalette = LiquidGlassPalette(
    isDark = false,
    glassTop = FrostCard,
    glassBottom = FrostCard,
    specularTop = Color(0xFFFFFFFF),
    rimHighlight = FrostHairline,
    rimSecondary = FrostHairline,
    pillBackground = Color(0xF5FFFFFF),
    codeSurface = Color(0xFFECEBE5),
    inputSurface = Color(0xFFFFFFFF),
    primaryText = SlateInkPrimary,
    mutedText = SlateInkSecondary,
    divider = FrostDivider,
    cyan = Color(0xFF0B0B0D),
    activeCyan = ActiveCyanLight,
    blue = Color(0xFF27272A),
    emerald = LedGreenLight,
    amber = LedAmberLight,
    coral = SignalRedLight,
    indigo = Color(0xFF52525B),
    slate = Color(0xFF71717A),
    signalRed = SignalRedLight,
    hairline = FrostHairline,
    insetDivider = FrostDivider,
    heroSurface = Color(0xFFFFFFFF),
    groupedSurface = Color(0xFFFFFFFF),
    surfaceElevated = FrostElevated,
    invertedSurface = Color(0xFF0B0B0D),
    invertedText = Color(0xFFFFFFFF),
    dotGridColor = Color(0x11000000)
)

val LocalLiquidGlass = staticCompositionLocalOf { DarkTactilePalette }

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFFAFAFA),
    onPrimary = Color(0xFF09090B),
    primaryContainer = Color(0xFF1F1F24),
    onPrimaryContainer = Color(0xFFFAFAFA),
    secondary = LedGreen,
    onSecondary = Color(0xFF03140A),
    secondaryContainer = Color(0xFF0D2818),
    onSecondaryContainer = Color(0xFFBBF7D0),
    tertiary = SignalRed,
    onTertiary = Color(0xFFFFFFFF),
    error = SignalRed,
    onError = Color(0xFFFFFFFF),
    background = ObsidianDeep,
    onBackground = IceTextPrimary,
    surface = ObsidianSurface,
    onSurface = IceTextPrimary,
    surfaceVariant = ObsidianElevated,
    onSurfaceVariant = IceTextSecondary,
    surfaceContainerLowest = ObsidianDeep,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianCard,
    surfaceContainerHigh = ObsidianElevated,
    surfaceContainerHighest = Color(0xFF222228),
    outline = ObsidianHairline,
    outlineVariant = Color(0xFF1D1D23)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF0B0B0D),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6E6E0),
    onPrimaryContainer = Color(0xFF0B0B0D),
    secondary = LedGreenLight,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCFCE7),
    onSecondaryContainer = Color(0xFF052E16),
    tertiary = SignalRedLight,
    onTertiary = Color.White,
    error = SignalRedLight,
    onError = Color.White,
    background = FrostCanvas,
    onBackground = SlateInkPrimary,
    surface = FrostSurface,
    onSurface = SlateInkPrimary,
    surfaceVariant = Color(0xFFEAEAE4),
    onSurfaceVariant = SlateInkSecondary,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = FrostSurface,
    surfaceContainer = FrostCard,
    surfaceContainerHigh = Color(0xFFECECE7),
    surfaceContainerHighest = Color(0xFFE2E2DC),
    outline = FrostHairline,
    outlineVariant = Color(0xFFE4E4DD)
)

@Composable
fun DroidMcpTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val tactilePalette = if (darkTheme) DarkTactilePalette else LightTactilePalette

    CompositionLocalProvider(LocalLiquidGlass provides tactilePalette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    DroidMcpTheme(darkTheme = darkTheme, content = content)
}
