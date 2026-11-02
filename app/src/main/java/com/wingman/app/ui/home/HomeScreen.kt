package com.wingman.app.ui.home

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.R
import com.wingman.app.ai.QueryFilter
import com.wingman.app.ui.components.ASK_PLACEHOLDER
import com.wingman.app.ui.components.AskBar
import com.wingman.app.ui.components.AskBarLauncher
import com.wingman.app.ui.components.CompleteCircle
import com.wingman.app.ui.components.EmptyState
import com.wingman.app.ui.components.LocalAppMessages
import com.wingman.app.ui.components.ModelStatus
import com.wingman.app.ui.components.STUCK_TEXT
import com.wingman.app.ui.components.WAKING_TEXT
import com.wingman.app.ui.components.NO_MODEL_PLACEHOLDER
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.PillKind
import com.wingman.app.ui.components.SkeletonBlock
import com.wingman.app.ui.components.SkeletonColumn
import com.wingman.app.ui.components.SkeletonRowsCard
import com.wingman.app.ui.components.WingmanAvatar
import com.wingman.app.ui.components.WingmanSnackbarHost
import com.wingman.app.ui.components.completeHoldMs
import com.wingman.app.ui.motion.LocalReduceMotion
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.motion.rememberEntranceState
import com.wingman.app.ui.motion.rememberHaptics
import com.wingman.app.ui.motion.staggeredEntrance
import com.wingman.app.ui.tasks.TaskRowUi
import com.wingman.app.ui.theme.Accent
import com.wingman.app.ui.theme.CardSurface
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Hairline
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.LocalWingmanColors
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.OnVioletSoft
import com.wingman.app.ui.theme.Overdue
import com.wingman.app.ui.theme.SoftViolet
import com.wingman.app.ui.theme.Sunny
import com.wingman.app.ui.theme.Violet
import com.wingman.app.ui.theme.VioletPressed
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    onOpenChat: () -> Unit,
    onAsk: (String) -> Unit,
    onAskQuery: (String, QueryFilter) -> Unit,
    onOpenSettings: () -> Unit,
    /** The mic: Chat, listening straight away. */
    onVoice: () -> Unit,
    onSeeAll: () -> Unit,
    onAddTask: () -> Unit,
    onAddBill: () -> Unit,
    /** A "Wingman noticed" card's Edit: the task form, prefilled, which claims the card when saved. */
    onEditSuggestion: (SuggestionEdit) -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val scope = rememberCoroutineScope()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val modelStatus by viewModel.modelStatus.collectAsStateWithLifecycle()
    val noticed by viewModel.noticed.collectAsStateWithLifecycle()
    var expandedNotice by rememberSaveable { mutableStateOf<Long?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val holdMs = completeHoldMs()
    val context = LocalContext.current
    val permissions = viewModel.permissions
    val notificationPrompt = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.onResume()
    }
    val turnOnNotifications: () -> Unit = {
        val activity = context.findActivity()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            activity != null && !permissions.shouldOpenSettingsInstead(activity)
        ) {
            permissions.markAskedForNotifications()
            notificationPrompt.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            context.startActivitySafely(permissions.notificationSettingsIntent())
        }
    }
    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        onPauseOrDispose { }
    }
    val entrance = rememberEntranceState()
    if (state.loaded) entrance.start()

    Scaffold(
        containerColor = Ground,
        topBar = {
            HomeHeader(
                greeting = state.greeting,
                dateLabel = state.dateLabel,
                onOpenSettings = onOpenSettings,
                avatarModifier = Modifier.staggeredEntrance(entrance, 0),
            )
        },
        snackbarHost = { WingmanSnackbarHost(LocalAppMessages.current.hostState) },
        bottomBar = {
            // With the model, a real field: sending opens Chat with the sentence. Without, a tap opens Chat,
            // which explains what's missing and offers the form.
            if (state.aiReady) {
                AskBar(
                    value = draft,
                    onValueChange = { draft = it },
                    onSend = {
                        onAsk(draft.trim())
                        draft = ""
                    },
                    placeholder = ASK_PLACEHOLDER,
                    onMic = onVoice,
                )
            } else {
                AskBarLauncher(onClick = onOpenChat, placeholder = NO_MODEL_PLACEHOLDER)
            }
        },
    ) { innerPadding ->
        AnimatedContent(
            targetState = state.loaded,
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            transitionSpec = { fadeIn(Motion.enter(Motion.MEDIUM)) togetherWith fadeOut(Motion.exit()) },
            label = "homeLoad",
        ) { loaded ->
            if (!loaded) {
                HomeSkeleton()
                return@AnimatedContent
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 20.dp),
            ) {
                // Only shown when something stops reminders from arriving; re-checked on every resume.
                if (state.notificationsOff) {
                    item(key = "notice-notifications") {
                        NoticeCard(
                            text = "Turn on notifications so I can actually remind you.",
                            button = "Turn on",
                            onClick = turnOnNotifications,
                            modifier = Modifier.animateItem().padding(bottom = 16.dp),
                        )
                    }
                }
                if (state.exactAlarmsOff) {
                    item(key = "notice-exact") {
                        NoticeCard(
                            text = "Exact alarms are off, so reminders can be up to 10 minutes late, or later " +
                                "while the phone sleeps. Let me use them?",
                            button = "Allow",
                            onClick = { context.startActivitySafely(permissions.exactAlarmSettingsIntent()) },
                            modifier = Modifier.animateItem().padding(bottom = 16.dp),
                        )
                    }
                }
                if (modelStatus != ModelStatus.QUIET) {
                    item(key = "model-status") {
                        ModelStatusCard(modelStatus, Modifier.animateItem().padding(bottom = 16.dp))
                    }
                }
                item(key = "briefing") {
                    BriefingCard(
                        lines = state.briefing,
                        status = state.status,
                        remindLabel = state.remindLabel,
                        onComplete = { id, updatedAt -> viewModel.complete(id, updatedAt) },
                        onRemind = viewModel::remindTonight,
                        modifier = Modifier
                            .animateItem()
                            .staggeredEntrance(entrance, 1)
                            .padding(bottom = 16.dp),
                    )
                }
                // "Wingman noticed" (v3/v4): only when there's something; cards fade in and out as they come and go.
                if (noticed.isNotEmpty()) {
                    noticedSection(
                        rows = noticed,
                        expanded = expandedNotice,
                        onToggle = { id -> expandedNotice = if (expandedNotice == id) null else id },
                        onAdd = { viewModel.addSuggestion(it.id) },
                        onDismiss = { viewModel.dismissSuggestion(it.id) },
                        onEdit = { row -> scope.launch { viewModel.suggestionEdit(row.id)?.let(onEditSuggestion) } },
                        entrance = { index -> Modifier.staggeredEntrance(entrance, index) },
                    )
                }
                if (state.nothingOpen) {
                    item(key = "empty") {
                        EmptyState(
                            title = "Your plate's empty",
                            body = "Bills, renewals, that call you keep putting off. Tell me and I'll do the " +
                                "remembering.",
                            action = "Add a task",
                            onAction = onAddTask,
                            modifier = Modifier.animateItem().staggeredEntrance(entrance, 2),
                        )
                    }
                } else {
                    upNextSection(
                        tasks = state.upNext,
                        pending = pending,
                        onSeeAll = onSeeAll,
                        onComplete = { id, updatedAt -> viewModel.complete(id, updatedAt, holdMs) },
                        entranceIndex = 2,
                    ) { index ->
                        Modifier.staggeredEntrance(entrance, index)
                    }
                }
                // Question chips (Home.html). Both questions are answered in code (the week's list, and v3's history
                // search), so they work without the model.
                item(key = "chips") {
                    FlowRow(
                        modifier = Modifier.animateItem().staggeredEntrance(entrance, 3).padding(top = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        QuestionChip(WEEK_QUESTION) { onAskQuery(WEEK_QUESTION, QueryFilter.DUE_THIS_WEEK) }
                        // Answered from the completion history (v3), no model needed.
                        QuestionChip(MEMORY_QUESTION) { onAsk(MEMORY_QUESTION) }
                        // General chat (needs the model): routed to the chat model like any question.
                        if (state.aiReady) QuestionChip(CHAT_EXAMPLE) { onAsk(CHAT_EXAMPLE) }
                        QuestionChip("Add a bill", onAddBill)
                        QuestionChip("Add a task", onAddTask)
                    }
                }
            }
        }
    }
}

