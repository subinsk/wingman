package com.wingman.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.wingman.app.ui.motion.LocalReduceMotion
import com.wingman.app.ui.motion.rememberReduceMotion

/** Material's scheme from ours, so dialogs, pickers and text selection match. */
private fun materialScheme(c: WingmanColors): ColorScheme {
    val base = if (c.isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        // Material uses `primary` for text buttons, pickers' selected days and the default progress colour. At night
        // the brand violet is too dark against the deep-ink cards (2.4:1), so it's the light accent with ink on it.
        primary = if (c.isDark) c.accent else c.violet,
        onPrimary = if (c.isDark) Color(Palette.INK) else c.onViolet,
        primaryContainer = c.softViolet,
        onPrimaryContainer = c.violetText,
        // Pickers draw selected days and the clock hand in `primary`; text buttons use it for their label.
        inversePrimary = c.accent,
        secondary = c.sunny,
        onSecondary = c.onSunny,
        secondaryContainer = c.softViolet,
        onSecondaryContainer = c.ink,
        tertiary = c.violetText,
        onTertiary = c.ground,
        // The time picker's AM/PM selector uses these; the Material default is pink.
        tertiaryContainer = c.softViolet,
        onTertiaryContainer = c.violetText,
        background = c.ground,
        onBackground = c.ink,
        surface = c.card,
        onSurface = c.ink,
        surfaceVariant = c.softViolet,
        onSurfaceVariant = c.muted,
        surfaceContainerLowest = c.card,
        surfaceContainerLow = c.card,
        surfaceContainer = c.card,
        surfaceContainerHigh = c.card,
        surfaceContainerHighest = c.softViolet,
        surfaceBright = c.card,
        surfaceDim = c.ground,
        inverseSurface = c.snackbar,
        inverseOnSurface = c.onSnackbar,
        outline = c.chipBorder,
        outlineVariant = c.hairline,
        error = c.overdue,
        onError = c.ground,
        scrim = Color.Black,
    )
}

/**
 * Follows the system's dark mode (M5). [darkTheme] can force one (e.g. a preview). Also provides
 * [LocalReduceMotion] from the system's animation setting.
 */
@Composable
fun WingmanTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (darkTheme) WingmanColors.Dark else WingmanColors.Light
    val reduceMotion = rememberReduceMotion()
    CompositionLocalProvider(
        LocalWingmanColors provides colors,
        LocalReduceMotion provides reduceMotion,
    ) {
        MaterialTheme(
            colorScheme = remember(colors) { materialScheme(colors) },
            typography = WingmanTypography,
            content = content,
        )
    }
}
