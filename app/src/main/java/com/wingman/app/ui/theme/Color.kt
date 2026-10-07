package com.wingman.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * The current theme's colours (light or dark, from [Palette]). Screens use the semantic names below
 * (`Ink`, `Ground`, `CardSurface`…), which read [LocalWingmanColors], so every screen follows the theme.
 */
@Immutable
data class WingmanColors(
    val ground: Color,
    val card: Color,
    val ink: Color,
    val muted: Color,
    val accent: Color,
    val violet: Color,
    val onViolet: Color,
    val onVioletSoft: Color,
    val violetText: Color,
    val sunny: Color,
    val onSunny: Color,
    val overdue: Color,
    val danger: Color,
    val softViolet: Color,
    val hairline: Color,
    val chipBorder: Color,
    val snackbar: Color,
    val onSnackbar: Color,
    val skeleton: Color,
    val skeletonHighlight: Color,
    val isDark: Boolean,
) {
    companion object {
        fun of(s: Scheme) = WingmanColors(
            ground = Color(s.ground),
            card = Color(s.card),
            ink = Color(s.ink),
            muted = Color(s.muted),
            accent = Color(s.accent),
            violet = Color(s.violet),
            onViolet = Color(s.onViolet),
            onVioletSoft = Color(s.onVioletSoft),
            violetText = Color(s.violetText),
            sunny = Color(s.sunny),
            onSunny = Color(s.onSunny),
            overdue = Color(s.overdue),
            danger = Color(s.danger),
            softViolet = Color(s.softViolet),
            hairline = Color(s.hairline),
            chipBorder = Color(s.chipBorder),
            snackbar = Color(s.snackbar),
            onSnackbar = Color(s.onSnackbar),
            skeleton = Color(s.skeleton),
            skeletonHighlight = Color(s.skeletonHighlight),
            isDark = s.isDark,
        )

        val Light = of(Palette.Light)
        val Dark = of(Palette.Dark)
    }
}

val LocalWingmanColors = staticCompositionLocalOf { WingmanColors.Light }

private val colors: WingmanColors
    @Composable @ReadOnlyComposable get() = LocalWingmanColors.current

/** Violet as a fill (briefing card, primary buttons, FAB). For violet text or lines use [Accent]. */
val Violet: Color @Composable @ReadOnlyComposable get() = colors.violet

/** Violet text on soft violet (selected chips, soft pills, status lines). */
val VioletPressed: Color @Composable @ReadOnlyComposable get() = colors.violetText

/** Violet as text or a line: rings, links, the cursor. Lighter in the dark theme so it stays readable. */
val Accent: Color @Composable @ReadOnlyComposable get() = colors.accent

/** Accent. Always pair with [OnSunny] text, never white. */
val Sunny: Color @Composable @ReadOnlyComposable get() = colors.sunny
val OnSunny: Color @Composable @ReadOnlyComposable get() = colors.onSunny
val Ink: Color @Composable @ReadOnlyComposable get() = colors.ink
val Muted: Color @Composable @ReadOnlyComposable get() = colors.muted
val Overdue: Color @Composable @ReadOnlyComposable get() = colors.overdue

/** Fill of a destructive button (white text on it). */
val Danger: Color @Composable @ReadOnlyComposable get() = colors.danger
val Ground: Color @Composable @ReadOnlyComposable get() = colors.ground

/** Cards, top bars, the input bar and dialogs (white in the light theme). */
val CardSurface: Color @Composable @ReadOnlyComposable get() = colors.card
val OnViolet: Color @Composable @ReadOnlyComposable get() = colors.onViolet
val SoftViolet: Color @Composable @ReadOnlyComposable get() = colors.softViolet
val Hairline: Color @Composable @ReadOnlyComposable get() = colors.hairline

/** Borders on chips, outlined buttons and the input field. */
val ChipBorder: Color @Composable @ReadOnlyComposable get() = colors.chipBorder

/** Body text on the violet briefing card. */
val OnVioletSoft: Color @Composable @ReadOnlyComposable get() = colors.onVioletSoft
