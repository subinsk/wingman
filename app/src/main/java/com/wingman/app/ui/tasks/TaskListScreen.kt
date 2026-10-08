package com.wingman.app.ui.tasks

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.R
import com.wingman.app.ui.components.CompleteCircle
import com.wingman.app.ui.components.DoneCircle
import com.wingman.app.ui.components.EmptyState
import com.wingman.app.ui.components.LocalAppMessages
import com.wingman.app.ui.components.SkeletonColumn
import com.wingman.app.ui.components.SkeletonRow
import com.wingman.app.ui.components.WingmanAvatar
import com.wingman.app.ui.components.WingmanSnackbarHost
import com.wingman.app.ui.components.WingmanTopBar
import com.wingman.app.ui.components.completeHoldMs
import com.wingman.app.ui.home.LARGE_FONT
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.motion.PRESS_SCALE
import com.wingman.app.ui.motion.pressScale
import com.wingman.app.ui.motion.rememberEntranceState
import com.wingman.app.ui.motion.rememberPressSource
import com.wingman.app.ui.motion.staggeredEntrance
import com.wingman.app.ui.theme.CardSurface
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.OnViolet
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
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val holdMs = completeHoldMs()
    val listState = rememberLazyListState()
    val entrance = rememberEntranceState()
    if (state != null) entrance.start()

    Scaffold(
        containerColor = Ground,
        topBar = { WingmanTopBar(title = "All tasks", onBack = onBack) },
        snackbarHost = { WingmanSnackbarHost(LocalAppMessages.current.hostState) },
        floatingActionButton = {
            // Extended at the top and while scrolling up; just the "+" while scrolling down the list.
            ExtendedFloatingActionButton(
                onClick = onAddTask,
                expanded = listState.isScrollingUp(),
                containerColor = Violet,
                contentColor = OnViolet,
                shape = RoundedCornerShape(percent = 50),
                icon = { Icon(painterResource(R.drawable.ic_plus), contentDescription = "Add task") },
                text = { Text("Add task", style = MaterialTheme.typography.labelLarge) },
            )
        },
    ) { innerPadding ->
        val current = state
        // Skeleton → list or empty state, cross-faded.
        AnimatedContent(
            targetState = when {
                current == null -> ListMode.LOADING
                current.open.isEmpty() && current.done.isEmpty() -> ListMode.EMPTY
                else -> ListMode.LIST
            },
            transitionSpec = { fadeIn(Motion.enter()) togetherWith fadeOut(Motion.exit()) },
            label = "listMode",
        ) { mode ->
            when (mode) {
                ListMode.LOADING -> SkeletonColumn(
                    Modifier.fillMaxSize().padding(top = innerPadding.calculateTopPadding()).padding(16.dp),
                    spacing = 8.dp,
                ) {
                    repeat(6) { i ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(CardSurface)
                                .padding(horizontal = 16.dp, vertical = 19.dp),
                        ) { SkeletonRow(titleFraction = 0.4f + (i % 3) * 0.15f) }
                    }
                }
                ListMode.EMPTY -> Box(
                    Modifier.fillMaxSize().padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptyState(
                        title = "Nothing here yet",
                        body = "Add a bill, a renewal or a call you keep forgetting. I'll keep an eye on it.",
                        action = "Add a task",
                        onAction = onAddTask,
                    )
                }
                ListMode.LIST -> TaskList(
                    state = current ?: return@AnimatedContent,
                    listState = listState,
                    topPadding = innerPadding.calculateTopPadding(),
                    bottomPadding = innerPadding.calculateBottomPadding(),
                    entrance = entrance,
                    pending = pending,
                    onOpenTask = onOpenTask,
                    onComplete = { row -> viewModel.complete(row, holdMs) },
                )
            }
        }
    }
}

private enum class ListMode { LOADING, EMPTY, LIST }

