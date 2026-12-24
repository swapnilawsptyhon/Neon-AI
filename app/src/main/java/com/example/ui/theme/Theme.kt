package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class NeonPalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceHigh: Color,
    val accentBlue: Color,
    val accentPurple: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val outline: Color
)

val NeonDarkPalette = NeonPalette(
    isDark = true,
    background = ObsidianVoid,
    surface = CyberSurface,
    surfaceElevated = CyberSurfaceElevated,
    surfaceHigh = CyberSurfaceHigh,
    accentBlue = NeonCyan,
    accentPurple = NeonMagenta,
    textPrimary = StarlightWhite,
    textSecondary = MistSlate,
    outline = SubtleOutline
)

val NeonLightPalette = NeonPalette(
    isDark = false,
    background = Color(0xFFF4F6FC),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFFFFFFF),
    surfaceHigh = Color(0xFFE8EDF8),
    accentBlue = Color(0xFF0064E0),
    accentPurple = Color(0xFF6B3FE8),
    textPrimary = Color(0xFF101522),
    textSecondary = Color(0xFF556078),
    outline = Color(0xFFD2DAF0)
)

val LocalNeonPalette = staticCompositionLocalOf { NeonDarkPalette }

private val NeonDarkColorScheme = darkColorScheme(
    primary = NeonCyan,
    onPrimary = ObsidianVoid,
    primaryContainer = NeonCyanContainer,
    onPrimaryContainer = NeonCyan,
    secondary = Ultraviolet,
    onSecondary = StarlightWhite,
    secondaryContainer = UltravioletContainer,
    onSecondaryContainer = StarlightWhite,
    tertiary = NeonMagenta,
    onTertiary = StarlightWhite,
    tertiaryContainer = NeonMagentaContainer,
    onTertiaryContainer = NeonMagenta,
    background = ObsidianVoid,
    onBackground = StarlightWhite,
    surface = CyberSurface,
    onSurface = StarlightWhite,
    surfaceVariant = CyberSurfaceElevated,
    onSurfaceVariant = MistSlate,
    surfaceContainerLow = CyberSurface,
    surfaceContainer = CyberSurfaceElevated,
    surfaceContainerHigh = CyberSurfaceHigh,
    outline = SubtleOutline,
    outlineVariant = SubtleOutline.copy(alpha = 0.6f),
    error = NeonCoral,
    onError = ObsidianVoid
)

private val NeonLightColorScheme = lightColorScheme(
    primary = Color(0xFF0064E0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF003B87),
    secondary = Color(0xFF4757D6),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE4E7FF),
    onSecondaryContainer = Color(0xFF1E2A78),
    tertiary = Color(0xFF6B3FE8),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEDE6FF),
    onTertiaryContainer = Color(0xFF391994),
    background = Color(0xFFF4F6FC),
    onBackground = Color(0xFF101522),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF101522),
    surfaceVariant = Color(0xFFE9EEF9),
    onSurfaceVariant = Color(0xFF556078),
    surfaceContainerLow = Color(0xFFF9FAFE),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFE8EDF8),
    outline = Color(0xFFD2DAF0),
    outlineVariant = Color(0xFFE0E6F6),
    error = Color(0xFFD6324B),
    onError = Color(0xFFFFFFFF)
)

private val NeonShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun NeonAiTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) NeonDarkPalette else NeonLightPalette
    val colorScheme = if (darkTheme) NeonDarkColorScheme else NeonLightColorScheme
    CompositionLocalProvider(LocalNeonPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = NeonTypography,
            shapes = NeonShapes,
            content = content
        )
    }
}
