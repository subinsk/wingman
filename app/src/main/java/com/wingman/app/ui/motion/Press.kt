package com.wingman.app.ui.motion

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/** Cards and rows shrink this much while pressed; small things (rings, pills) use [PRESS_SCALE_SMALL]. */
const val PRESS_SCALE = 0.97f
const val PRESS_SCALE_SMALL = 0.94f

/**
 * Shrinks the element a little while [interactionSource] is pressed and springs it back on release. Put it
 * **first** in the chain (before clip/background), so the whole element scales, and give the same source to
 * the clickable so the ripple and the scale come from one touch. Off with "Remove animations".
 */
fun Modifier.pressScale(interactionSource: InteractionSource, pressedScale: Float = PRESS_SCALE): Modifier =
    composed {
        val reduce = LocalReduceMotion.current
        val pressed by interactionSource.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (pressed && !reduce) pressedScale else 1f,
            animationSpec = Motion.press(),
            label = "press",
        )
        // Read inside the layer block: a press only redraws the layer, it doesn't recompose.
        graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    }

/** One interaction source for [pressScale] and the clickable it goes with. */
@Composable
fun rememberPressSource(): MutableInteractionSource = remember { MutableInteractionSource() }

/** The app's haptic vocabulary: confirm (done, saved), reject (delete), long-press, a light tick. */
@Stable
class Haptics(private val feedback: HapticFeedback) {
    fun confirm() = feedback.performHapticFeedback(HapticFeedbackType.Confirm)
    fun reject() = feedback.performHapticFeedback(HapticFeedbackType.Reject)
    fun longPress() = feedback.performHapticFeedback(HapticFeedbackType.LongPress)
    fun tick() = feedback.performHapticFeedback(HapticFeedbackType.SegmentTick)
}

@Composable
fun rememberHaptics(): Haptics {
    val feedback = LocalHapticFeedback.current
    return remember(feedback) { Haptics(feedback) }
}