@Composable
private fun TaskList(
    state: TaskListUiState,
    listState: LazyListState,
    topPadding: androidx.compose.ui.unit.Dp,
    bottomPadding: androidx.compose.ui.unit.Dp,
    entrance: com.wingman.app.ui.motion.EntranceState,
    pending: Map<Long, Long>,
    onOpenTask: (Long) -> Unit,
    onComplete: (TaskRowUi) -> Unit,
) {
    // Scroll behind the gesture bar, but let the last row (and the FAB's space) clear it.
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(top = topPadding),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = bottomPadding + 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.open.isEmpty()) {
            item(key = "all-clear") { AllClear(Modifier.animateItem()) }
        }
        itemsIndexed(state.open, key = { _, row -> row.id }) { index, row ->
            TaskRow(
                row = row,
                completing = pending[row.id] == row.updatedAt,
                onClick = { onOpenTask(row.id) },
                onComplete = { onComplete(row) },
                modifier = Modifier
                    .animateItem(
                        fadeInSpec = Motion.enter(),
                        placementSpec = Motion.itemPlacement,
                        fadeOutSpec = Motion.exit(Motion.MEDIUM),
                    )
                    .staggeredEntrance(entrance, index),
            )
        }
        if (state.done.isNotEmpty()) {
            item(key = "done-header") {
                Text(
                    text = "Done lately",
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink,
                    modifier = Modifier
                        .animateItem()
                        .padding(start = 4.dp, top = 16.dp, bottom = 4.dp)
                        .semantics { heading() },
                )
            }
            items(state.done, key = { "done-${it.id}" }) { row ->
                DoneRow(row = row, onClick = { onOpenTask(row.id) }, modifier = Modifier.animateItem())
            }
        }
    }
}

/** True at the top of the list and while the user scrolls up; false while scrolling down. */
@Composable
private fun LazyListState.isScrollingUp(): Boolean {
    var previousIndex by remember(this) { mutableIntStateOf(firstVisibleItemIndex) }
    var previousOffset by remember(this) { mutableIntStateOf(firstVisibleItemScrollOffset) }
    return remember(this) {
        derivedStateOf {
            if (previousIndex != firstVisibleItemIndex) {
                previousIndex > firstVisibleItemIndex
            } else {
                previousOffset >= firstVisibleItemScrollOffset
            }.also {
                previousIndex = firstVisibleItemIndex
                previousOffset = firstVisibleItemScrollOffset
            }
        }
    }.value
}

@Composable
private fun TaskRow(
    row: TaskRowUi,
    completing: Boolean,
    onClick: () -> Unit,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val titleColor by animateColorAsState(
        if (completing) Muted else Ink,
        Motion.standard(Motion.SHORT),
        label = "title",
    )
    val large = LocalDensity.current.fontScale >= LARGE_FONT
    RowCard(onClick = onClick, onClickLabel = "Open ${row.title}", modifier = modifier) {
        CompleteCircle(
            title = row.title,
            onComplete = onComplete,
            overdue = row.label.isOverdue,
            checked = completing,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = row.title,
                style = MaterialTheme.typography.titleSmall,
                color = titleColor,
                textDecoration = if (completing) TextDecoration.LineThrough else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            row.repeat?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 2)
            }
            row.place?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = Muted,
                    maxLines = if (large) 4 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (large) DueText(row)
        }
        if (!large) DueText(row)
    }
}

@Composable
private fun DueText(row: TaskRowUi) {
    Text(
        text = row.label.text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (row.label.isOverdue) Overdue else Muted,
    )
}

@Composable
private fun DoneRow(row: DoneRowUi, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val large = LocalDensity.current.fontScale >= LARGE_FONT
    RowCard(onClick = onClick, onClickLabel = "Open ${row.title}", modifier = modifier) {
        DoneCircle()
        Column(Modifier.weight(1f)) {
            Text(
                text = row.title,
                style = MaterialTheme.typography.titleSmall,
                color = Muted,
                textDecoration = TextDecoration.LineThrough,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (large) Text(row.label, style = MaterialTheme.typography.bodyMedium, color = Muted)
        }
        if (!large) Text(row.label, style = MaterialTheme.typography.bodyMedium, color = Muted)
    }
}

/** A white (deep violet at night) row card that shrinks a touch while pressed. */
@Composable
private fun RowCard(
    onClick: () -> Unit,
    onClickLabel: String,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val source = rememberPressSource()
    Row(
        modifier = modifier
            .pressScale(source, PRESS_SCALE)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardSurface)
            .clickable(interactionSource = source, indication = ripple(), onClickLabel = onClickLabel, onClick = onClick)
            .defaultMinSize(minHeight = 60.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun AllClear(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardSurface)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        WingmanAvatar(size = 44.dp, ring = true)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "All clear",
                style = MaterialTheme.typography.titleMedium,
                color = Ink,
                modifier = Modifier.semantics { heading() },
            )
            Text("Nothing open. Enjoy it while it lasts.", style = MaterialTheme.typography.bodyMedium, color = Muted)
        }
    }
}
