package com.wingman.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Violet,
    onPrimary = Color.White,
    primaryContainer = SoftViolet,
    onPrimaryContainer = VioletPressed,
    secondary = Sunny,
    onSecondary = Ink,
    secondaryContainer = SoftViolet,
    onSecondaryContainer = Ink,
    tertiary = VioletPressed,
    onTertiary = Color.White,
    // The time picker's AM/PM selector uses these; the Material default is pink.
    tertiaryContainer = SoftViolet,
    onTertiaryContainer = VioletPressed,
    background = Ground,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = SoftViolet,
    onSurfaceVariant = Muted,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Ground,
    surfaceContainerHighest = SoftViolet,
    outline = ChipBorder,
    outlineVariant = Hairline,
    error = Overdue,
    onError = Color.White,
)

/** Light theme only for v1; dark theme lands in M5. */
@Composable
fun WingmanTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColors,
        typography = WingmanTypography,
        content = content,
    )
}
