package com.wingman.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.motion.shimmer
import com.wingman.app.ui.theme.LocalWingmanColors
import kotlinx.coroutines.delay

/** One shimmering placeholder block. Without [width] it fills the width it's given. */
@Composable
fun SkeletonBlock(
    modifier: Modifier = Modifier,
    width: Dp? = null,
    height: Dp = 14.dp,
    shape: Shape = RoundedCornerShape(7.dp),
) {
    val c = LocalWingmanColors.current
    Box(
        modifier
            .then(if (width != null) Modifier.size(width, height) else Modifier.fillMaxWidth().height(height))
            .shimmer(c.skeleton, c.skeletonHighlight, shape),
    )
}

/**
 * A screen's placeholder while its first data loads, read by TalkBack as one "Loading" node. Only for the first
 * load: Room usually answers within a frame or two, and the splash covers a cold start.
 */
@Composable
fun SkeletonColumn(
    modifier: Modifier = Modifier,
    spacing: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Fades in after a short wait: a load that finishes within it (the usual case on a phone) never flashes a
    // skeleton.
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(SKELETON_DELAY_MS)
        reveal.animateTo(1f, Motion.enter(Motion.MEDIUM))
    }
    Column(
        modifier = modifier
            .graphicsLayer { alpha = reveal.value }
            .clearAndSetSemantics { contentDescription = "Loading" },
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

/** How long a load may take before its skeleton shows. */
private const val SKELETON_DELAY_MS = 120L

/** A card-shaped skeleton with [rows] task rows (ring, title, date). */
@Composable
fun SkeletonRowsCard(rows: Int, modifier: Modifier = Modifier, header: Boolean = true) {
    val c = LocalWingmanColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(c.card)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (header) SkeletonBlock(width = 96.dp, height = 18.dp)
        repeat(rows) { i -> SkeletonRow(titleFraction = TITLE_WIDTHS[i % TITLE_WIDTHS.size]) }
    }
}

/** A task row skeleton: ring, title, a short date on the right. */
@Composable
fun SkeletonRow(titleFraction: Float = 0.6f) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SkeletonBlock(width = 22.dp, height = 22.dp, shape = CircleShape)
        Box(Modifier.weight(1f).padding(start = 14.dp, end = 24.dp)) {
            SkeletonBlock(Modifier.fillMaxWidth(titleFraction), height = 16.dp)
        }
        SkeletonBlock(width = 56.dp, height = 12.dp)
    }
}

private val TITLE_WIDTHS = listOf(0.7f, 0.5f, 0.82f, 0.6f, 0.45f)