private const val WEEK_QUESTION = "What's due this week?"
private const val MEMORY_QUESTION = "When did I last pay electricity?"
private const val CHAT_EXAMPLE = "Explain SIP vs FD"

@Composable
private fun QuestionChip(text: String, onClick: () -> Unit) {
    PillButton(
        text = text,
        onClick = onClick,
        kind = PillKind.Outline,
        height = 40.dp,
        textStyle = MaterialTheme.typography.bodyMedium,
    )
}

/** The briefing card, the Up next card and the chips as shimmering blocks, before the first read. */
@Composable
private fun HomeSkeleton() {
    val c = LocalWingmanColors.current
    SkeletonColumn(Modifier.fillMaxSize().padding(start = 16.dp, top = 4.dp, end = 16.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(c.violet.copy(alpha = if (c.isDark) 0.35f else 0.18f))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SkeletonBlock(Modifier.fillMaxWidth(0.75f), height = 26.dp)
            repeat(3) { SkeletonBlock(Modifier.fillMaxWidth(0.55f + it * 0.1f), height = 14.dp) }
            SkeletonBlock(width = 160.dp, height = 40.dp, shape = CircleShape)
        }
        SkeletonRowsCard(rows = 3)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SkeletonBlock(width = 150.dp, height = 40.dp, shape = CircleShape)
            SkeletonBlock(width = 90.dp, height = 40.dp, shape = CircleShape)
        }
    }
}

