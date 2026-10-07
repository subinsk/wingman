package com.wingman.app.ui.home

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.R
import com.wingman.app.ui.components.ASK_PLACEHOLDER
import com.wingman.app.ui.components.AskBarLauncher
import com.wingman.app.ui.components.CompleteCircle
import com.wingman.app.ui.components.NO_MODEL_PLACEHOLDER
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.PillKind
import com.wingman.app.ui.components.SectionCard
import com.wingman.app.ui.components.WingmanAvatar
import com.wingman.app.ui.components.WingmanSnackbarHost
import com.wingman.app.ui.tasks.CompletionSnackbarEffect
import com.wingman.app.ui.tasks.TaskRowUi
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Hairline
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.OnVioletSoft
import com.wingman.app.ui.theme.Overdue
import com.wingman.app.ui.theme.SoftViolet
import com.wingman.app.ui.theme.Sunny
import com.wingman.app.ui.theme.Violet

@Composable
fun HomeScreen(
    onOpenChat: () -> Unit,
    onOpenSettings: () -> Unit,
    onSeeAll: () -> Unit,
    onAddTask: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    CompletionSnackbarEffect(viewModel.completed, snackbarHostState, viewModel::undo)
    LaunchedEffect(viewModel.messages, snackbarHostState) {
        viewModel.messages.collect { message ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }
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

    Scaffold(
        containerColor = Ground,
        topBar = {
            HomeHeader(
                greeting = state.greeting,
                dateLabel = state.dateLabel,
                onOpenSettings = onOpenSettings,
            )
        },
        snackbarHost = { WingmanSnackbarHost(snackbarHostState) },
        bottomBar = {
            AskBarLauncher(
                onClick = onOpenChat,
                placeholder = if (state.aiReady) ASK_PLACEHOLDER else NO_MODEL_PLACEHOLDER,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Only shown when something stops reminders from arriving; re-checked on every resume.
            if (state.notificationsOff) {
                NoticeCard(
                    text = "Turn on notifications so I can actually remind you.",
                    button = "Turn on",
                    onClick = turnOnNotifications,
                )
            }
            if (state.exactAlarmsOff) {
                NoticeCard(
                    text = "Exact alarms are off, so reminders can be up to 10 minutes late, or later while " +
                        "the phone sleeps. Let me use them?",
                    button = "Allow",
                    onClick = { context.startActivitySafely(permissions.exactAlarmSettingsIntent()) },
                )
            }
            BriefingCard(
                state.briefing,
                remindLabel = state.remindLabel,
                onComplete = viewModel::complete,
                onRemind = viewModel::remindTonight,
            )
            // "Wingman noticed" is hidden until Gmail/SMS land (v3–v4).
            UpNextCard(tasks = state.upNext, onSeeAll = onSeeAll, onComplete = viewModel::complete)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    text = "Add a task",
                    onClick = onAddTask,
                    kind = PillKind.Outline,
                    height = 40.dp,
                    textStyle = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun HomeHeader(greeting: String, dateLabel: String, onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Ground)
            .statusBarsPadding()
            .padding(start = 20.dp, top = 16.dp, end = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        WingmanAvatar(size = 48.dp, ring = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(greeting, style = MaterialTheme.typography.titleLarge, color = Ink)
            Text(dateLabel, style = MaterialTheme.typography.bodyMedium, color = Muted)
        }
        IconButton(onClick = onOpenSettings) {
            Icon(painterResource(R.drawable.ic_menu), contentDescription = "Settings", tint = Ink)
        }
    }
}

@Composable
private fun BriefingCard(
    lines: List<BriefingLine>,
    remindLabel: String,
    onComplete: (Long, Long) -> Unit,
    onRemind: (Long) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Violet)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = if (lines.isEmpty()) "Nothing needs you today." else "I've got your back today.",
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White,
        )
        if (lines.isEmpty()) {
            Text(
                text = "Tell me what's coming up and I'll keep track of it.",
                style = MaterialTheme.typography.bodyLarge,
                color = OnVioletSoft,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                lines.forEach { line ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(Sunny))
                        Text(
                            text = line.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = OnVioletSoft,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // The one action that matters right now, and a way to put it off until tonight.
            val top = lines.first()
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PillButton(
                    text = "Mark done: ${top.title}",
                    onClick = { onComplete(top.taskId, top.updatedAt) },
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

@Composable
private fun UpNextCard(tasks: List<TaskRowUi>, onSeeAll: () -> Unit, onComplete: (Long, Long) -> Unit) {
    SectionCard(
        title = "Up next",
        action = {
            // Plain text link, flush with the row dates below (a TextButton's side padding pushed it left).
            Text(
                text = "See all",
                style = MaterialTheme.typography.labelLarge,
                color = Violet,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onSeeAll)
                    .padding(vertical = 12.dp),
            )
        },
    ) {
        if (tasks.isEmpty()) {
            Text(
                text = "Nothing else lined up.",
                style = MaterialTheme.typography.bodyMedium,
                color = Muted,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
        tasks.forEachIndexed { index, task ->
            if (index > 0) HorizontalDivider(thickness = 1.dp, color = Hairline)
            UpNextRow(task, onComplete = { onComplete(task.id, task.updatedAt) })
        }
    }
}

@Composable
private fun UpNextRow(task: TaskRowUi, onComplete: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CompleteCircle(title = task.title, onComplete = onComplete, overdue = task.label.isOverdue)
        Text(
            text = task.title,
            style = MaterialTheme.typography.titleSmall,
            color = Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = task.label.text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (task.label.isOverdue) Overdue else Muted,
        )
    }
}

/** A small soft-violet card with one action, for things that stop reminders from working. */
@Composable
private fun NoticeCard(text: String, button: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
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
