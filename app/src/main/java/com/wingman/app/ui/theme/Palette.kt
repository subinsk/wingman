package com.wingman.app.ui.theme

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Wingman's colours as plain ARGB numbers, light and dark. No Android or Compose types, so the contrast of
 * every text/background pair is unit tested (`PaletteTest`). [Color.kt] turns a scheme into Compose colours;
 * the widget uses the same numbers through Glance's day/night colour providers.
 */
data class Scheme(
    /** Screen background (Ground). */
    val ground: Long,
    /** Cards, top bars, the input bar, dialogs. White in the light theme. */
    val card: Long,
    /** Main text. */
    val ink: Long,
    /** Secondary text, row dates. */
    val muted: Long,
    /** Violet as a line or text: rings, links ("See all"), the cursor. */
    val accent: Long,
    /** Violet as a fill: the briefing card, primary buttons, the FAB, the user's chat bubble. */
    val violet: Long,
    /** Text and icons on [violet]. */
    val onViolet: Long,
    /** Body text on the briefing card. */
    val onVioletSoft: Long,
    /** Text on [softViolet] (selected chips, soft pills, status lines). */
    val violetText: Long,
    /** Sunny yellow, always with [onSunny] text. */
    val sunny: Long,
    val onSunny: Long,
    /** Overdue / destructive text and rings. */
    val overdue: Long,
    /** Fill behind white text on a destructive button. */
    val danger: Long,
    /** Chips, icon tiles, notices. */
    val softViolet: Long,
    val hairline: Long,
    /** Borders on chips, outlined buttons and the input field. */
    val chipBorder: Long,
    val snackbar: Long,
    val onSnackbar: Long,
    /** Skeleton blocks, and the shimmer's highlight. */
    val skeleton: Long,
    val skeletonHighlight: Long,
    /** The "later" ring on the widget (a quiet violet). */
    val ringLater: Long,
    val isDark: Boolean,
)

object Palette {
    // Brand colours from the spec.
    const val VIOLET = 0xFF5B3FD9
    const val VIOLET_PRESSED = 0xFF4429B8
    const val SUNNY = 0xFFFFD23F
    const val INK = 0xFF1C1240
    const val MUTED = 0xFF5A5277
    const val OVERDUE = 0xFFC4281C
    const val GROUND = 0xFFF6F4FE
    const val SOFT_VIOLET = 0xFFECE8FD
    const val HAIRLINE = 0xFFE2DDF7
    const val CHIP_BORDER = 0xFFD6CFF6
    const val ON_VIOLET_SOFT = 0xFFEFECFF
    const val WHITE = 0xFFFFFFFF

    /** The deep-ink ground of the dark theme (also the splash background at night). */
    const val NIGHT_GROUND = 0xFF130C2C

    val Light = Scheme(
        ground = GROUND,
        card = WHITE,
        ink = INK,
        muted = MUTED,
        accent = VIOLET,
        violet = VIOLET,
        onViolet = WHITE,
        onVioletSoft = ON_VIOLET_SOFT,
        violetText = VIOLET_PRESSED,
        sunny = SUNNY,
        onSunny = INK,
        overdue = OVERDUE,
        danger = OVERDUE,
        softViolet = SOFT_VIOLET,
        hairline = HAIRLINE,
        chipBorder = CHIP_BORDER,
        snackbar = INK,
        onSnackbar = WHITE,
        skeleton = SOFT_VIOLET,
        skeletonHighlight = 0xFFF8F7FF,
        ringLater = 0xFFA99FD6,
        isDark = false,
    )

    /** Deep ink with the same violet and sunny accents; text pairs keep at least 4.5:1. */
    val Dark = Scheme(
        ground = NIGHT_GROUND,
        card = 0xFF1E1642,
        ink = 0xFFF3F0FF,
        muted = 0xFFB9B0DE,
        accent = 0xFFA898FF,
        violet = VIOLET,
        onViolet = WHITE,
        onVioletSoft = ON_VIOLET_SOFT,
        violetText = 0xFFD5CCFF,
        sunny = SUNNY,
        onSunny = INK,
        overdue = 0xFFFF8E80,
        danger = 0xFFB3261E,
        softViolet = 0xFF2C2363,
        hairline = 0xFF31285C,
        chipBorder = 0xFF4A4080,
        snackbar = 0xFF372C78,
        onSnackbar = WHITE,
        skeleton = 0xFF261D52,
        skeletonHighlight = 0xFF362C6C,
        ringLater = 0xFF7A6FB5,
        isDark = true,
    )

    /** WCAG 2 contrast ratio of two opaque ARGB colours (1 to 21). */
    fun contrast(a: Long, b: Long): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** WCAG relative luminance of an opaque ARGB colour. */
    fun luminance(argb: Long): Double {
        fun channel(shift: Int): Double {
            val c = ((argb shr shift) and 0xFF) / 255.0
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}
