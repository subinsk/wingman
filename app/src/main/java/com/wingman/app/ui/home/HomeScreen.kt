package com.wingman.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
            BriefingCard(state.briefing, onComplete = viewModel::complete)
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
private fun BriefingCard(lines: List<BriefingLine>, onComplete: (Long, Long) -> Unit) {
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
            // The one action that matters right now. "Remind me tonight" arrives with reminders (M2).
            val top = lines.first()
            PillButton(
                text = "Mark done: ${top.title}",
                onClick = { onComplete(top.taskId, top.updatedAt) },
                kind = PillKind.Sunny,
                height = 44.dp,
            )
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
