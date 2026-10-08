package com.wingman.app.ui.lock

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.WingmanAvatar
import com.wingman.app.ui.motion.LocalReduceMotion
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.Overdue

/**
 * Shown instead of the app while the app lock is on (v2): Wingman's face, "Wingman is locked" and Unlock (the
 * fingerprint or PIN prompt). [error] is the prompt's own message after a failure (too many tries, …).
 */
@Composable
fun LockScreen(error: String?, onUnlock: () -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(onBack = onBack)
    val reduce = LocalReduceMotion.current
    val pop = remember { Animatable(if (reduce) 1f else 0.8f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, Motion.enterSpring()) }
    Column(
        modifier = modifier
            .fillMaxSize()
            // Belt and braces: nothing underneath can be reached through the lock screen, even mid-transition.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        // After the lock screen's own buttons have had the event: swallow whatever is left.
                        awaitPointerEvent(PointerEventPass.Final).changes.forEach { it.consume() }
                    }
                }
            }
            .background(Ground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        WingmanAvatar(
            size = 112.dp,
            ring = true,
            modifier = Modifier.graphicsLayer {
                scaleX = pop.value
                scaleY = pop.value
            },
        )
        Text(
            text = "Wingman is locked",
            style = MaterialTheme.typography.headlineMedium,
            color = Ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp).semantics { heading() },
        )
        Text(
            text = "Your tasks are safe. Unlock with your fingerprint or PIN to carry on.",
            style = MaterialTheme.typography.bodyLarge,
            color = Muted,
            textAlign = TextAlign.Center,
        )
        PillButton(text = "Unlock", onClick = onUnlock, modifier = Modifier.padding(top = 12.dp))
        AnimatedVisibility(visible = error != null, enter = fadeIn(Motion.enter()), exit = fadeOut(Motion.exit())) {
            Text(
                text = error.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = Overdue,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}
