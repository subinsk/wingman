package com.wingman.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.theme.LocalWingmanColors
import kotlinx.coroutines.delay

/**
 * Wingman's snackbar: ink (deep violet at night) with a sunny action ("Undo"). It slides up and fades in, and
 * slides down when it goes. Like Material's host, it dismisses itself after the duration (longer when
 * accessibility services ask for it) and is announced politely by TalkBack.
 */
@Composable
fun WingmanSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    val current = state.currentSnackbarData
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(current) {
        if (current != null) {
            delay(current.visuals.duration.toMillis(current.visuals.actionLabel != null, accessibility))
            current.dismiss()
        }
    }
    val colors = LocalWingmanColors.current
    AnimatedContent(
        targetState = current,
        modifier = modifier,
        contentAlignment = Alignment.BottomCenter,
        transitionSpec = {
            (slideInVertically(Motion.enter()) { it / 2 } + fadeIn(Motion.enter())) togetherWith
                (slideOutVertically(Motion.exit()) { it / 2 } + fadeOut(Motion.exit()))
        },
        label = "snackbar",
    ) { data ->
        if (data == null) {
            Box(Modifier)
        } else {
            Snackbar(
                snackbarData = data,
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        dismiss { data.dismiss(); true }
                    },
                shape = RoundedCornerShape(16.dp),
                containerColor = colors.snackbar,
                contentColor = colors.onSnackbar,
                actionColor = colors.sunny,
            )
        }
    }
}

private fun SnackbarDuration.toMillis(hasAction: Boolean, accessibility: AccessibilityManager?): Long {
    val original = when (this) {
        SnackbarDuration.Indefinite -> Long.MAX_VALUE
        SnackbarDuration.Long -> 10_000L
        SnackbarDuration.Short -> 4_000L
    }
    return accessibility?.calculateRecommendedTimeoutMillis(
        original,
        containsIcons = true,
        containsText = true,
        containsControls = hasAction,
    ) ?: original
}
