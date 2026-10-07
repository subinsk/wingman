package com.wingman.app.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.R
import com.wingman.app.ui.components.CompleteCircle
import com.wingman.app.ui.components.DoneCircle
import com.wingman.app.ui.components.WingmanSnackbarHost
import com.wingman.app.ui.components.WingmanTopBar
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.Overdue
import com.wingman.app.ui.theme.Violet

@Composable
fun TaskListScreen(
    onBack: () -> Unit,
    onAddTask: () -> Unit,
    onOpenTask: (Long) -> Unit,
    viewModel: TaskListViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    CompletionSnackbarEffect(viewModel.completed, snackbarHostState, viewModel::undo)

    Scaffold(
        containerColor = Ground,
        topBar = { WingmanTopBar(title = "All tasks", onBack = onBack) },
        snackbarHost = { WingmanSnackbarHost(snackbarHostState) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAddTask,
                containerColor = Violet,
                contentColor = Color.White,
                shape = RoundedCornerShape(percent = 50),
                icon = { Icon(painterResource(R.drawable.ic_plus), contentDescription = null) },
                text = { Text("Add task", style = MaterialTheme.typography.labelLarge) },
            )
        },
    ) { innerPadding ->
        val current = state
        when {
            current == null -> Unit
            current.open.isEmpty() && current.done.isEmpty() -> EmptyState(Modifier.padding(innerPadding))
            // Scroll behind the gesture bar, but let the last row (and the FAB's space) clear it.
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(top = innerPadding.calculateTopPadding()),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = 16.dp,
                    end = 16.dp,
                    bottom = innerPadding.calculateBottomPadding() + 96.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (current.open.isEmpty()) {
                    item(key = "all-clear") { AllClear() }
                }
                items(current.open, key = { it.id }) { row ->
                    TaskRow(
                        row = row,
                        onClick = { onOpenTask(row.id) },
                        onComplete = { viewModel.complete(row) },
                    )
                }
                if (current.done.isNotEmpty()) {
                    item(key = "done-header") {
                        Text(
                            text = "Done lately",
                            style = MaterialTheme.typography.titleMedium,
                            color = Ink,
                            modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                    items(current.done, key = { "done-${it.id}" }) { row ->
                        DoneRow(row = row, onClick = { onOpenTask(row.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskRow(row: TaskRowUi, onClick: () -> Unit, onComplete: () -> Unit) {
    RowCard(onClick = onClick) {
        CompleteCircle(title = row.title, onComplete = onComplete, overdue = row.label.isOverdue)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = row.title,
                style = MaterialTheme.typography.titleSmall,
                color = Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            row.repeat?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 1)
            }
        }
        Text(
            text = row.label.text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (row.label.isOverdue) Overdue else Muted,
        )
    }
}

@Composable
private fun DoneRow(row: DoneRowUi, onClick: () -> Unit) {
    RowCard(onClick = onClick) {
        DoneCircle()
        Text(
            text = row.title,
            style = MaterialTheme.typography.titleSmall,
            color = Muted,
            textDecoration = TextDecoration.LineThrough,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(row.label, style = MaterialTheme.typography.bodyMedium, color = Muted)
    }
}

@Composable
private fun RowCard(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .clickable(onClick = onClick)
            .defaultMinSize(minHeight = 60.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun AllClear() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("All clear", style = MaterialTheme.typography.titleMedium, color = Ink)
        Text("Nothing open. Enjoy it while it lasts.", style = MaterialTheme.typography.bodyMedium, color = Muted)
    }
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("No tasks yet", style = MaterialTheme.typography.titleMedium, color = Ink)
            Text(
                text = "Add one and I'll keep an eye on it.",
                style = MaterialTheme.typography.bodyLarge,
                color = Muted,
                textAlign = TextAlign.Center,
            )
        }
    }
}
