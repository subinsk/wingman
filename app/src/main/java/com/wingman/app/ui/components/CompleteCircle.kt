package com.wingman.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wingman.app.R
import com.wingman.app.ui.theme.Overdue
import com.wingman.app.ui.theme.Violet

private val TouchTarget = 44.dp
private val Ring = 22.dp

/**
 * The tap-to-complete ring from Home.html: a 22dp ring in a 44dp touch target. Red for overdue rows.
 * The extra touch area hangs 11dp off the start edge (the mockup's `margin-left: -10px`), so the ring
 * itself lines up with the text above it.
 */
@Composable
fun CompleteCircle(
    title: String,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier,
    overdue: Boolean = false,
) {
    val color = if (overdue) Overdue else Violet
    Box(
        modifier = modifier
            .outdentStart((TouchTarget - Ring) / 2)
            .size(TouchTarget)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = TouchTarget / 2),
                role = Role.Button,
                onClick = onComplete,
            )
            .semantics { contentDescription = "Mark $title done" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(Ring).border(2.dp, color, CircleShape))
    }
}

/** A filled ring with a check, for finished tasks. Decorative. */
@Composable
fun DoneCircle(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .outdentStart((TouchTarget - Ring) / 2)
            .size(TouchTarget),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(Ring).clip(CircleShape).background(Violet),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Color.White)
        }
    }
}

/** Shifts the element [amount] towards the start and takes that much less room, like a negative margin. */
private fun Modifier.outdentStart(amount: Dp) = layout { measurable, constraints ->
    val px = amount.roundToPx()
    val placeable = measurable.measure(constraints)
    layout(placeable.width - px, placeable.height) { placeable.placeRelative(-px, 0) }
}
