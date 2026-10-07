package com.wingman.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.motion.PRESS_SCALE_SMALL
import com.wingman.app.ui.motion.pressScale
import com.wingman.app.ui.motion.rememberPressSource
import com.wingman.app.ui.theme.LocalWingmanColors

enum class PillKind {
    /** Violet fill, white text: the main action ("Save task"). */
    Primary,

    /** Sunny fill, ink text: the one action that matters right now ("Done"). */
    Sunny,

    /** Card colour with a soft border: secondary actions and question chips. */
    Outline,

    /** Soft violet fill: small inline actions ("Add"). */
    Soft,

    /** White outline on the violet briefing card, white text: the second action ("Remind me tonight"). */
    OnViolet,
}

/**
 * A pill button in one of the [PillKind] styles. It shrinks a touch while pressed. [height] is the minimum: with
 * large fonts the pill grows and the label wraps instead of being cut off. [loading] swaps the label for a
 * small spinner (and the pill stays the same width class).
 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: PillKind = PillKind.Primary,
    height: Dp = 48.dp,
    enabled: Boolean = true,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
    loading: Boolean = false,
) {
    val c = LocalWingmanColors.current
    val (container, content) = when (kind) {
        PillKind.Primary -> c.violet to c.onViolet
        PillKind.Sunny -> c.sunny to c.onSunny
        PillKind.Outline -> c.card to c.ink
        PillKind.Soft -> c.softViolet to c.violetText
        PillKind.OnViolet -> Color.Transparent to Color.White
    }
    val source = rememberPressSource()
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.pressScale(source, PRESS_SCALE_SMALL).heightIn(min = height),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = content,
            disabledContainerColor = if (loading) container else container.copy(alpha = 0.5f),
            disabledContentColor = if (loading) content else content.copy(alpha = 0.6f),
        ),
        border = when (kind) {
            PillKind.Outline -> BorderStroke(1.dp, c.chipBorder)
            PillKind.OnViolet -> BorderStroke(1.dp, Color.White.copy(alpha = 0.55f))
            else -> null
        },
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
        elevation = null,
        interactionSource = source,
    ) {
        AnimatedContent(
            targetState = loading,
            transitionSpec = { fadeIn(Motion.enter(Motion.SHORT)) togetherWith fadeOut(Motion.exit()) },
            label = "pill",
        ) { busy ->
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = content, strokeWidth = 2.dp)
            } else {
                Text(text = text, style = textStyle, textAlign = TextAlign.Center)
            }
        }
    }
}
