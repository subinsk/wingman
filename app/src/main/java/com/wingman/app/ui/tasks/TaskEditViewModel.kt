package com.wingman.app.ui.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.wingman.app.data.EditResult
import com.wingman.app.data.SuggestionRepository
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.Completion
import com.wingman.app.domain.DraftError
import com.wingman.app.domain.DraftWarning
import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskSource
import com.wingman.app.domain.TaskStatus
import com.wingman.app.domain.toNewTask
import com.wingman.app.domain.validateDraft
import com.wingman.app.domain.withDraft
import com.wingman.app.location.GeofenceManager
import com.wingman.app.location.LocationHelper
import com.wingman.app.location.LocationPermissionState
import com.wingman.app.ui.components.AppMessages
import com.wingman.app.ui.format.doneLabel
import com.wingman.app.ui.format.historyLine
import com.wingman.app.ui.navigation.TaskEditRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import kotlinx.coroutines.withContext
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
    /** Why the place can't be saved: "invalid coordinates" as soon as it's typed, "needs coordinates" after Save. */
    val placeError: PlaceError? = null,
    /** The location permission, re-read on resume and after each request; null until first read. */
    val locationPermission: LocationPermissionState? = null,
    /** Android's name for the background option ("Allow all the time"), for the explainer. */
    val backgroundOptionLabel: String = "Allow all the time",
    /** "Use my current location": finding, or why it didn't work. */
    val locate: LocateStatus = LocateStatus.IDLE,
)

/** Where "Use my current location" stands. */
enum class LocateStatus {
    IDLE,

    /** "Finding you…" (up to about 17 s). */
    FINDING,

    /** No fix in time. */
    NO_FIX,

    /** Location is switched off on the phone. */
    LOCATION_OFF,

    /** Only approximate location was allowed: too rough to pin a place on. */
    APPROXIMATE_ONLY,

