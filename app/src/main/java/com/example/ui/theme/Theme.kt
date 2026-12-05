package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val ColorElevatedHighest = androidx.compose.ui.graphics.Color(0xFF28353B)

private val ObsidianDarkColorScheme = darkColorScheme(
    primary = EmeraldPrimary,
    onPrimary = OnEmerald,
    primaryContainer = EmeraldContainer,
    onPrimaryContainer = EmeraldBright,
    secondary = AmberSecondary,
    onSecondary = OnAmber,
    secondaryContainer = AmberContainer,
    onSecondaryContainer = AmberBright,
    tertiary = CyanTertiary,
    onTertiary = ObsidianCanvas,
    tertiaryContainer = CyanContainer,
    onTertiaryContainer = CyanTertiary,
    error = CrimsonError,
    onError = OnCrimson,
    errorContainer = CrimsonContainer,
    onErrorContainer = CrimsonError,
    background = ObsidianCanvas,
    onBackground = InkPrimary,
    surface = ObsidianSurface,
    onSurface = InkPrimary,
    surfaceVariant = ObsidianSurfaceElevated,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = ObsidianCanvas,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurfaceElevated,
    surfaceContainerHigh = ObsidianSurfaceHighest,
    surfaceContainerHighest = ColorElevatedHighest,
    outline = ObsidianBorder,
    outlineVariant = ObsidianBorderSubtle,
)

private val EnvoShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

@Composable
fun EnvoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ObsidianDarkColorScheme,
        typography = EnvoTypography,
        shapes = EnvoShapes,
        content = content,
    )
}
