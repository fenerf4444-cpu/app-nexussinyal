package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val NexusDarkColorScheme = darkColorScheme(
    primary = SpatialColors.SpatialCyan,
    onPrimary = SpatialColors.VoidObsidian,
    primaryContainer = SpatialColors.GlassElevated,
    onPrimaryContainer = SpatialColors.TextPrimary,
    secondary = SpatialColors.BullEmerald,
    onSecondary = SpatialColors.VoidObsidian,
    tertiary = SpatialColors.VectorViolet,
    error = SpatialColors.BearRose,
    onError = SpatialColors.TextPrimary,
    background = SpatialColors.VoidObsidian,
    onBackground = SpatialColors.TextPrimary,
    surface = SpatialColors.GlassBase,
    onSurface = SpatialColors.TextPrimary,
    surfaceVariant = SpatialColors.GlassElevated,
    onSurfaceVariant = SpatialColors.TextSecondary,
    outline = SpatialColors.RimMid
)

private val NexusShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
fun NexusSpatialTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = NexusDarkColorScheme,
        typography = NexusTypography,
        shapes = NexusShapes,
        content = content
    )
}
