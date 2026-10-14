package com.wingman.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wingman.app.ai.AiSettings
import com.wingman.app.ai.ModelFiles
import com.wingman.app.ai.ModelManager
import com.wingman.app.data.SuggestionRepository
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.Priority
import com.wingman.app.domain.Snooze
import com.wingman.app.domain.Task
import com.wingman.app.domain.dueLabel
import com.wingman.app.domain.effectiveDueAt
import com.wingman.app.domain.needsYouCount
import com.wingman.app.domain.suggest.SuggestionStatus
import com.wingman.app.domain.suggest.toTask
import com.wingman.app.domain.widgetStatus
import com.wingman.app.reminders.ReminderPermissions
import com.wingman.app.ui.AppScope
import com.wingman.app.ui.StartupGate
import com.wingman.app.ui.components.AppMessages
import com.wingman.app.ui.components.ModelStatus
import com.wingman.app.ui.components.modelStatus
import com.wingman.app.ui.tasks.TaskCompleter
import com.wingman.app.ui.tasks.TaskForm
import com.wingman.app.ui.tasks.TaskRowUi
import com.wingman.app.ui.tasks.minuteTicker
import com.wingman.app.ui.tasks.toRowUi
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/** A "Wingman noticed" card's Edit: the task form, prefilled ([TaskForm.encode]), for suggestion [id]. */
data class SuggestionEdit(val id: Long, val prefill: String, val sourceText: String)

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
    private val modelManager: dagger.Lazy<ModelManager>,
    private val messages: AppMessages,
    private val appScope: AppScope,
    private val suggestions: SuggestionRepository,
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

    /**
     * "Waking up Wingman…" while the model loads (Debug's Load now, or a message from Chat still loading when you
     * come back), the stuck notice when the engine is lost. The engine object is created off the main thread, and
     * only once Home is on screen.
     */
    val modelStatus: StateFlow<ModelStatus> = flow { emitAll(modelManager.get().state) }
        .map(::modelStatus)
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ModelStatus.QUIET)

    fun onResume() = resumeTick.update { it + 1 }

    /** "Wingman noticed" (v3/v4): new suggestions from Gmail, SMS, notifications and the calendar, as cards. */
    val noticed: StateFlow<List<NoticedRowUi>> =
        combine(suggestions.observeNew(), minuteTicker(clock)) { rows, now ->
            val zone = ZoneId.systemDefault()
            rows.map { it.toNoticedRow(now, zone) }
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Add: the task is made (reminders and the widget follow), with Undo. Runs in the app scope. */
    fun addSuggestion(id: Long) {
        appScope.launch {
            val taskId = try {
                suggestions.accept(id)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                messages.show("That didn't save. Try again?")
                return@launch
            } ?: return@launch
            messages.showUndo("Added. I'll remind you.") { suggestions.undoAccept(id, taskId) }
        }
    }

    /**
     * Edit before adding: the form, prefilled the way Add would make the task. Null if the card is gone or was
     * handled meanwhile. Saving the form claims the card ([com.wingman.app.ui.tasks.TaskEditViewModel]).
     */
    suspend fun suggestionEdit(id: Long): SuggestionEdit? {
        val suggestion = suggestions.get(id)?.takeIf { it.status == SuggestionStatus.NEW } ?: return null
        val prefill = withContext(Dispatchers.Default) {
            TaskForm.from(suggestion.toTask(clock.instant()), ZoneId.systemDefault()).encode()
        }
        return SuggestionEdit(id, prefill, suggestion.snippet)
    }

    /** "Not this one", with Undo. */
    fun dismissSuggestion(id: Long) {
        appScope.launch {
            if (suggestions.dismiss(id)) {
                messages.showUndo("Okay, I'll leave that one.") {
                    suggestions.undoDismiss(id)
                    true
                }
            }
        }
    }

    /** Rings tapped and still animating or completing (see [TaskCompleter.pending]). */
    val pending: StateFlow<Map<Long, Long>> = completer.pending

    /**
     * [seenUpdatedAt] is the task's `updatedAt` as shown, so a double tap can't complete it twice. Completed after
     * [holdMs] (the ring's animation) in the app scope, so leaving Home can't lose the tap.
     */
    fun complete(taskId: Long, seenUpdatedAt: Long, holdMs: Long = 0) =
        completer.completeFromTap(taskId, seenUpdatedAt, holdMs)

    /**
     * "Remind me tonight": snoozes the task to 8 PM today, or tomorrow 9 AM once it's past 8 PM, with Undo. The
     * row before and after come from the snooze's own transaction, and it runs in the app scope.
     */
    fun remindTonight(taskId: Long) {
        val target = Snooze.tonight(clock.instant(), ZoneId.systemDefault())
        appScope.launch {
            val change = repository.snoozeChange(taskId, target.at) ?: return@launch
            messages.showUndo(target.confirmation) { repository.revert(change.before, change.after) != null }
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
