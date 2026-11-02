package com.wingman.app.ui.chat

import android.Manifest
import android.content.ClipData
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.R
import com.wingman.app.ui.components.ASK_PLACEHOLDER
import com.wingman.app.ui.components.AskBar
import com.wingman.app.ui.components.ChoiceChip
import com.wingman.app.ui.components.LocalAppMessages
import com.wingman.app.ui.components.ModelStatus
import com.wingman.app.ui.components.NO_MODEL_PLACEHOLDER
import com.wingman.app.ui.components.STUCK_TEXT
import com.wingman.app.ui.components.VoiceBar
import com.wingman.app.ui.components.WAKING_TEXT
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.PillKind
import com.wingman.app.ui.components.WingmanAvatar
import com.wingman.app.ui.components.WingmanSnackbarHost
import com.wingman.app.ui.components.WingmanTopBar
import com.wingman.app.ui.motion.LocalReduceMotion
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.motion.PRESS_SCALE_SMALL
import com.wingman.app.ui.motion.dotBounce
import com.wingman.app.ui.motion.pressScale
import com.wingman.app.ui.motion.rememberHaptics
import com.wingman.app.ui.motion.rememberPressSource
import com.wingman.app.ui.theme.Accent
import com.wingman.app.ui.theme.CardSurface
import com.wingman.app.ui.theme.Danger
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Hairline
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.OnViolet
import com.wingman.app.ui.theme.Overdue
import com.wingman.app.ui.theme.SoftViolet
import com.wingman.app.ui.theme.Violet
import com.wingman.app.voice.MicPermissionException
import androidx.compose.foundation.gestures.scrollBy
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import com.wingman.app.ui.theme.VioletPressed

/**
 * Chat.html: the user's sentences on the right, Wingman's replies on the left, with confirmation cards
 * inside Wingman's reply flow. [onOpenForm] opens the M1 form prefilled (an encoded TaskForm), [onOpenRawForm]
 * the form with just the raw sentence (fallback). [savedCard] is a card whose form was saved (from the NavHost).
 */
