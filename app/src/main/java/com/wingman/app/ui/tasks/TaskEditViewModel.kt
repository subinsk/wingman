package com.wingman.app.ui.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.wingman.app.data.EditResult
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.Completion
import com.wingman.app.domain.DraftError
import com.wingman.app.domain.DraftWarning
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskSource
import com.wingman.app.domain.TaskStatus
import com.wingman.app.domain.toNewTask
import com.wingman.app.domain.validateDraft
import com.wingman.app.domain.withDraft
import com.wingman.app.ui.components.AppMessages
import com.wingman.app.ui.format.doneLabel
import com.wingman.app.ui.format.historyLine
import com.wingman.app.ui.navigation.TaskEditRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

data class TaskEditUiState(
    val isNew: Boolean,
    /** False while an existing task is loading. */
    val loaded: Boolean,
    /** The task was deleted elsewhere (or never existed). */
    val missing: Boolean = false,
    val form: TaskForm,
    /** Local date, for formatting and for rule suggestions. */
    val today: LocalDate,
    /** Shown only after the first Save attempt, so a blank new form isn't red. */
    val errors: Set<DraftError> = emptySet(),
    val warnings: Set<DraftWarning> = emptySet(),
    /** "Done Wed 7 Oct" while the task is DONE (it can be reopened), else null. */
    val doneLabel: String? = null,
    /** "Done Tue 7 Oct, was due Mon 5 Oct", newest first. */
    val history: List<String> = emptyList(),
    /** Saving or deleting; the buttons are disabled. */
    val busy: Boolean = false,
    /**
     * The task changed while the form was open (Done from a reminder, the widget) and a save was refused: the
     * form now holds the user's edits on top of the latest version, to check and save again.
     */
    val conflict: Boolean = false,
)

/** One-shot results that close the screen. */
enum class TaskEditResult { SAVED, DELETED }

/**
 * Holds the form across rotation (the ViewModel outlives the configuration change) and process death (the
 * form is mirrored into [SavedStateHandle]), and does the validate → save step. All writes go through
 * [TaskRepository].
 */
