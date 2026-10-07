package com.wingman.app.ui.debug

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wingman.app.BuildConfig
import com.wingman.app.ai.ModelFiles
import com.wingman.app.data.SampleTasks
import com.wingman.app.data.TaskRepository
import com.wingman.app.data.db.ActionLogDao
import com.wingman.app.data.db.CompletionDao
import com.wingman.app.data.db.TaskDao
import com.wingman.app.data.toDomain
import com.wingman.app.domain.Priority
import com.wingman.app.domain.ReminderSlot
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskStatus
import com.wingman.app.domain.reminderPlan
import com.wingman.app.reminders.ReminderHandler
import com.wingman.app.reminders.ReminderPermissions
import com.wingman.app.reminders.ReminderScheduler
import com.wingman.app.ui.tasks.minuteTicker
import com.wingman.app.reminders.ReminderSweepWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

data class DeviceStatus(
    val localTime: String,
    val zone: String,
    val epochMillis: Long,
    val exactAlarmsAllowed: Boolean,
    val notificationsEnabled: Boolean,
    val modelImported: Boolean,
    val modelPath: String,
)

/** One planned reminder: "Wed 7 Oct, 9:00 PM", "Curd expires", "First". */
data class PlannedRow(val time: String, val title: String, val slot: String)

data class DebugUiState(
    val appVersion: String,
    val taskCount: Int = 0,
    val completionCount: Int = 0,
    val actionLogCount: Int = 0,
    val device: DeviceStatus,
    /** The next reminders across all open tasks, from the same plan the scheduler arms. */
    val planned: List<PlannedRow> = emptyList(),
    /** The result of the last reminder tool. */
    val message: String? = null,
)

private data class Counts(val tasks: Int, val completions: Int, val actionLog: Int)

@HiltViewModel
class DebugViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val taskDao: TaskDao,
    completionDao: CompletionDao,
    actionLogDao: ActionLogDao,
    private val repository: TaskRepository,
    private val scheduler: ReminderScheduler,
    private val reminders: ReminderHandler,
    private val permissions: ReminderPermissions,
    private val modelFiles: ModelFiles,
    private val clock: Clock,
) : ViewModel() {

    private val appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})"

    // Permissions and the model file can change while the app is in the background.
    private val device = MutableStateFlow(readDevice())
    private val message = MutableStateFlow<String?>(null)

    private val counts: Flow<Counts> =
        combine(taskDao.observeCount(), completionDao.observeCount(), actionLogDao.observeCount(), ::Counts)

    private val planned: Flow<List<PlannedRow>> =
        combine(repository.observeOpenTasks(), minuteTicker(clock)) { tasks, now -> plannedRows(tasks, now) }

    val uiState: StateFlow<DebugUiState> = combine(counts, device, planned, message) { c, d, p, m ->
        DebugUiState(appVersion, c.tasks, c.completions, c.actionLog, d, p, m)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        DebugUiState(appVersion = appVersion, device = device.value),
    )

    fun refresh() {
        device.value = readDevice()
    }

    fun addSampleTasks() {
        viewModelScope.launch {
            repository.addAll(SampleTasks.build(clock.instant().atZone(ZoneId.systemDefault())))
        }
    }

    fun clearTasks() {
        viewModelScope.launch { repository.deleteAll() }
    }

    /**
     * A real task, "Test reminder", due one minute from now with no lead time, so its reminder fires with
     * working Done/Snooze buttons. Reuses the open one if it exists.
     */
    fun testReminder() {
        viewModelScope.launch {
            val now = clock.instant()
            val due = now.plusSeconds(TEST_DELAY_SECONDS).toEpochMilli()
            val existing = taskDao.getOpen().map { it.toDomain() }.firstOrNull { it.title == TEST_TITLE }
            if (existing != null) {
                repository.update(
                    existing.copy(
                        dueAt = due, allDay = false, leadMinutes = 0, status = TaskStatus.ACTIVE, snoozedUntil = null,
                    ),
                )
            } else {
                repository.add(
                    Task(
                        title = TEST_TITLE,
                        notes = "Made by Debug → Test reminder. Delete it any time.",
                        dueAt = due,
                        createdAt = now.toEpochMilli(),
                        updatedAt = now.toEpochMilli(),
                    ),
                )
            }
            message.value = "Test reminder set for ${format(Instant.ofEpochMilli(due), SECONDS_FORMAT)}."
        }
    }

    /** Shows the top task's reminder right now (its alarms are left alone). */
    fun fireTopNow() {
        viewModelScope.launch {
            val now = clock.instant()
            val top = Priority.sort(taskDao.getOpen().map { it.toDomain() }, now, ZoneId.systemDefault()).firstOrNull()
            message.value = when {
                top == null -> "No open tasks to remind you about."
                reminders.showNow(top) -> "Showed the reminder for “${top.title}”."
                else -> "Notifications are off, so nothing showed."
            }
        }
    }

    fun rescheduleAll() {
        viewModelScope.launch {
            val armed = scheduler.rescheduleAll()
            message.value = "Rescheduled: $armed alarms armed (${if (permissions.exactAlarmsAllowed()) "exact" else "10-minute window"})."
        }
    }

    /** Runs the daily sweep once through WorkManager, so the worker wiring is checked too. */
    fun runSweep() {
        ReminderSweepWorker.runOnce(context)
        message.value = "Daily sweep queued; it re-arms everything in a moment."
    }

    private fun plannedRows(tasks: List<Task>, now: Instant): List<PlannedRow> {
        val zone = ZoneId.systemDefault()
        return tasks
            .flatMap { task -> reminderPlan(task, now, zone).map { task to it } }
            .sortedBy { (_, reminder) -> reminder.at }
            .take(PLANNED_LIMIT)
            .map { (task, reminder) ->
                PlannedRow(format(Instant.ofEpochMilli(reminder.at), TIME_FORMAT_SHORT), task.title, reminder.slot.label())
            }
    }

    private fun ReminderSlot.label() = when (this) {
        ReminderSlot.FIRST -> "First"
        ReminderSlot.DUE -> "Due"
        ReminderSlot.NAG -> "Nag"
    }

    private fun format(instant: Instant, formatter: DateTimeFormatter) =
        instant.atZone(ZoneId.systemDefault()).format(formatter)

    private fun readDevice(): DeviceStatus {
        val zone = ZoneId.systemDefault()
        val now = clock.instant()
        return DeviceStatus(
            localTime = now.atZone(zone).format(TIME_FORMAT),
            zone = zone.id,
            epochMillis = now.toEpochMilli(),
            exactAlarmsAllowed = permissions.exactAlarmsAllowed(),
            notificationsEnabled = permissions.notificationsEnabled(),
            modelImported = modelFiles.isImported(),
            modelPath = modelFiles.modelFile.absolutePath,
        )
    }

    private companion object {
        const val TEST_TITLE = "Test reminder"
        const val TEST_DELAY_SECONDS = 60L
        const val PLANNED_LIMIT = 10
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm:ss", Locale.ENGLISH)
        val TIME_FORMAT_SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH)
        val SECONDS_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm:ss a", Locale.ENGLISH)
    }
}