@Composable
fun ChatScreen(
    onBack: () -> Unit,
    onAddByHand: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenForm: (prefill: String, sourceText: String, cardId: Long) -> Unit,
    onOpenRawForm: (String) -> Unit,
    focusInput: Boolean = false,
    onInputFocused: () -> Unit = {},
    savedCard: Long? = null,
    onSavedCardHandled: () -> Unit = {},
    startVoice: Boolean = false,
    onVoiceStarted: () -> Unit = {},
    viewModel: ChatViewModel = hiltViewModel(),
) {
    val aiReady by viewModel.aiReady.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val modelStatus by viewModel.modelStatus.collectAsStateWithLifecycle()
    val haptics = rememberHaptics()
    val voice by viewModel.voice.collectAsStateWithLifecycle()
    val voiceProblem by viewModel.voiceFailure.collectAsStateWithLifecycle()
    val voiceLevel by viewModel.voiceLevel.collectAsStateWithLifecycle()
    val voiceElapsed by viewModel.voiceElapsed.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // RECORD_AUDIO on the first tap; a refusal turns into Wingman explaining, with a way to allow it.
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.startVoice() else viewModel.showVoiceFailure(voiceFailure(MicPermissionException()))
    }
    val requestVoice: () -> Unit = {
        if (viewModel.micPermitted()) viewModel.startVoice() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    val allowMic: () -> Unit = {
        val activity = context.findActivity()
        if (activity != null && activity.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            // Denied for good (or never asked from here): the app's settings page is the only way.
            context.openAppSettings()
        }
    }
    // Leaving the screen throws away a voice note in progress (the mic only works in the foreground anyway).
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.cancelVoice() }
    // Home's mic: listen as soon as Chat is up (once per request).
    val currentOnVoiceStarted by rememberUpdatedState(onVoiceStarted)
    LaunchedEffect(startVoice) {
        if (!startVoice) return@LaunchedEffect
        if (aiReady) requestVoice()
        currentOnVoiceStarted()
    }
    var draft by rememberSaveable { mutableStateOf("") }
    // The draft came from a voice note (until it's sent or cleared): the bar says to check it, the bubble says "from voice".
    var draftFromVoice by rememberSaveable { mutableStateOf(false) }
    val inputFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // A transcript lands in the input bar, focused with the cursor at the end, to check and send.
    LaunchedEffect(viewModel) {
        viewModel.transcripts.collect { text ->
            draft = text
            draftFromVoice = true
            withFrameNanos { } // the bar swaps back in from the voice bar first
            runCatching { inputFocus.requestFocus() }
            keyboard?.show()
        }
    }
    // The activity's snackbar (the same one Home and the list use), so "Consider it handled." looks the same.
    val messages = LocalAppMessages.current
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
    val currentOnSavedCardHandled by rememberUpdatedState(onSavedCardHandled)
    LaunchedEffect(savedCard) {
        if (savedCard == null) return@LaunchedEffect
        viewModel.onFormSaved(savedCard)
        currentOnSavedCardHandled()
    }
    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        onPauseOrDispose { }
    }
    val currentOnOpenForm by rememberUpdatedState(onOpenForm)
    val currentOnOpenRawForm by rememberUpdatedState(onOpenRawForm)
    LaunchedEffect(viewModel, messages) {
        viewModel.events.collect { event ->
            when (event) {
                is ChatEvent.OpenForm -> currentOnOpenForm(event.form.encode(), event.sourceText, event.cardId)
                is ChatEvent.OpenRawForm -> currentOnOpenRawForm(event.text)
                is ChatEvent.Completed -> messages.showUndo(event.event.message) { viewModel.undo(event) }
            }
        }
    }

    val listState = rememberLazyListState()
    val itemCount = state.items.size + (if (state.thinking) 1 else 0) + (if (voiceProblem != null) 1 else 0)
    LaunchedEffect(itemCount) {
        if (itemCount > 0) listState.animateScrollToItem(itemCount) // +1 for the intro bubble
    }
    // A chat reply grows as it streams: keep its end in view while the list is at the bottom.
    LaunchedEffect(listState) {
        snapshotFlow { (state.items.lastOrNull() as? ChatItem.Reply)?.takeIf { it.streaming }?.text?.length }
            .distinctUntilChanged()
            .collect { length ->
                if (length == null) return@collect
                val info = listState.layoutInfo
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: return@collect
                if (lastVisible >= info.totalItemsCount - 2) listState.scrollBy(STREAM_SCROLL_PX)
            }
    }

    Scaffold(
        containerColor = Ground,
        topBar = {
            WingmanTopBar(
                title = "Wingman",
                subtitle = "Runs on your phone",
                showAvatar = true,
                onBack = onBack,
                actions = {
                    if (aiReady) {
                        // Off by default: each message is routed. On: everything goes to the chat model.
                        ChoiceChip(
                            text = "Just chat",
                            selected = state.justChat,
                            onClick = { viewModel.setJustChat(!state.justChat) },
                            toggle = true,
                        )
                        IconButton(onClick = viewModel::newChat, enabled = !(state.thinking && !state.generating)) {
                            Icon(painterResource(R.drawable.ic_plus), contentDescription = "New chat", tint = Ink)
                        }
                    }
                },
            )
        },
        snackbarHost = { WingmanSnackbarHost(messages.hostState) },
        bottomBar = {
            // The voice bar slides in over the input bar while listening or transcribing.
            AnimatedContent(
                targetState = voice != VoiceState.Idle,
                transitionSpec = {
                    (fadeIn(Motion.enter()) + slideInVertically(Motion.enter()) { it / 3 }) togetherWith
                        fadeOut(Motion.exit())
                },
                label = "inputBar",
            ) { voiceOn ->
                if (voiceOn) {
                    VoiceBar(
                        state = voice,
                        level = voiceLevel,
                        elapsedMs = voiceElapsed,
                        onStop = viewModel::stopVoice,
                        onCancel = viewModel::cancelVoice,
                    )
                } else {
                    AskBar(
                        value = draft,
                        onValueChange = {
                            draft = it
                            if (it.isBlank()) draftFromVoice = false
                        },
                        onSend = {
                            viewModel.dismissVoiceFailure()
                            viewModel.send(draft, fromVoice = draftFromVoice)
                            draft = ""
                            draftFromVoice = false
                        },
                        hint = if (draftFromVoice && draft.isNotBlank()) "From voice, check it before sending." else null,
                        onMic = requestVoice,
                        micEnabled = aiReady && !state.busy,
                        enabled = aiReady,
                        sendEnabled = !state.busy,
                        onStop = if (state.generating) viewModel::stop else null,
                        placeholder = if (aiReady) ASK_PLACEHOLDER else NO_MODEL_PLACEHOLDER,
                        focusRequester = inputFocus,
                    )
                }
            }
        },
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, top = 18.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "intro") {
                if (aiReady && modelStatus == ModelStatus.STUCK) {
                    WingmanBubble(STUCK_TEXT)
                } else if (aiReady) {
                    WingmanBubble(CHAT_INTRO)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        WingmanBubble(
                            "I need my brain first. Import the AI model in Settings and I'll turn " +
                                "sentences into tasks. Until then, you can add tasks by hand.",
                        )
                        FlowRow(
                            modifier = Modifier.padding(start = 40.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PillButton(text = "Add by hand", onClick = onAddByHand)
                            PillButton(text = "Settings", onClick = onOpenSettings, kind = PillKind.Outline)
                        }
                    }
                }
            }
            items(state.items, key = { it.id }) { item ->
                val arrive = Modifier.animateItem(fadeInSpec = Motion.enter(), placementSpec = Motion.itemPlacement)
                when (item) {
                    is ChatItem.User -> Box(arrive) { UserBubble(item.text, fromVoice = item.fromVoice) }
                    is ChatItem.Wingman -> Column(arrive, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        WingmanBubble(item.text)
                        if (item.retry != null || item.formTitle != null || item.chatInstead != null) {
                            FlowRow(
                                modifier = Modifier.padding(start = 40.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (item.retry != null) {
                                    PillButton(
                                        text = "Try again",
                                        onClick = { viewModel.retry(item.id) },
                                        enabled = !state.busy,
                                        height = 40.dp,
                                        textStyle = MaterialTheme.typography.labelMedium,
                                    )
                                }
                                if (item.chatInstead != null) {
                                    PillButton(
                                        text = "Ask as a question instead",
                                        onClick = { viewModel.askAsChat(item.id) },
                                        enabled = !state.busy,
                                        kind = PillKind.Outline,
                                        height = 40.dp,
                                        textStyle = MaterialTheme.typography.labelMedium,
                                    )
                                }
                                item.formTitle?.let { title ->
                                    PillButton(
                                        text = "Open the form",
                                        onClick = { onOpenRawForm(title) },
                                        kind = PillKind.Outline,
                                        height = 40.dp,
                                        textStyle = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                        }
                    }
                    is ChatItem.Answer -> Box(arrive) { AnswerBubble(item.answer) }
                    is ChatItem.Reply -> ReplyBubble(
                        item = item,
                        busy = state.busy,
                        onMakeTask = { viewModel.makeTask(item.id) },
                        modifier = arrive,
                    )
                    is ChatItem.Notice -> NoticeLine(item.text, arrive)
                    is ChatItem.Card -> ProposalCard(
                        item = item,
                        onConfirm = {
                            if (item.proposal.isDestructive()) haptics.reject() else haptics.confirm()
                            viewModel.confirm(item.id)
                        },
                        onEdit = { viewModel.edit(item.id) },
                        onCancel = { viewModel.cancel(item.id) },
                        modifier = arrive,
                    )
                }
            }
            voiceProblem?.let { problem ->
                item(key = "voice-problem") {
                    Column(
                        modifier = Modifier.animateItem(fadeInSpec = Motion.enter(), fadeOutSpec = null),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WingmanBubble(problem.message)
                        FlowRow(
                            modifier = Modifier.padding(start = 40.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (problem.needsPermission) {
                                PillButton(text = "Allow the microphone", onClick = allowMic, height = 40.dp,
                                    textStyle = MaterialTheme.typography.labelMedium)
                            }
                            if (problem.retry) {
                                PillButton(text = "Try again", onClick = requestVoice, height = 40.dp,
                                    textStyle = MaterialTheme.typography.labelMedium, enabled = !state.busy)
                            }
                            PillButton(text = "Type instead", onClick = viewModel::dismissVoiceFailure,
                                kind = PillKind.Outline, height = 40.dp, textStyle = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            if (state.thinking) {
                item(key = "typing") {
                    TypingBubble(
                        waking = modelStatus == ModelStatus.WAKING,
                        // No fade-out: the reply takes its place straight away (a fading-out item lingered here while
                        // the list scrolled to the reply).
                        modifier = Modifier.animateItem(fadeInSpec = Motion.enter(), fadeOutSpec = null),
                    )
                }
            }
        }
    }
}

@Composable
private fun WingmanRow(content: @Composable () -> Unit) {
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WingmanAvatar(size = 32.dp)
        content()
    }
}

private val WingmanShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 6.dp)
private val UserShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 6.dp, bottomStart = 20.dp)

@Composable
private fun WingmanBubble(text: String) {
    WingmanRow {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = Ink,
            modifier = Modifier
                .widthIn(max = 280.dp)
                .clip(WingmanShape)
                .background(CardSurface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

/**
 * A general-chat reply: light markdown in a Wingman bubble, growing as it streams. Long-press for Copy (plain text).
 * When it's done, a "Make it a task" pill sends the user's message through the task pipeline instead.
 */
@Composable
private fun ReplyBubble(item: ChatItem.Reply, busy: Boolean, onMakeTask: () -> Unit, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WingmanRow {
            Box {
                Column(
                    modifier = Modifier
                        .widthIn(max = 300.dp)
                        .clip(WingmanShape)
                        .background(CardSurface)
                        .combinedClickable(onLongClickLabel = "Copy", onLongClick = { menu = true }, onClick = {})
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MarkdownText(item.text)
                    item.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Muted) }
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Copy", style = MaterialTheme.typography.bodyLarge) },
                        onClick = {
                            menu = false
                            val plain = Markdown.plainText(Markdown.parse(item.text))
                            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Wingman", plain))) }
                        },
                    )
                }
            }
        }
        if (!item.streaming && item.offerTask) {
            Row(Modifier.padding(start = 40.dp)) {
                PillButton(
                    text = "Make it a task",
                    onClick = onMakeTask,
                    enabled = !busy,
                    kind = PillKind.Outline,
                    height = 40.dp,
                    textStyle = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

/** A quiet centred line in the flow ("Older messages trimmed"). */
@Composable
private fun NoticeLine(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = Muted,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
    )
}

@Composable
private fun UserBubble(text: String, fromVoice: Boolean = false) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = OnViolet,
            modifier = Modifier
                .widthIn(max = 270.dp)
                .clip(UserShape)
                .background(Violet)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )
        if (fromVoice) {
            Row(
                modifier = Modifier.padding(top = 4.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(painterResource(R.drawable.ic_mic), contentDescription = null, tint = Muted, modifier = Modifier.size(14.dp))
                Text("from voice", style = MaterialTheme.typography.labelSmall, color = Muted)
            }
        }
    }
}

@Composable
private fun AnswerBubble(answer: QueryAnswer) {
    WingmanRow {
        Column(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(WingmanShape)
                .background(CardSurface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(answer.heading, style = MaterialTheme.typography.bodyLarge, color = Ink)
            answer.rows.forEach { row ->
                HorizontalDivider(thickness = 1.dp, color = Hairline, modifier = Modifier.padding(top = 8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = row.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = row.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (row.overdue) Overdue else Muted,
                    )
                }
            }
            answer.footer?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Muted,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

/**
 * "Wingman is thinking": three dots bouncing in turn in a Wingman bubble. While the model is still loading
 * ([waking]) it says "Waking up Wingman…" over an indeterminate bar instead. Still dots with "Remove animations".
 */
@Composable
private fun TypingBubble(waking: Boolean, modifier: Modifier = Modifier) {
    val reduce = LocalReduceMotion.current
    val accent = Accent
    Box(modifier) {
        WingmanRow {
            AnimatedContent(
                targetState = waking,
                transitionSpec = { fadeIn(Motion.enter()) togetherWith fadeOut(Motion.exit()) },
                label = "typing",
            ) { isWaking ->
                if (isWaking) {
                    Column(
                        modifier = Modifier
                            .widthIn(min = 200.dp, max = 280.dp)
                            .clip(WingmanShape)
                            .background(CardSurface)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(WAKING_TEXT, style = MaterialTheme.typography.bodyLarge, color = Ink)
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().clip(CircleShape),
                            color = accent,
                            trackColor = SoftViolet,
                        )
                    }
                } else {
                    BouncingDots(reduce, accent)
                }
            }
        }
    }
}

@Composable
private fun BouncingDots(reduce: Boolean, color: Color) {
    val transition = rememberInfiniteTransition(label = "dots")
    // One cycle: each dot rises and falls in turn, then a short rest.
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = DOTS_CYCLE_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    val lift = with(LocalDensity.current) { 5.dp.toPx() }
    Row(
        modifier = Modifier
            .clip(WingmanShape)
            .background(CardSurface)
            .padding(horizontal = 18.dp, vertical = 17.dp)
            .semantics { contentDescription = "Wingman is thinking" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(3) { index ->
            Box(
                Modifier
                    .size(8.dp)
                    .graphicsLayer {
                        val bounce = if (reduce) 0f else dotBounce(phase, index)
                        translationY = -bounce * lift
                        alpha = 0.45f + 0.55f * bounce
                    }
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}

private const val DOTS_CYCLE_MS = 1100

/** More than any one chunk adds; the list clamps it at the end. */
private const val STREAM_SCROLL_PX = 10_000f

/** The confirmation card from Chat.html, inside Wingman's reply flow (indented past the avatar). */
@Composable
private fun ProposalCard(
    item: ChatItem.Card,
    onConfirm: () -> Unit,
    onEdit: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = item.status
    val open = status == CardStatus.Pending
    // Springs in once, the first time the card shows (not again after scrolling back or rotating).
    val reduce = LocalReduceMotion.current
    var arrived by rememberSaveable(item.id) { mutableStateOf(false) }
    val pop = remember { Animatable(if (arrived || reduce) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!arrived) {
            pop.animateTo(1f, Motion.enterSpring())
            arrived = true
        }
    }
    val rise = with(LocalDensity.current) { 16.dp.toPx() }
    Column(
        modifier = modifier
            .graphicsLayer {
                val p = pop.value
                scaleX = 0.94f + 0.06f * p
                scaleY = 0.94f + 0.06f * p
                translationY = (1f - p) * rise
                alpha = p.coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(0f, 0f)
            }
            .padding(start = 40.dp)
            .fillMaxWidth()
            .alpha(if (status == CardStatus.Cancelled) 0.6f else 1f)
            .clip(RoundedCornerShape(20.dp))
            .background(CardSurface)
            .border(1.dp, Hairline, RoundedCornerShape(20.dp))
            .animateContentSize(Motion.standard())
            .padding(start = 18.dp, top = 18.dp, end = 18.dp, bottom = 16.dp),
    ) {
        when (val proposal = item.proposal) {
            is Proposal.Create -> CreateCardBody(proposal.card, onRowClick = if (open) onEdit else null)
            is Proposal.Change -> ChangeCardBody(proposal.card)
        }
        val isCreate = item.proposal is Proposal.Create
        when (status) {
            CardStatus.Pending, CardStatus.Working -> CardButtons(
                proposal = item.proposal,
                enabled = status == CardStatus.Pending,
                onConfirm = onConfirm,
                onEdit = onEdit,
                onCancel = onCancel,
            )
            CardStatus.Editing -> StatusLine("Open in the form…", color = Muted)
            is CardStatus.Done -> StatusLine(status.note, color = VioletPressed, check = true)
            CardStatus.Cancelled -> StatusLine("Cancelled. Nothing changed.", color = Muted)
            is CardStatus.Failed -> {
                StatusLine(status.note, color = Overdue)
                if (status.retry) {
                    CardButtons(
                        proposal = item.proposal,
                        enabled = true,
                        onConfirm = onConfirm,
                        onEdit = onEdit,
                        onCancel = onCancel,
                    )
                } else if (isCreate) {
                    FlowRow(
                        Modifier.padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PillButton(text = "Edit", onClick = onEdit, kind = PillKind.Outline)
                        PillButton(text = "Cancel", onClick = onCancel, kind = PillKind.Outline)
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.CreateCardBody(card: CreateCard, onRowClick: (() -> Unit)?) {
    Text(
        text = card.title,
        style = MaterialTheme.typography.headlineSmall,
        color = Ink,
        modifier = Modifier.padding(bottom = 8.dp),
    )
    card.rows.forEach { CardRowView(it, onRowClick) }
}

@Composable
private fun ColumnScope.ChangeCardBody(card: ChangeCard) {
    Text(
        text = card.question,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        color = Ink,
        modifier = Modifier.padding(bottom = if (card.detail != null || card.rows.isNotEmpty()) 6.dp else 0.dp),
    )
    card.detail?.let {
        Text(
            text = it,
            style = MaterialTheme.typography.bodyMedium,
            color = if (card.warn) Overdue else Muted,
            modifier = Modifier.padding(bottom = 6.dp),
        )
    }
    card.rows.forEach { CardRowView(it, onClick = null) }
}

@Composable
private fun CardRowView(row: CardRow, onClick: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = 1.dp, color = Hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier.clickable(role = Role.Button, onClickLabel = "Change", onClick = onClick)
                    } else {
                        Modifier
                    },
                )
                .defaultMinSize(minHeight = 48.dp)
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = row.label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Normal),
                color = Muted,
            )
            Text(
                text = row.value,
                style = MaterialTheme.typography.labelLarge,
                color = if (row.warn) Overdue else Ink,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CardButtons(
    proposal: Proposal,
    enabled: Boolean,
    onConfirm: () -> Unit,
    onEdit: () -> Unit,
    onCancel: () -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (proposal) {
            is Proposal.Create -> {
                PillButton(text = "Save task", onClick = onConfirm, enabled = enabled, modifier = Modifier.weight(1f))
                PillButton(text = "Edit", onClick = onEdit, enabled = enabled, kind = PillKind.Outline)
            }
            is Proposal.Change -> {
                val confirm = proposal.card.confirm
                if (proposal.card.destructive) {
                    DangerButton(confirm, onConfirm, enabled, Modifier.weight(1f))
                } else {
                    PillButton(text = confirm, onClick = onConfirm, enabled = enabled, modifier = Modifier.weight(1f))
                }
            }
        }
        PillButton(text = "Cancel", onClick = onCancel, enabled = enabled, kind = PillKind.Outline)
    }
}

/** A red pill for "Delete". */
@Composable
private fun DangerButton(text: String, onClick: () -> Unit, enabled: Boolean, modifier: Modifier) {
    val source = rememberPressSource()
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = source,
        modifier = modifier.pressScale(source, PRESS_SCALE_SMALL).defaultMinSize(minHeight = 48.dp),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Danger,
            contentColor = Color.White,
            disabledContainerColor = Danger.copy(alpha = 0.5f),
        ),
        contentPadding = PaddingValues(horizontal = 18.dp),
        elevation = null,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
private fun StatusLine(text: String, color: Color, check: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (check) Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Text(text = text, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = color)
    }
}

private fun Proposal.isDestructive(): Boolean = this is Proposal.Change && card.destructive

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

private fun Context.openAppSettings() {
    startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}
