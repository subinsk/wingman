package com.wingman.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wingman.app.R
import com.wingman.app.ui.chat.VoiceState
import com.wingman.app.ui.chat.clipTime
import com.wingman.app.ui.motion.LocalReduceMotion
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.motion.PRESS_SCALE_SMALL
import com.wingman.app.ui.motion.pressScale
import com.wingman.app.ui.motion.rememberHaptics
import com.wingman.app.ui.motion.rememberPressSource
import com.wingman.app.ui.theme.Accent
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.OnViolet
import com.wingman.app.ui.theme.SoftViolet
import com.wingman.app.ui.theme.Violet
import com.wingman.app.voice.MAX_CLIP_MS

/** How many bars the level meter has; each reacts to the level with its own weight, so it looks alive. */
private val BAR_WEIGHTS = listOf(0.45f, 0.8f, 1f, 0.7f, 0.95f, 0.55f, 0.85f)

/**
 * Takes the input bar's place while voice runs. Listening: a cancel button, a level meter with the time so far
 * ("0:04 / 0:30") and a pulsing violet stop button (tap to finish; it also stops on a pause). Transcribing: a
 * spinner and "Transcribing…". TalkBack hears the state change.
 */
@Composable
fun VoiceBar(
    state: VoiceState,
    level: Float,
    elapsedMs: Long,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    AskBarFrame(modifier) {
        IconButton(onClick = onCancel, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = "Cancel voice note", tint = Muted)
        }
        AnimatedContent(
            targetState = state == VoiceState.Transcribing,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            transitionSpec = { fadeIn(Motion.enter()) togetherWith fadeOut(Motion.exit()) },
            label = "voiceBar",
        ) { transcribing ->
            if (transcribing) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Accent, strokeWidth = 2.dp)
                    Text("Transcribing…", style = MaterialTheme.typography.bodyLarge, color = Ink)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LevelMeter(level)
                    Text(
                        text = "Listening… ${clipTime(elapsedMs)} / ${clipTime(MAX_CLIP_MS.toLong())}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Muted,
                    )
                }
            }
        }
        StopButton(
            enabled = state == VoiceState.Listening,
            level = level,
            onClick = {
                haptics.confirm()
                onStop()
            },
        )
    }
}

@Composable
private fun LevelMeter(level: Float) {
    val shown by animateFloatAsState(level.coerceIn(0f, 1f), Motion.standard(Motion.SHORT), label = "level")
    Row(
        modifier = Modifier.height(24.dp).semantics { contentDescription = "Sound level" },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BAR_WEIGHTS.forEach { weight ->
            Box(
                Modifier
                    .width(4.dp)
                    .height(24.dp)
                    .graphicsLayer {
                        // At least a dot, up to the full height with the level.
                        scaleY = (0.18f + 0.82f * shown * weight).coerceIn(0.18f, 1f)
                    }
                    .clip(RoundedCornerShape(2.dp))
                    .background(Accent),
            )
        }
    }
}

/** The violet stop button, with a halo that breathes and grows with the voice. Still with "Remove animations". */
@Composable
private fun StopButton(enabled: Boolean, level: Float, onClick: () -> Unit) {
    val reduce = LocalReduceMotion.current
    val pulse = rememberInfiniteTransition(label = "pulse")
    val breath by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(tween(900, easing = Motion.Standard), RepeatMode.Reverse),
        label = "breath",
    )
    val loud by animateFloatAsState(level.coerceIn(0f, 1f), Motion.standard(Motion.SHORT), label = "loud")
    val source = rememberPressSource()
    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
        if (enabled) {
            Box(
                Modifier
                    .size(48.dp)
                    .graphicsLayer {
                        val s = if (reduce) 1.1f else breath + 0.25f * loud
                        scaleX = s
                        scaleY = s
                        alpha = 0.55f
                    }
                    .clip(CircleShape)
                    .background(SoftViolet),
            )
        }
        IconButton(
            onClick = onClick,
            enabled = enabled,
            interactionSource = source,
            modifier = Modifier.pressScale(source, PRESS_SCALE_SMALL).size(48.dp),
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = Violet,
                contentColor = OnViolet,
                disabledContainerColor = Violet.copy(alpha = 0.5f),
                disabledContentColor = OnViolet,
            ),
        ) {
            Icon(painterResource(R.drawable.ic_stop), contentDescription = "Stop and send")
        }
    }
}
