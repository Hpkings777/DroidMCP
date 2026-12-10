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
    val blue: Color,
    val emerald: Color,
    val amber: Color,
    val coral: Color,
    val indigo: Color,
    val slate: Color
)

private val DarkLiquidPalette = LiquidGlassPalette(
    isDark = true,
    glassTop = Color(0xDF101B32),
    glassBottom = Color(0xD40A1122),
    specularTop = Color(0x28FFFFFF),
    rimHighlight = Color(0x66FFFFFF),
    rimSecondary = Color(0x4538BDF8),
    pillBackground = Color(0xEB0B1325),
    codeSurface = Color(0xCC050A15),
    inputSurface = Color(0xD9091020),
    primaryText = IceTextPrimary,
    mutedText = IceTextSecondary,
    divider = Color(0x3394A3B8),
    cyan = LiquidCyan,
    blue = LiquidBlue,
    emerald = LiquidMint,
    amber = LiquidAmber,
    coral = LiquidCoral,
    indigo = LiquidIndigo,
    slate = LiquidSlate
)

private val LightLiquidPalette = LiquidGlassPalette(
    isDark = false,
    glassTop = Color(0xF0FFFFFF),
    glassBottom = Color(0xDFF2F7FF),
    specularTop = Color(0x99FFFFFF),
    rimHighlight = Color(0xFFFFFFFF),
    rimSecondary = Color(0x553B82F6),
    pillBackground = Color(0xF2FFFFFF),
    codeSurface = Color(0xFFE6EEF9),
    inputSurface = Color(0xF2FFFFFF),
    primaryText = SlateInkPrimary,
    mutedText = SlateInkSecondary,
    divider = Color(0x2E334155),
    cyan = Color(0xFF0284C7),
    blue = Color(0xFF1D4ED8),
    emerald = Color(0xFF059669),
    amber = Color(0xFFD97706),
    coral = Color(0xFFE11D48),
    indigo = Color(0xFF4F46E5),
    slate = Color(0xFF475569)
)

val LocalLiquidGlass = staticCompositionLocalOf { DarkLiquidPalette }

private val DarkColorScheme = darkColorScheme(
    primary = LiquidCyan,
    onPrimary = Color(0xFF04101D),
    primaryContainer = Color(0xFF0E2A47),
    onPrimaryContainer = Color(0xFFE0F4FF),
    secondary = LiquidMint,
    onSecondary = Color(0xFF041A12),
    secondaryContainer = Color(0xFF0A3327),
    onSecondaryContainer = Color(0xFFD1FAE5),
    tertiary = LiquidAmber,
    onTertiary = Color(0xFF1F1302),
    error = LiquidCoral,
    onError = Color(0xFF23050C),
    background = ObsidianDeep,
    onBackground = IceTextPrimary,
    surface = ObsidianSurface,
    onSurface = IceTextPrimary,
    surfaceVariant = ObsidianElevated,
    onSurfaceVariant = IceTextSecondary,
    surfaceContainerLowest = ObsidianDeep,
    surfaceContainerLow = Color(0xFF0B1222),
    surfaceContainer = Color(0xFF101A2F),
    surfaceContainerHigh = Color(0xFF15223C),
    surfaceContainerHighest = Color(0xFF1B2B4B),
    outline = Color(0x5994A3B8),
    outlineVariant = Color(0x3364748B)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD8F0FF),
    onPrimaryContainer = Color(0xFF082F49),
    secondary = Color(0xFF059669),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF064E3B),
    tertiary = Color(0xFFD97706),
    onTertiary = Color.White,
    error = Color(0xFFE11D48),
    onError = Color.White,
    background = FrostCanvas,
    onBackground = SlateInkPrimary,
    surface = FrostSurface,
    onSurface = SlateInkPrimary,
    surfaceVariant = Color(0xFFE5EFFC),
    onSurfaceVariant = SlateInkSecondary,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF6FAFF),
    surfaceContainer = Color(0xFFEEF5FE),
    surfaceContainerHigh = Color(0xFFE6EFFB),
    surfaceContainerHighest = Color(0xFFDCE8F8),
    outline = Color(0x66475569),
    outlineVariant = Color(0x33475569)
)

@Composable
fun DroidMcpTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val liquidPalette = if (darkTheme) DarkLiquidPalette else LightLiquidPalette

    CompositionLocalProvider(LocalLiquidGlass provides liquidPalette) {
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
