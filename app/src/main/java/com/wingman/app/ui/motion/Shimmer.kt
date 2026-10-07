package com.wingman.app.ui.motion

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline

/** One sweep of the shimmer highlight across a skeleton block. */
private const val SHIMMER_MS = 1100

/**
 * A skeleton block's fill: [base] with a soft [highlight] band sweeping left to right. Static (just [base])
 * with "Remove animations" on. The sweep is read in the draw phase, so it never recomposes.
 */
fun Modifier.shimmer(base: Color, highlight: Color, shape: Shape): Modifier = composed {
    if (LocalReduceMotion.current) return@composed background(base, shape)
    val transition = rememberInfiniteTransition(label = "shimmer")
    val sweep by transition.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(tween(SHIMMER_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "sweep",
    )
    drawBehind {
        val width = size.width.coerceAtLeast(1f)
        val center = sweep * width
        val brush = Brush.linearGradient(
            colors = listOf(base, highlight, base),
            start = Offset(center - width * 0.6f, 0f),
            end = Offset(center + width * 0.6f, size.height),
        )
        drawOutline(shape.createOutline(size, layoutDirection, this), brush)
    }
}