    /** Location permission was refused. */
    DENIED,
}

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
    private val locationHelper: LocationHelper,
    private val geofences: GeofenceManager,
    private val suggestions: SuggestionRepository,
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

    private val permission = MutableStateFlow<LocationPermissionState?>(null)
    private val backgroundLabel = MutableStateFlow("Allow all the time")
    private val locate = MutableStateFlow(LocateStatus.IDLE)
    private var locateJob: Job? = null

    private val place = combine(permission, backgroundLabel, locate) { p, label, l -> PlaceFlags(p, label, l) }

    val uiState: StateFlow<TaskEditUiState> =
        combine(form, flags, completions, original, place) { form, flags, completions, original, place ->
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
                placeError = form.placeError?.takeIf { flags.showErrors || it == PlaceError.INVALID_COORDINATES },
                locationPermission = place.permission,
                backgroundOptionLabel = place.backgroundLabel,
                locate = place.locate,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            TaskEditUiState(isNew = isNew, loaded = isNew, form = form.value, today = today()),
        )

    private val _results = Channel<TaskEditResult>(Channel.BUFFERED)
    val results: Flow<TaskEditResult> = _results.receiveAsFlow()

    init {
        refreshLocationPermission()
        viewModelScope.launch {
            backgroundLabel.value = withContext(Dispatchers.Default) { locationHelper.backgroundOptionLabel() }
        }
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

    // ---- Place (v3 location reminders) ----

    fun setPlaceLabel(text: String) = updateForm { it.withPlaceLabel(text) }

    fun setCoordinatesText(text: String) {
        if (locate.value != LocateStatus.FINDING) locate.value = LocateStatus.IDLE
        updateForm { it.withCoordinatesText(text) }
    }

    fun setRadius(meters: Int) = updateForm { it.withRadius(meters) }

    fun setTrigger(trigger: LocationTrigger) = updateForm { it.withTrigger(trigger) }

    /** "Remove place": all five fields cleared (saved with the form). A search in progress is dropped. */
    fun removePlace() {
        locateJob?.cancel()
        locate.value = LocateStatus.IDLE
        updateForm { it.withoutPlace() }
    }

    /**
     * Re-reads the location permission (on resume: it can change in Settings while the form is open). A change lets
     * the geofences catch up straight away.
     */
    fun refreshLocationPermission() {
        viewModelScope.launch {
            val before = permission.value
            val state = readPermission()
            permission.value = state
            // The first read only fills the state in; a later change (a grant or a revoke) came from Settings.
            if (before != null && state != before) geofences.onPermissionChanged()
        }
    }

    /**
     * After a location permission request (either step). Re-reads the state, lets the geofences catch up (a place saved
     * earlier may now be registered) and, when the request came from "Use my current location", carries on with it.
     */
    fun onLocationPermissionResult(thenLocate: Boolean) {
        viewModelScope.launch {
            val state = readPermission()
            permission.value = state
            geofences.onPermissionChanged()
        }
        if (thenLocate) useCurrentLocation()
    }

    /**
     * "Use my current location", once precise location is allowed (the screen asks first). Fills in the coordinates
     * (and the default radius and trigger); a missing fix says so and leaves the place as it was.
     */
    fun useCurrentLocation() {
        if (locate.value == LocateStatus.FINDING) return
        locateJob = viewModelScope.launch {
            val state = readPermission()
            permission.value = state
            when {
                state == LocationPermissionState.NONE -> locate.value = LocateStatus.DENIED
                state == LocationPermissionState.APPROXIMATE -> locate.value = LocateStatus.APPROXIMATE_ONLY
                !withContext(Dispatchers.Default) { locationHelper.locationEnabled() } -> locate.value = LocateStatus.LOCATION_OFF
                else -> {
                    locate.value = LocateStatus.FINDING
                    val fix = locationHelper.currentLocation()
                    if (fix == null) {
                        locate.value = LocateStatus.NO_FIX
                    } else {
                        locate.value = LocateStatus.IDLE
                        updateForm { it.withCoordinates(fix.latitude, fix.longitude) }
                    }
                }
            }
        }
    }

    private suspend fun readPermission() = withContext(Dispatchers.Default) { locationHelper.permissionState() }

    fun save() {
        if (busy.value || !loaded.value) return
        val now = clock.instant()
        val current = form.value
        val draft = current.toDraft()
        val validation = validateDraft(draft, now, ZoneId.systemDefault())
        if (!validation.isValid || current.placeError != null) {
            showErrors.value = true
            return
        }
        busy.value = true
        conflict.value = false
        viewModelScope.launch {
            if (isNew) {
                // The draft doesn't carry the place; the form puts its five fields on the new task.
                val task = current.applyPlaceTo(draft.toNewTask(validation, now))
                val suggestionId = route.suggestionId
                val sourced = when {
                    // Opened from a "Wingman noticed" card's Edit: still the suggestion's task, with the text it was in.
                    suggestionId != null -> task.copy(source = TaskSource.SUGGESTION, sourceText = route.sourceText)
                    // Opened from an AI card's Edit: still the AI's task, with the sentence it came from.
                    route.sourceText != null -> task.copy(source = TaskSource.AI, sourceText = route.sourceText)
                    else -> task
                }
                val id = repository.add(sourced)
                when {
                    suggestionId != null -> claimSuggestion(suggestionId, id)
                    // The Chat card that opened the form says "Saved from the form." itself.
                    route.aiCard == null -> messages.showUndo(ADDED) { repository.deleteIfUntouched(id) }
                }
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
            // withDraft keeps the row's place as it was, so the form's place (set, changed or removed) goes on after it.
            when (val result = repository.edit(base.id, base.updatedAt) { current.applyPlaceTo(it.withDraft(draft, validation, now)) }) {
                is EditResult.Saved -> {
                    val change = result.change
                    messages.showUndo(SAVED) { repository.revert(change.before, change.after) != null }
                    _results.send(TaskEditResult.SAVED)
                }
                is EditResult.Changed -> {
                    // Keep what the user changed, take everything else from the latest row, and let them look first.
                    val zone = ZoneId.systemDefault()
                    setForm(current.mergedOnto(TaskForm.from(base, zone), TaskForm.from(result.current, zone)))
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

    /**
     * The form saved a "Wingman noticed" card as task [taskId]: claim the card. If it was added (Add tapped on Home
     * meanwhile) or dismissed while the form was open, this task is a second copy: it goes again, and we say so.
     */
    private suspend fun claimSuggestion(suggestionId: Long, taskId: Long) {
        if (suggestions.markAdded(suggestionId, taskId)) {
            messages.showUndo(ADDED_SUGGESTION) { suggestions.undoAccept(suggestionId, taskId) }
        } else {
            repository.deleteIfUntouched(taskId)
            messages.show(ALREADY_ADDED)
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

    private data class PlaceFlags(
        val permission: LocationPermissionState?,
        val backgroundLabel: String,
        val locate: LocateStatus,
    )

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
        const val ADDED_SUGGESTION = "Added. I'll remind you."
        const val ALREADY_ADDED = "That one was already on your list."
    }
}
