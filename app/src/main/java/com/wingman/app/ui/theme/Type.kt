package com.wingman.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.wingman.app.R

// Both fonts are variable TTFs from google/fonts (OFL, see /licenses).

@OptIn(ExperimentalTextApi::class)
private fun bricolage(weight: FontWeight) = Font(
    resId = R.font.bricolage_grotesque,
    weight = weight,
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight.weight),
        // Optical size tuned for the 17–24sp headings used across the app.
        FontVariation.Setting("opsz", 24f),
    ),
)

@OptIn(ExperimentalTextApi::class)
private fun figtree(weight: FontWeight) = Font(
    resId = R.font.figtree,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

val Bricolage = FontFamily(
    bricolage(FontWeight.SemiBold),
    bricolage(FontWeight.Bold),
)

val Figtree = FontFamily(
    figtree(FontWeight.Normal),
    figtree(FontWeight.Medium),
    figtree(FontWeight.SemiBold),
)

private fun style(family: FontFamily, weight: FontWeight, size: Int, lineHeight: Float) = TextStyle(
    fontFamily = family,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = 0.sp,
)

val WingmanTypography = Typography(
    displayLarge = style(Bricolage, FontWeight.Bold, 57, 64f),
    displayMedium = style(Bricolage, FontWeight.Bold, 45, 52f),
    displaySmall = style(Bricolage, FontWeight.Bold, 36, 44f),
    headlineLarge = style(Bricolage, FontWeight.Bold, 28, 34f),
    // Briefing card: "I've got your back today."
    headlineMedium = style(Bricolage, FontWeight.Bold, 24, 29f),
    // Confirmation card title.
    headlineSmall = style(Bricolage, FontWeight.Bold, 21, 26f),
    // Home greeting.
    titleLarge = style(Bricolage, FontWeight.Bold, 20, 26f),
    // Section headers ("Up next") and top bar titles.
    titleMedium = style(Bricolage, FontWeight.SemiBold, 17, 22f),
    // Row titles.
    titleSmall = style(Figtree, FontWeight.SemiBold, 16, 22f),
    bodyLarge = style(Figtree, FontWeight.Normal, 16, 22.4f),
    bodyMedium = style(Figtree, FontWeight.Normal, 14, 20f),
    bodySmall = style(Figtree, FontWeight.Normal, 13, 18f),
    // Buttons.
    labelLarge = style(Figtree, FontWeight.SemiBold, 15, 20f),
    labelMedium = style(Figtree, FontWeight.Medium, 14, 18f),
    labelSmall = style(Figtree, FontWeight.Medium, 12, 16f),
)
