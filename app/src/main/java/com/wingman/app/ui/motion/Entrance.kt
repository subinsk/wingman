package com.wingman.app.ui.motion

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * The first-load entrance of a screen's cards: each fades in and rises [Motion.RISE_DP], [Motion.STAGGER]
 * after the one before. Starts when [start] is called (the first real data). Cards composed later (scrolled
 * into view, or added by a change) just appear, so the screen only "arrives" once. It also only plays once per
 * screen instance: coming back to a screen doesn't replay it.
 */
@Stable
class EntranceState internal constructor(private var startedAt: Long) {
    internal val started: Boolean get() = startedAt != NOT_STARTED

    /** Whether a card first composed now should animate. */
    internal fun shouldPlay(): Boolean =
        startedAt >= 0 && MotionRules.shouldEnter(SystemClock.uptimeMillis() - startedAt)

    fun start() {
        if (startedAt == NOT_STARTED) startedAt = SystemClock.uptimeMillis()
    }

    internal companion object {
        const val NOT_STARTED = -1L

        /** Restored after navigating back or a configuration change: it already played. */
        const val PLAYED = -2L

        val Saver = Saver<EntranceState, Boolean>(
            save = { it.started },
            restore = { played -> EntranceState(if (played) PLAYED else NOT_STARTED) },
        )
    }
}

@Composable
fun rememberEntranceState(): EntranceState =
    rememberSaveable(saver = EntranceState.Saver) { EntranceState(EntranceState.NOT_STARTED) }

/** Card [index] of the screen's entrance (see [EntranceState]). */
fun Modifier.staggeredEntrance(state: EntranceState, index: Int): Modifier = composed {
    val reduce = LocalReduceMotion.current
    val rise = with(LocalDensity.current) { Motion.RISE_DP.dp.toPx() }
    // Decided once, when the card is first composed.
    val play = remember { !reduce && state.shouldPlay() }
    if (!play) return@composed this
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, Motion.enter(Motion.MEDIUM, delay = MotionRules.staggerDelay(index)))
    }
    graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * rise
    }
}
