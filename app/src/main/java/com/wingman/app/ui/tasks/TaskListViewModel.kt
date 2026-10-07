package com.wingman.app.ui.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wingman.app.data.CompletionUndo
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.DueLabel
import com.wingman.app.domain.Priority
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.Task
import com.wingman.app.domain.dueLabel
import com.wingman.app.ui.format.doneLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject

/** One open task as a row: title, relative label, and the repeat rule in words. */
data class TaskRowUi(
    val id: Long,
    val title: String,
    val label: DueLabel,
    val repeat: String?,
    /** As shown; completing passes it back so a stale or repeated tap is refused. */
    val updatedAt: Long,
)

fun Task.toRowUi(now: Instant, zone: ZoneId) = TaskRowUi(
    id = id,
    title = title,
    label = dueLabel(now, zone),
    repeat = recurrence?.let(Recurrence::parse)?.describe(),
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

    private val _completed = Channel<CompletedEvent>(Channel.BUFFERED)
    val completed: Flow<CompletedEvent> = _completed.receiveAsFlow()

    fun complete(row: TaskRowUi) {
        viewModelScope.launch { completer.complete(row.id, row.updatedAt)?.let { _completed.send(it) } }
    }

    /** Runs in the app-level scope (the snackbar's), so Undo still works after leaving the list. */
    suspend fun undo(undo: CompletionUndo) = completer.undo(undo)
}