@Composable
private fun HomeHeader(
    greeting: String,
    dateLabel: String,
    onOpenSettings: () -> Unit,
    avatarModifier: Modifier = Modifier,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Ground)
            .statusBarsPadding()
            .padding(start = 20.dp, top = 16.dp, end = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SplashHandoffAvatar(avatarModifier)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                greeting,
                style = MaterialTheme.typography.titleLarge,
                color = Ink,
                modifier = Modifier.semantics { heading() },
            )
            Text(dateLabel, style = MaterialTheme.typography.bodyMedium, color = Muted)
        }
        IconButton(onClick = onOpenSettings) {
            Icon(painterResource(R.drawable.ic_menu), contentDescription = "Settings", tint = Ink)
        }
    }
}

/**
 * The header avatar on a cold start: it grows in as the splash's head shrinks away, so Wingman's face carries
 * over from the splash to Home (the brief branded moment). Plays once per Home instance; instant with "Remove
 * animations".
 */
@Composable
private fun SplashHandoffAvatar(modifier: Modifier) {
    val reduce = LocalReduceMotion.current
    var played by rememberSaveable { mutableStateOf(false) }
    val scale = remember { Animatable(if (played || reduce) 1f else 0.4f) }
    LaunchedEffect(Unit) {
        if (!played) {
            scale.animateTo(1f, Motion.enterSpring())
            played = true
        }
    }
    WingmanAvatar(
        size = 48.dp,
        ring = true,
        modifier = modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        },
    )
}

@Composable
private fun BriefingCard(
    lines: List<BriefingLine>,
    status: String,
    remindLabel: String,
    onComplete: (Long, Long) -> Unit,
    onRemind: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Violet)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // "2 things need you": the number rolls when it changes.
            AnimatedCount(text = status, color = OnVioletSoft)
            AnimatedContent(
                targetState = lines.isEmpty(),
                transitionSpec = { fadeIn(Motion.enter()) togetherWith fadeOut(Motion.exit()) },
                label = "headline",
            ) { empty ->
                Text(
                    text = if (empty) "Nothing needs you today." else "I've got your back today.",
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    modifier = Modifier.semantics { heading() },
                )
            }
        }
        // The lines cross-fade when the top three change (one was done, a new one moved up).
        AnimatedContent(
            targetState = lines,
            contentKey = { list -> list.map { it.taskId to it.text } },
            transitionSpec = {
                (fadeIn(Motion.enter()) + slideInVertically(Motion.enter()) { it / 6 }) togetherWith
                    fadeOut(Motion.exit())
            },
            label = "briefingLines",
        ) { shown ->
            if (shown.isEmpty()) {
                Text(
                    text = "Tell me what's coming up and I'll keep track of it.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = OnVioletSoft,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    shown.forEach { line ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(Sunny))
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.bodyLarge,
                                color = OnVioletSoft,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        if (lines.isNotEmpty()) {
            // The one action that matters right now, and a way to put it off until tonight.
            val top = lines.first()
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PillButton(
                    text = "Mark done: ${top.title}",
                    onClick = {
                        haptics.confirm()
                        onComplete(top.taskId, top.updatedAt)
                    },
                    kind = PillKind.Sunny,
                    height = 44.dp,
                )
                PillButton(
                    text = remindLabel,
                    onClick = { onRemind(top.taskId) },
                    kind = PillKind.OnViolet,
                    height = 44.dp,
                )
            }
        }
    }
}

