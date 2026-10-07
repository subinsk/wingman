package com.wingman.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wingman.app.ai.AiSettings
import com.wingman.app.ai.ModelFiles
import com.wingman.app.data.CompletionUndo
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.Priority
import com.wingman.app.domain.Snooze
import com.wingman.app.domain.Task
import com.wingman.app.domain.dueLabel
import com.wingman.app.domain.effectiveDueAt
import com.wingman.app.domain.needsYouCount
import com.wingman.app.domain.widgetStatus
import com.wingman.app.reminders.ReminderPermissions
import com.wingman.app.ui.StartupGate
import com.wingman.app.ui.components.UiMessage
import com.wingman.app.ui.tasks.CompletedEvent
import com.wingman.app.ui.tasks.TaskCompleter
import com.wingman.app.ui.tasks.TaskRowUi
import com.wingman.app.ui.tasks.minuteTicker
import com.wingman.app.ui.tasks.toRowUi
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/** One line in the briefing card: "Pay rent · 2 days late". */
data class BriefingLine(val taskId: Long, val title: String, val text: String, val updatedAt: Long)

data class HomeUiState(
    val greeting: String,
    val dateLabel: String,
    /** False until the first read of the tasks: the screen shows a skeleton. */
    val loaded: Boolean = false,
    /** "2 things need you" / "1 thing needs you" / "All clear today" (overdue + due today, all open tasks). */
    val status: String = "",
    /** Top 3 open tasks by priority score. Built in code, no AI call. */
    val briefing: List<BriefingLine> = emptyList(),
    /** Tasks 4–6 by priority score. */
    val upNext: List<TaskRowUi> = emptyList(),
    /** No open tasks at all. */
    val nothingOpen: Boolean = false,
    val aiReady: Boolean = false,
    /** "Remind me tonight", or "Remind me tomorrow" once it's 8 PM. */
    val remindLabel: String = "Remind me tonight",
    /** Notifications are off: show the card that turns them on. */
    val notificationsOff: Boolean = false,
    /** Exact alarms aren't allowed (Android 12 only, in practice): show the card that allows them. */
    val exactAlarmsOff: Boolean = false,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val repository: TaskRepository,
    private val completer: TaskCompleter,
    private val modelFiles: ModelFiles,
    private val aiSettings: AiSettings,
    val permissions: ReminderPermissions,
    private val clock: Clock,
    private val startup: StartupGate,
) : ViewModel() {

    // Bumped on every resume so the greeting, date, model status and permission cards never go stale.
    private val resumeTick = MutableStateFlow(0)

    // Built off the main thread: the model check reads prefs and the disk, the permission checks are binder
    // calls, and the sort runs over every open task.
    val uiState: StateFlow<HomeUiState> =
        combine(repository.observeOpenTasks(), minuteTicker(clock), resumeTick) { tasks, _, _ -> buildState(tasks) }
            .flowOn(Dispatchers.Default)
            .onEach { startup.markReady() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), placeholder())

    private val _completed = Channel<CompletedEvent>(Channel.BUFFERED)
    val completed: Flow<CompletedEvent> = _completed.receiveAsFlow()

    fun onResume() = resumeTick.update { it + 1 }

    /** [seenUpdatedAt] is the task's `updatedAt` as shown, so a double tap can't complete it twice. */
    fun complete(taskId: Long, seenUpdatedAt: Long) {
        viewModelScope.launch { completer.complete(taskId, seenUpdatedAt)?.let { _completed.send(it) } }
    }

    /** Runs in the app-level scope (the snackbar's), not this ViewModel's. */
    suspend fun undo(undo: CompletionUndo) = completer.undo(undo)

    private val _messages = Channel<UiMessage>(Channel.BUFFERED)

    /** One-line confirmations for the snackbar ("Okay, I'll nudge you at 8 PM.", with Undo). */
    val messages: Flow<UiMessage> = _messages.receiveAsFlow()

    /** "Remind me tonight": snoozes the task to 8 PM today, or tomorrow 9 AM once it's past 8 PM. */
    fun remindTonight(taskId: Long) {
        val target = Snooze.tonight(clock.instant(), ZoneId.systemDefault())
        viewModelScope.launch {
            val before = repository.get(taskId) ?: return@launch
            val after = repository.snooze(taskId, target.at) ?: return@launch
            _messages.send(UiMessage(target.confirmation) { repository.revert(before, after) })
        }
    }

    /** The first state, before Room answers: no tasks, nothing to check yet. */
    private fun placeholder(): HomeUiState {
        val now = clock.instant().atZone(ZoneId.systemDefault())
        return HomeUiState(greeting = greetingFor(now.hour), dateLabel = now.format(DATE_FORMAT))
    }

    private fun buildState(tasks: List<Task>): HomeUiState {
        val zone = ZoneId.systemDefault()
        val instant = clock.instant()
        val now = instant.atZone(zone)
        val sorted = Priority.sort(tasks, instant, zone)
        return HomeUiState(
            greeting = greetingFor(now.hour),
            dateLabel = now.format(DATE_FORMAT),
            loaded = true,
            status = widgetStatus(needsYouCount(tasks, instant, zone)),
            briefing = sorted.take(BRIEFING_SIZE).map { it.toBriefingLine(instant, zone) },
            upNext = sorted.drop(BRIEFING_SIZE).take(UP_NEXT_SIZE).map { it.toRowUi(instant, zone) },
            nothingOpen = tasks.isEmpty(),
            aiReady = modelFiles.isImported() || aiSettings.useFakeAi.value,
            remindLabel = Snooze.tonight(instant, zone).label,
            notificationsOff = !permissions.notificationsEnabled(),
            exactAlarmsOff = !permissions.exactAlarmsAllowed(),
        )
    }

    private fun Task.toBriefingLine(now: Instant, zone: ZoneId): BriefingLine {
        val label = dueLabel(now, zone)
        val text = if (effectiveDueAt(now) == null) title else "$title · ${label.phrase}"
        return BriefingLine(id, title, text, updatedAt)
    }

    private companion object {
        const val BRIEFING_SIZE = 3
        const val UP_NEXT_SIZE = 3
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
    }
}
