package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val CalmLightColorScheme = lightColorScheme(
    primary = SagePrimary,
    onPrimary = Color(0xFFFCFBF8),
    primaryContainer = SagePrimaryContainer,
    onPrimaryContainer = SageOnContainer,
    secondary = SlateSecondary,
    onSecondary = Color(0xFFFCFBF8),
    secondaryContainer = SlateSecondaryContainer,
    onSecondaryContainer = SlateOnContainer,
    tertiary = ClayTertiary,
    onTertiary = Color(0xFFFCFBF8),
    tertiaryContainer = ClayTertiaryContainer,
    onTertiaryContainer = ClayOnContainer,
    background = CalmLinenBg,
    onBackground = CalmInkPrimary,
    surface = CalmPaperSurface,
    onSurface = CalmInkPrimary,
    surfaceVariant = CalmStoneSurfaceHigh,
    onSurfaceVariant = CalmInkSecondary,
    surfaceContainerLowest = Color(0xFFFFFEFA),
    surfaceContainerLow = CalmLinenBg,
    surfaceContainer = CalmStoneSurfaceHigh,
    surfaceContainerHigh = CalmStoneSurfaceHighest,
    outline = CalmBorder,
    outlineVariant = CalmBorderSoft,
    inverseSurface = CalmInverseSurface,
    inverseOnSurface = CalmInverseOnSurface,
    inversePrimary = CalmInversePrimary,
    error = SoftRoseError,
    onError = Color.White,
    errorContainer = SoftRoseContainer,
    onErrorContainer = SoftRoseOnContainer
)

private val CalmDarkColorScheme = darkColorScheme(
    primary = MistSagePrimary,
    onPrimary = MistSageOnPrimary,
    primaryContainer = MistSageContainer,
    onPrimaryContainer = MistSageOnContainer,
    secondary = SkySlateSecondary,
    onSecondary = SkySlateOnSecondary,
    secondaryContainer = SkySlateContainer,
    onSecondaryContainer = SkySlateOnContainer,
    tertiary = SandTertiary,
    onTertiary = SandOnTertiary,
    tertiaryContainer = SandContainer,
    onTertiaryContainer = SandOnContainer,
    background = PineVoidBg,
    onBackground = PineInkPrimary,
    surface = PineSurface,
    onSurface = PineInkPrimary,
    surfaceVariant = PineSurfaceHigh,
    onSurfaceVariant = PineInkSecondary,
    surfaceContainerLowest = Color(0xFF0F1518),
    surfaceContainerLow = PineSurface,
    surfaceContainer = PineSurfaceHigh,
    surfaceContainerHigh = PineSurfaceHighest,
    outline = PineBorder,
    outlineVariant = PineBorderSoft,
    inverseSurface = PineInverseSurface,
    inverseOnSurface = PineInverseOnSurface,
    inversePrimary = PineInversePrimary,
    error = MutedCoralError,
    onError = Color(0xFF2B1212),
    errorContainer = MutedCoralContainer,
    onErrorContainer = MutedCoralOnContainer
)

val ForgeShapes = Shapes(
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun ForgeLocalTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) CalmDarkColorScheme else CalmLightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ForgeTypography,
        shapes = ForgeShapes,
        content = content
    )
}