/** A short status line whose change slides: up when the leading number grows, down when it shrinks. */
@Composable
private fun AnimatedCount(text: String, color: Color) {
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            val up = (targetState.leadingNumber() ?: 0) >= (initialState.leadingNumber() ?: 0)
            val sign = if (up) 1 else -1
            (slideInVertically(Motion.enter()) { sign * it } + fadeIn(Motion.enter())) togetherWith
                (slideOutVertically(Motion.exit()) { -sign * it } + fadeOut(Motion.exit()))
        },
        label = "count",
    ) { shown ->
        Text(text = shown, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

private fun String.leadingNumber(): Int? = takeWhile(Char::isDigit).toIntOrNull()

/**
 * "Up next" as lazy items (header, one item per row, bottom edge) that together look like one card, so rows
 * can move with `animateItem()` when the order changes and collapse out when one is done.
 */
private fun androidx.compose.foundation.lazy.LazyListScope.upNextSection(
    tasks: List<TaskRowUi>,
    pending: Map<Long, Long>,
    onSeeAll: () -> Unit,
    onComplete: (Long, Long) -> Unit,
    entranceIndex: Int,
    entrance: (Int) -> Modifier,
) {
    item(key = "upnext-top") {
        CardSegment(Modifier.animateItem().then(entrance(entranceIndex)), top = true) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Up next",
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                // Plain text link, flush with the row dates below; 48dp tall for the touch target.
                Text(
                    text = "See all",
                    style = MaterialTheme.typography.labelLarge,
                    color = Accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = onSeeAll)
                        .defaultMinSize(minHeight = 48.dp)
                        .padding(vertical = 14.dp),
                )
            }
            if (tasks.isEmpty()) {
                Text(
                    text = "Nothing else lined up.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Muted,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
            }
        }
    }
    items(tasks, key = { "up-${it.id}" }) { task ->
        CardSegment(Modifier.animateItem(placementSpec = Motion.itemPlacement).then(entrance(entranceIndex))) {
            if (task.id != tasks.first().id) HorizontalDivider(thickness = 1.dp, color = Hairline)
            UpNextRow(
                task = task,
                completing = pending[task.id] == task.updatedAt,
                onComplete = { onComplete(task.id, task.updatedAt) },
            )
        }
    }
    item(key = "upnext-bottom") {
        CardSegment(Modifier.animateItem().then(entrance(entranceIndex)), bottom = true) {
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** "Wingman noticed" as lazy items drawn as one card (like Up next), so cards can animate in and out. */
private fun androidx.compose.foundation.lazy.LazyListScope.noticedSection(
    rows: List<NoticedRowUi>,
    expanded: Long?,
    onToggle: (Long) -> Unit,
    onAdd: (NoticedRowUi) -> Unit,
    onDismiss: (NoticedRowUi) -> Unit,
    onEdit: (NoticedRowUi) -> Unit,
    entrance: (Int) -> Modifier,
) {
    item(key = "noticed-top") {
        CardSegment(Modifier.animateItem().then(entrance(2)), top = true) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Wingman noticed",
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                // How many are waiting, as a small soft badge.
                Text(
                    text = rows.size.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = VioletPressed,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(SoftViolet)
                        .padding(horizontal = 10.dp, vertical = 2.dp)
                        .semantics { contentDescription = "${rows.size} waiting" },
                )
            }
        }
    }
    items(rows, key = { "noticed-${it.id}" }) { row ->
        CardSegment(
            Modifier
                .animateItem(fadeInSpec = Motion.enter(), placementSpec = Motion.itemPlacement, fadeOutSpec = Motion.exit(Motion.MEDIUM))
                .then(entrance(2)),
        ) {
            if (row.id != rows.first().id) HorizontalDivider(thickness = 1.dp, color = Hairline)
            NoticedRowView(
                row = row,
                expanded = expanded == row.id,
                onToggle = { onToggle(row.id) },
                onAdd = { onAdd(row) },
                onDismiss = { onDismiss(row) },
                onEdit = { onEdit(row) },
            )
        }
    }
    item(key = "noticed-bottom") {
        CardSegment(Modifier.animateItem().then(entrance(2)).padding(bottom = 16.dp), bottom = true) {
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** A horizontal slice of a card: rounded on top and/or bottom. */
@Composable
private fun LazyItemScope.CardSegment(
    modifier: Modifier = Modifier,
    top: Boolean = false,
    bottom: Boolean = false,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(
        topStart = if (top) 20.dp else 0.dp,
        topEnd = if (top) 20.dp else 0.dp,
        bottomStart = if (bottom) 20.dp else 0.dp,
        bottomEnd = if (bottom) 20.dp else 0.dp,
    )
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CardSurface)
            .padding(horizontal = 16.dp),
    ) { content() }
}

@Composable
private fun UpNextRow(task: TaskRowUi, completing: Boolean, onComplete: () -> Unit) {
    val titleColor by animateColorAsState(
        if (completing) Muted else Ink,
        Motion.standard(Motion.SHORT),
        label = "title",
    )
    val large = LocalDensity.current.fontScale >= LARGE_FONT
    Row(
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CompleteCircle(
            title = task.title,
            onComplete = onComplete,
            overdue = task.label.isOverdue,
            checked = completing,
        )
        val title = @Composable { modifier: Modifier ->
            Text(
                text = task.title,
                style = MaterialTheme.typography.titleSmall,
                color = titleColor,
                textDecoration = if (completing) TextDecoration.LineThrough else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = modifier,
            )
        }
        val label = @Composable {
            Text(
                text = task.label.text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (task.label.isOverdue) Overdue else Muted,
            )
        }
        // "At DMart · when you arrive" under the title, for a location reminder (v3).
        val place = @Composable {
            task.place?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = Muted,
                    maxLines = if (large) 4 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // With very large text the date goes under the title instead of squeezing it.
        if (large) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                title(Modifier)
                place()
                label()
            }
        } else if (task.place != null) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                title(Modifier)
                place()
            }
            label()
        } else {
            title(Modifier.weight(1f))
            label()
        }
    }
}

