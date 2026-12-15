package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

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

private val NeonShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun NeonAiTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = NeonDarkColorScheme,
        typography = NeonTypography,
        shapes = NeonShapes,
        content = content
    )
}
