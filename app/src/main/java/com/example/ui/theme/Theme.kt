package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val VidiSaveLightColorScheme = lightColorScheme(
    primary = CobaltPrimary,
    onPrimary = CobaltOnPrimary,
    primaryContainer = CobaltContainer,
    onPrimaryContainer = CobaltOnContainer,
    secondary = RoseSecondary,
    onSecondary = RoseOnSecondary,
    secondaryContainer = RoseContainer,
    onSecondaryContainer = RoseOnContainer,
    tertiary = EmeraldTertiary,
    onTertiary = EmeraldOnTertiary,
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = EmeraldOnContainer,
    background = LightBackground,
    onBackground = InkOnBackground,
    surface = LightSurface,
    onSurface = InkOnBackground,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = SlateOnSurfaceVariant,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightSurfaceContainerLow,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    outline = CrispOutline,
    outlineVariant = SubtleOutlineVariant,
    error = CrimsonError,
    onError = CobaltOnPrimary,
    errorContainer = CrimsonContainer,
    onErrorContainer = CrimsonOnContainer
)

private val VidiSaveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/**
 * Strictly light theme across the entire app as requested by the user.
 */
@Composable
fun VidiSaveTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = VidiSaveLightColorScheme,
        typography = Typography,
        shapes = VidiSaveShapes,
        content = content
    )
}
