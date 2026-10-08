package com.wingman.app.ui.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.DueLabel
import com.wingman.app.domain.Priority
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.Task
import com.wingman.app.domain.dueLabel
import com.wingman.app.ui.format.doneLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject

/** One open task as a row: title, relative label, the repeat rule and the place in words. */
data class TaskRowUi(
    val id: Long,
    val title: String,
    val label: DueLabel,
    val repeat: String?,
    /** "At DMart · when you arrive" (v3 location reminder), or null. */
    val place: String? = null,
    /** As shown; completing passes it back so a stale or repeated tap is refused. */
    val updatedAt: Long,
)

fun Task.toRowUi(now: Instant, zone: ZoneId) = TaskRowUi(
    id = id,
    title = title,
    label = dueLabel(now, zone),
    repeat = recurrence?.let(Recurrence::parse)?.describe(),
    place = describePlace(),
    updatedAt = updatedAt,
)

data class DoneRowUi(val id: Long, val title: String, val label: String)

data class TaskListUiState(
    /** Sorted by priority score. */
    val open: List<TaskRowUi>,
    /** Recently finished one-off tasks, newest first. */
    val done: List<DoneRowUi>,
)

@HiltViewModel
class TaskListViewModel @Inject constructor(
    repository: TaskRepository,
    private val completer: TaskCompleter,
    clock: Clock,
) : ViewModel() {

    /** Null until the first load, so the empty state doesn't flash. */
    val uiState: StateFlow<TaskListUiState?> = combine(
        repository.observeOpenTasks(),
        repository.observeDoneTasks(),
        minuteTicker(clock),
    ) { open, done, now ->
        // Read the zone each time so a timezone change shows up on the next tick.
        val zone = ZoneId.systemDefault()
        val today = now.atZone(zone).toLocalDate()
        TaskListUiState(
            open = Priority.sort(open, now, zone).map { it.toRowUi(now, zone) },
            done = done.map { DoneRowUi(it.task.id, it.task.title, doneLabel(it.doneAt, today, zone)) },
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Rings tapped and still animating or completing (see [TaskCompleter.pending]). */
    val pending: StateFlow<Map<Long, Long>> = completer.pending

    /** The ring tap: completed after [holdMs] in the app scope, so leaving the list can't lose it. */
    fun complete(row: TaskRowUi, holdMs: Long) = completer.completeFromTap(row.id, row.updatedAt, holdMs)
}
