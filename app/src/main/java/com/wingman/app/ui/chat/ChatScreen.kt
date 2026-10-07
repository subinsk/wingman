package com.wingman.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.ui.components.ASK_PLACEHOLDER
import com.wingman.app.ui.components.AskBar
import com.wingman.app.ui.components.NO_MODEL_PLACEHOLDER
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.PillKind
import com.wingman.app.ui.components.WingmanAvatar
import com.wingman.app.ui.components.WingmanTopBar
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Ink

@Composable
fun ChatScreen(
    onBack: () -> Unit,
    onAddByHand: () -> Unit,
    onOpenSettings: () -> Unit,
    focusInput: Boolean = false,
    onInputFocused: () -> Unit = {},
    viewModel: ChatViewModel = hiltViewModel(),
) {
    val aiReady by viewModel.aiReady.collectAsStateWithLifecycle()
    var draft by rememberSaveable { mutableStateOf("") }
    val inputFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // [focusInput]: the widget's "+" asked for the input bar (it's per back-stack entry, see the NavHost).
    // Consumed once handled (not before: consuming flips the key and would cancel this effect), so returning
    // to this screen later doesn't focus it again. Without a model the bar is disabled and can't take focus;
    // "Add by hand" is right there instead.
    val currentOnInputFocused by rememberUpdatedState(onInputFocused)
    LaunchedEffect(focusInput) {
        if (!focusInput) return@LaunchedEffect
        if (aiReady) {
            withFrameNanos { } // the bottom bar is subcomposed at layout; let it attach first
            inputFocus.requestFocus()
            keyboard?.show()
        }
        currentOnInputFocused()
    }
    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        onPauseOrDispose { }
    }

    Scaffold(
        containerColor = Ground,
        topBar = {
            WingmanTopBar(
                title = "Wingman",
                subtitle = "Runs on your phone",
                showAvatar = true,
                onBack = onBack,
            )
        },
        bottomBar = {
            AskBar(
                value = draft,
                onValueChange = { draft = it },
                onSend = { /* M4: parse the sentence and show the confirmation card. */ },
                enabled = aiReady,
                placeholder = if (aiReady) ASK_PLACEHOLDER else NO_MODEL_PLACEHOLDER,
                focusRequester = inputFocus,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 18.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (aiReady) {
                WingmanBubble("Tell me what's coming up, like \"pay rent on the 5th every month\".")
            } else {
                WingmanBubble(
                    "I need my brain first. Import the AI model in Settings and I'll turn " +
                        "sentences into tasks. Until then, you can add tasks by hand.",
                )
                Row(
                    modifier = Modifier.padding(start = 40.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillButton(text = "Add by hand", onClick = onAddByHand)
                    PillButton(text = "Settings", onClick = onOpenSettings, kind = PillKind.Outline)
                }
            }
        }
    }
}

@Composable
private fun WingmanBubble(text: String) {
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WingmanAvatar(size = 32.dp)
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = Ink,
            modifier = Modifier
                .widthIn(max = 280.dp)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 6.dp))
                .background(Color.White)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}