@HiltViewModel
class TaskEditViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val repository: TaskRepository,
    private val clock: Clock,
    private val messages: AppMessages,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<TaskEditRoute>()
    val isNew: Boolean = route.taskId == TaskEditRoute.NEW_TASK

    /** A draft saved before the process was killed, if any. It wins over the stored task. */
    private val restored: TaskForm? = savedStateHandle.get<String>(FORM_KEY)?.let(TaskForm::decode)

    private val form = MutableStateFlow(
        restored ?: route.prefill?.let(TaskForm::decode)?.takeIf { isNew } ?: TaskForm.new(route.title),
    )
    private val loaded = MutableStateFlow(isNew)
    private val missing = MutableStateFlow(false)
    private val showErrors = MutableStateFlow(false)

    /** True from the first Save/Delete until it fails, so a double tap can't save or delete twice. */
    private val busy = MutableStateFlow(false)

    /** The stored task being edited, as last loaded. */
    private val original = MutableStateFlow<Task?>(null)

    private val completions: Flow<List<Completion>> =
        if (isNew) flowOf(emptyList()) else repository.observeCompletions(route.taskId)

    private val conflict = MutableStateFlow(false)

    private val flags = combine(loaded, missing, showErrors, busy, conflict) { l, m, e, b, c -> Flags(l, m, e, b, c) }

    val uiState: StateFlow<TaskEditUiState> =
        combine(form, flags, completions, original) { form, flags, completions, original ->
            val zone = ZoneId.systemDefault()
            val now = clock.instant()
            val today = now.atZone(zone).toLocalDate()
            val validation = validateDraft(form.toDraft(), now, zone)
            TaskEditUiState(
                isNew = isNew,
                loaded = flags.loaded,
                missing = flags.missing,
                form = form,
                today = today,
                errors = if (flags.showErrors) validation.errors else emptySet(),
                warnings = validation.warnings,
                doneLabel = original?.takeIf { it.status == TaskStatus.DONE }?.let {
                    doneLabel(completions.firstOrNull()?.completedAt ?: it.updatedAt, today, zone)
                },
                history = completions.map { historyLine(it, today, zone) },
                busy = flags.busy,
                conflict = flags.conflict,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            TaskEditUiState(isNew = isNew, loaded = isNew, form = form.value, today = today()),
        )

    private val _results = Channel<TaskEditResult>(Channel.BUFFERED)
    val results: Flow<TaskEditResult> = _results.receiveAsFlow()

    init {
        if (!isNew) {
            viewModelScope.launch {
                val task = repository.get(route.taskId)
                if (task == null) {
                    missing.value = true
                } else {
                    original.value = task
                    if (restored == null) setForm(TaskForm.from(task, ZoneId.systemDefault()))
                }
                loaded.value = true
            }
        }
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.systemDefault()).toLocalDate()

    private fun setForm(value: TaskForm) {
        form.value = value
        savedStateHandle[FORM_KEY] = value.encode()
    }

    private fun updateForm(change: (TaskForm) -> TaskForm) = setForm(change(form.value))

    fun edit(change: (TaskForm) -> TaskForm) = updateForm(change)

    fun setRepeat(kind: RepeatKind) = updateForm { it.withRepeat(kind, today()) }

    fun toggleWeekday(day: DayOfWeek) = updateForm { it.withWeekdayToggled(day, today()) }

    fun setMonthlyLast(last: Boolean) = updateForm { it.withMonthlyLast(last, today()) }

    fun save() {
        if (busy.value || !loaded.value) return
        val now = clock.instant()
        val draft = form.value.toDraft()
        val validation = validateDraft(draft, now, ZoneId.systemDefault())
        if (!validation.isValid) {
            showErrors.value = true
            return
        }
        busy.value = true
        conflict.value = false
        viewModelScope.launch {
            if (isNew) {
                val task = draft.toNewTask(validation, now)
                // Opened from an AI card's Edit: still the AI's task, with the sentence it came from.
                val id = repository.add(route.sourceText?.let { task.copy(source = TaskSource.AI, sourceText = it) } ?: task)
                // The Chat card that opened the form says "Saved from the form." itself.
                if (route.aiCard == null) messages.showUndo(ADDED) { repository.deleteIfUntouched(id) }
                _results.send(TaskEditResult.SAVED)
                return@launch
            }
            val base = original.value
            if (base == null) {
                busy.value = false
                missing.value = true
                return@launch
            }
            // Applied to the row as it is now, in one transaction, and refused if it changed since it was loaded.
            when (val result = repository.edit(base.id, base.updatedAt) { it.withDraft(draft, validation, now) }) {
                is EditResult.Saved -> {
                    val change = result.change
                    messages.showUndo(SAVED) { repository.revert(change.before, change.after) != null }
                    _results.send(TaskEditResult.SAVED)
                }
                is EditResult.Changed -> {
                    // Keep what the user changed, take everything else from the latest row, and let them look first.
                    val zone = ZoneId.systemDefault()
                    setForm(form.value.mergedOnto(TaskForm.from(base, zone), TaskForm.from(result.current, zone)))
                    original.value = result.current
                    conflict.value = true
                    busy.value = false
                }
                EditResult.Missing -> {
                    busy.value = false
                    missing.value = true
                }
            }
        }
    }

    fun delete() {
        if (isNew || busy.value) return
        busy.value = true
        viewModelScope.launch {
            val title = original.value?.title ?: form.value.title.trim()
            repository.delete(route.taskId)
            messages.show("Deleted “$title”.")
            _results.send(TaskEditResult.DELETED)
        }
    }

    /** A done task back to open; the screen stays so it can be edited. Undo uses the rows from the reopen itself. */
    fun reopen() {
        if (isNew || busy.value) return
        viewModelScope.launch {
            val change = repository.reopenChange(route.taskId) ?: return@launch
            original.value = change.after
            messages.showUndo("It's back on your list.") {
                val restored = repository.revert(change.before, change.after)
                if (restored != null) original.value = restored
                restored != null
            }
        }
    }

    private data class Flags(
        val loaded: Boolean,
        val missing: Boolean,
        val showErrors: Boolean,
        val busy: Boolean,
        val conflict: Boolean,
    )

    private companion object {
        const val FORM_KEY = "task_form"
        const val ADDED = "Added. I'll keep an eye on it."
        const val SAVED = "Saved."
    }
}
