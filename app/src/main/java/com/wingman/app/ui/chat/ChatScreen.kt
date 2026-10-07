package com.wingman.app.ui.chat

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.R
import com.wingman.app.ui.components.ASK_PLACEHOLDER
import com.wingman.app.ui.components.AskBar
import com.wingman.app.ui.components.NO_MODEL_PLACEHOLDER
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.PillKind
import com.wingman.app.ui.components.WingmanAvatar
import com.wingman.app.ui.components.WingmanSnackbarHost
import com.wingman.app.ui.components.WingmanTopBar
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Hairline
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.Overdue
import com.wingman.app.ui.theme.Violet
import com.wingman.app.ui.theme.VioletPressed
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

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
    viewModel: ChatViewModel = hiltViewModel(),
) {
    val aiReady by viewModel.aiReady.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    var draft by rememberSaveable { mutableStateOf("") }
    val inputFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val snackbarHostState = remember { SnackbarHostState() }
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
    LaunchedEffect(viewModel, snackbarHostState) {
        coroutineScope {
            viewModel.events.collect { event ->
                when (event) {
                    is ChatEvent.OpenForm -> currentOnOpenForm(event.form.encode(), event.sourceText, event.cardId)
                    is ChatEvent.OpenRawForm -> currentOnOpenRawForm(event.text)
                    is ChatEvent.Completed -> {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        launch {
                            val result = snackbarHostState.showSnackbar(
                                message = event.event.message,
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Long,
                            )
                            if (result == SnackbarResult.ActionPerformed) viewModel.undo(event)
                        }
                    }
                }
            }
        }
    }

    val listState = rememberLazyListState()
    val itemCount = state.items.size + (if (state.thinking) 1 else 0)
    LaunchedEffect(itemCount) {
        if (itemCount > 0) listState.animateScrollToItem(itemCount) // +1 for the intro bubble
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
        snackbarHost = { WingmanSnackbarHost(snackbarHostState) },
        bottomBar = {
            AskBar(
                value = draft,
                onValueChange = { draft = it },
                onSend = {
                    viewModel.send(draft)
                    draft = ""
                },
                enabled = aiReady,
                sendEnabled = !state.thinking,
                placeholder = if (aiReady) ASK_PLACEHOLDER else NO_MODEL_PLACEHOLDER,
                focusRequester = inputFocus,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, top = 18.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "intro") {
                if (aiReady) {
                    WingmanBubble("Tell me what's coming up, like \"pay rent on the 5th every month\".")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
            items(state.items, key = { it.id }) { item ->
                when (item) {
                    is ChatItem.User -> UserBubble(item.text)
                    is ChatItem.Wingman -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        WingmanBubble(item.text)
                        item.formTitle?.let { title ->
                            PillButton(
                                text = "Open the form",
                                onClick = { onOpenRawForm(title) },
                                kind = PillKind.Outline,
                                height = 40.dp,
                                textStyle = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(start = 40.dp),
                            )
                        }
                    }
                    is ChatItem.Answer -> AnswerBubble(item.answer)
                    is ChatItem.Card -> ProposalCard(
                        item = item,
                        onConfirm = { viewModel.confirm(item.id) },
                        onEdit = { viewModel.edit(item.id) },
                        onCancel = { viewModel.cancel(item.id) },
                    )
                }
            }
            if (state.thinking) item(key = "typing") { TypingBubble() }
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
                .background(Color.White)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun UserBubble(text: String) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White,
            modifier = Modifier
                .widthIn(max = 270.dp)
                .clip(UserShape)
                .background(Violet)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun AnswerBubble(answer: QueryAnswer) {
    WingmanRow {
        Column(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(WingmanShape)
                .background(Color.White)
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

/** "Wingman is typing": three dots fading in turn. */
@Composable
private fun TypingBubble() {
    val transition = rememberInfiniteTransition(label = "typing")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1200), RepeatMode.Restart),
        label = "dots",
    )
    WingmanRow {
        Row(
            modifier = Modifier
                .clip(WingmanShape)
                .background(Color.White)
                .padding(horizontal = 18.dp, vertical = 17.dp)
                .semantics { contentDescription = "Wingman is thinking" },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            repeat(3) { index ->
                val lit = phase.toInt() == index
                Box(
                    Modifier
                        .size(8.dp)
                        .alpha(if (lit) 1f else 0.35f)
                        .clip(CircleShape)
                        .background(Violet),
                )
            }
        }
    }
}

/** The confirmation card from Chat.html, inside Wingman's reply flow (indented past the avatar). */
@Composable
private fun ProposalCard(
    item: ChatItem.Card,
    onConfirm: () -> Unit,
    onEdit: () -> Unit,
    onCancel: () -> Unit,
) {
    val status = item.status
    val open = status == CardStatus.Pending
    Column(
        modifier = Modifier
            .padding(start = 40.dp)
            .fillMaxWidth()
            .alpha(if (status == CardStatus.Cancelled) 0.6f else 1f)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White)
            .border(1.dp, Hairline, RoundedCornerShape(20.dp))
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
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(minHeight = 48.dp),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Overdue,
            contentColor = Color.White,
            disabledContainerColor = Overdue.copy(alpha = 0.5f),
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
