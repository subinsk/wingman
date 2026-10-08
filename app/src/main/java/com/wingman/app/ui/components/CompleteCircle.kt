package com.wingman.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wingman.app.ui.motion.LocalReduceMotion
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.motion.MotionRules
import com.wingman.app.ui.motion.PRESS_SCALE_SMALL
import com.wingman.app.ui.motion.pressScale
import com.wingman.app.ui.motion.rememberHaptics
import com.wingman.app.ui.motion.rememberPressSource
import com.wingman.app.ui.theme.LocalWingmanColors

/** 48dp: the minimum touch target (it was 44dp in M1). */
private val TouchTarget = 48.dp
private val Ring = 22.dp

/** How long the fill and the check take before the task is actually completed (see TaskCompleter.completeFromTap). */
const val COMPLETE_HOLD_MS = 450L

/**
 * The tap-to-complete ring from Home.html: a 22dp ring in a 48dp touch target. Red for overdue rows. When
 * [checked], it fills violet and a check draws itself in. The extra touch area hangs off the start edge
 * (the mockup's `margin-left: -10px`), so the ring itself lines up with the text above it.
 */
@Composable
fun CompleteCircle(
    title: String,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier,
    overdue: Boolean = false,
    checked: Boolean = false,
) {
    val c = LocalWingmanColors.current
    val haptics = rememberHaptics()
    val source = rememberPressSource()
    Box(
        modifier = modifier
            .outdentStart((TouchTarget - Ring) / 2)
            .size(TouchTarget)
            .pressScale(source, PRESS_SCALE_SMALL)
            .clip(CircleShape)
            .clickable(
                interactionSource = source,
                indication = ripple(bounded = false, radius = TouchTarget / 2),
                enabled = !checked,
                role = Role.Button,
                onClick = {
                    haptics.confirm()
                    onComplete()
                },
            )
            .semantics {
                contentDescription = "Mark $title done"
                if (checked) stateDescription = "Done"
            },
        contentAlignment = Alignment.Center,
    ) {
        CheckRing(
            checked = checked,
            ringColor = if (overdue) c.overdue else c.accent,
            fillColor = c.violet,
            checkColor = c.onViolet,
        )
    }
}

/** A filled ring with a check, for finished tasks. Decorative. */
@Composable
fun DoneCircle(modifier: Modifier = Modifier) {
    val c = LocalWingmanColors.current
    Box(
        modifier = modifier.outdentStart((TouchTarget - Ring) / 2).size(TouchTarget),
        contentAlignment = Alignment.Center,
    ) {
        CheckRing(checked = true, ringColor = c.violet, fillColor = c.violet, checkColor = c.onViolet, animate = false)
    }
}

/** The ring itself: the fill grows from the middle, then the check is drawn along its path. */
@Composable
private fun CheckRing(checked: Boolean, ringColor: Color, fillColor: Color, checkColor: Color, animate: Boolean = true) {
    val target = if (checked) 1f else 0f
    val fill by animateFloatAsState(
        targetValue = target,
        animationSpec = if (animate) Motion.enter(Motion.MEDIUM) else Motion.standard(0),
        label = "ringFill",
    )
    val check by animateFloatAsState(
        targetValue = target,
        animationSpec = if (animate && checked) Motion.enter(Motion.MEDIUM, delay = Motion.SHORT - 50) else Motion.exit(),
        label = "ringCheck",
    )
    val path = remember { Path() }
    val measure = remember { PathMeasure() }
    val segment = remember { Path() }
    Canvas(Modifier.size(Ring)) {
        val stroke = 2.dp.toPx()
        val radius = size.minDimension / 2
        drawCircle(ringColor, radius = radius - stroke / 2, style = Stroke(stroke))
        if (fill > 0f) drawCircle(fillColor, radius = radius * fill)
        if (check > 0f) drawCheck(path, measure, segment, check, checkColor)
    }
}

private fun DrawScope.drawCheck(path: Path, measure: PathMeasure, segment: Path, progress: Float, color: Color) {
    val w = size.width
    path.reset()
    path.moveTo(w * 0.28f, w * 0.52f)
    path.lineTo(w * 0.44f, w * 0.67f)
    path.lineTo(w * 0.73f, w * 0.36f)
    measure.setPath(path, false)
    segment.reset()
    measure.getSegment(0f, measure.length * progress, segment, true)
    drawPath(segment, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    // Keep the start cap visible at the very beginning of the stroke.
    if (progress < 0.02f) drawCircle(color, radius = 1.dp.toPx(), center = Offset(w * 0.28f, w * 0.52f))
}

/** The hold before the completion runs, following the system's animation setting (none with "Remove animations"). */
@Composable
fun completeHoldMs(): Long = MotionRules.scaledDelay(COMPLETE_HOLD_MS, LocalReduceMotion.current)

/** Shifts the element [amount] towards the start and takes that much less room, like a negative margin. */
private fun Modifier.outdentStart(amount: Dp) = layout { measurable, constraints ->
    val px = amount.roundToPx()
    val placeable = measurable.measure(constraints)
    layout(placeable.width - px, placeable.height) { placeable.placeRelative(-px, 0) }
}