/** Font scale from which rows stack the date under the title. */
internal const val LARGE_FONT = 1.5f

/** "Waking up Wingman…" with an indeterminate bar while the model loads; the stuck notice if it's lost. */
@Composable
private fun ModelStatusCard(status: ModelStatus, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(SoftViolet)
            .padding(16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            WingmanAvatar(size = 32.dp)
            Text(
                text = if (status == ModelStatus.WAKING) WAKING_TEXT else STUCK_TEXT,
                style = MaterialTheme.typography.bodyMedium,
                color = Ink,
                modifier = Modifier.weight(1f),
            )
        }
        if (status == ModelStatus.WAKING) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().clip(CircleShape),
                color = Accent,
                trackColor = CardSurface,
            )
        }
    }
}

/** A small soft-violet card with one action, for things that stop reminders from working. */
@Composable
private fun NoticeCard(text: String, button: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(SoftViolet)
            .padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = Ink,
            modifier = Modifier.weight(1f),
        )
        PillButton(text = button, onClick = onClick, height = 40.dp, textStyle = MaterialTheme.typography.labelMedium)
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/** Settings screens differ between Android builds; never crash over one that's missing. */
private fun Context.startActivitySafely(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: android.content.ActivityNotFoundException) {
        startActivity(
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(android.net.Uri.parse("package:$packageName")),
        )
    }
}
