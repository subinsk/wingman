package com.wingman.app.reminders

import android.app.AlarmManager
import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.wingman.app.data.TaskChange
import com.wingman.app.data.TaskChangeListener
import com.wingman.app.data.TaskStateReset
import com.wingman.app.data.db.TaskDao
import com.wingman.app.data.toDomain
import com.wingman.app.domain.PlannedReminder
import com.wingman.app.domain.ReminderSlot
import com.wingman.app.domain.Task
import com.wingman.app.domain.earliestAlarms
import com.wingman.app.domain.reminderPlan
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Duration
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Arms reminder alarms from [reminderPlan]. Hangs off [TaskChangeListener], so every add, edit, complete,
 * undo, delete or snooze re-arms that task.
 *
 * - Only each task's **earliest** planned reminder is armed (one alarm per task); when it fires, the task is
 *   re-planned and the next one armed. A full reschedule arms the soonest [MAX_ARMED] across all tasks, well
 *   under Android's 500-alarm cap.
 * - `setExactAndAllowWhileIdle` (fires in Doze), not `setAlarmClock`, which would take over the user's
 *   "next alarm" in the status bar. Without exact-alarm permission: `setWindow` with a [FALLBACK_WINDOW]
 *   window (Home shows a card).
 * - A long-lived **sentinel** PendingIntent tells whether alarms may have been wiped (force-stop, reboot):
 *   [alarmsMayBeMissing].
 *
 * Reads tasks from [TaskDao] rather than the repository (the repository depends on this listener), and always
 * re-reads rows under a lock, so the last reschedule to run reflects the latest committed state even when
 * change events race. One task failing to arm never stops the others.
 */
@Singleton
class ReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val taskDao: TaskDao,
    private val notifier: ReminderNotifier,
    private val permissions: ReminderPermissions,
    private val clock: Clock,
) : TaskChangeListener, TaskStateReset {

    private val alarmManager: AlarmManager = context.getSystemService(AlarmManager::class.java)
    private val lock = Mutex()

    /** Catch-up times already armed, so a re-plan keeps them instead of pushing them a minute further. */
    private val catchUps = context.getSharedPreferences(CATCH_UP_PREFS, Context.MODE_PRIVATE)

    override suspend fun onTaskChanged(change: TaskChange) {
        when (change) {
            is TaskChange.Saved -> reschedule(change.task.id)
            is TaskChange.Deleted -> reschedule(change.taskId)
            TaskChange.All -> rescheduleAll()
        }
    }

    /** Cancels the task's alarms and arms its earliest planned reminder; clears an outdated notification. */
    suspend fun reschedule(taskId: Long) {
        lock.withLock {
            guarded("task $taskId") {
                val task = taskDao.get(taskId)?.toDomain()
                cancelAlarms(taskId)
                val next = task?.let { plan(it).minByOrNull { r -> r.at } }
                if (task != null && next != null) arm(task, next) else forgetCatchUp(taskId)
                notifier.syncWith(taskId, task, clock.instant())
            }
        }
    }

    /**
     * Recomputes every open task's alarm from Room: after boot, time or timezone changes, app updates, a
     * force-stop (see [alarmsMayBeMissing]) and the daily sweep. The soonest [MAX_ARMED] win. Alarms of tasks
     * deleted in bulk can't be listed, so they're left to fire and be dropped as stale. Returns how many
     * alarms are armed.
     */
    suspend fun rescheduleAll(): Int = lock.withLock {
        val tasks = taskDao.getOpenDated().map { it.toDomain() }
        tasks.forEach { guarded("cancel ${it.id}") { cancelAlarms(it.id) } }
        val byId = tasks.associateBy { it.id }
        val chosen = earliestAlarms(tasks.map { it.id to plan(it) }, MAX_ARMED)
        val armed = chosen.count { (id, reminder) -> guarded("task $id") { arm(byId.getValue(id), reminder) } == true }
        guarded("sentinel") { ensureSentinel() }
        val now = clock.instant()
        guarded("notifications") {
            notifier.shownTaskIds().forEach { id -> notifier.syncWith(id, byId[id] ?: taskDao.get(id)?.toDomain(), now) }
        }
        Log.i(TAG, "Rescheduled ${tasks.size} tasks, $armed alarms (exact: ${permissions.exactAlarmsAllowed()})")
        armed
    }

    /**
     * Before a backup *replaces* every task (ids are reused for different tasks): drops what's keyed by task id, so
     * nothing of an old task sticks to a new one with the same id. Shown reminders go (their buttons would act on
     * the new task) and so do remembered catch-up times. Old alarms are re-armed or dropped as stale by the
     * reschedule that follows the restore.
     */
    override suspend fun forgetAllTaskState() {
        lock.withLock {
            guarded("forget task state") {
                notifier.shownTaskIds().forEach { notifier.cancel(it) }
                catchUps.edit(commit = true) { clear() }
            }
        }
    }

    /**
     * True when the sentinel alarm is gone, which happens when the system wiped this app's alarms (force-stop,
     * reboot) and nothing has re-armed them yet. App start only does a full reschedule then.
     */
    fun alarmsMayBeMissing(): Boolean = ReminderIntents.existingSentinel(context) == null

    private fun plan(task: Task): List<PlannedReminder> {
        val pending = catchUps.getLong(task.id.toString(), NONE).takeIf { it != NONE }
        return reminderPlan(task, clock.instant(), ZoneId.systemDefault(), pending)
    }

    /** False if the system refused the alarm. */
    private fun arm(task: Task, reminder: PlannedReminder): Boolean {
        if (reminder.catchUp) {
            catchUps.edit { putLong(task.id.toString(), reminder.at) }
        } else {
            forgetCatchUp(task.id)
        }
        val alarm = ReminderIntents.alarm(context, task, reminder.slot)
        return try {
            if (permissions.exactAlarmsAllowed()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.at, alarm)
            } else {
                alarmManager.setWindow(AlarmManager.RTC_WAKEUP, reminder.at, FALLBACK_WINDOW.toMillis(), alarm)
            }
            true
        } catch (e: SecurityException) {
            // Exact alarms were revoked between the check and the call.
            Log.w(TAG, "Exact alarm refused for task ${task.id}; using a windowed one", e)
            try {
                alarmManager.setWindow(AlarmManager.RTC_WAKEUP, reminder.at, FALLBACK_WINDOW.toMillis(), alarm)
                true
            } catch (inner: RuntimeException) {
                Log.e(TAG, "Couldn't arm a reminder for task ${task.id}", inner)
                false
            }
        } catch (e: RuntimeException) {
            // E.g. IllegalStateException at the system's 500-alarm cap; the daily sweep will try again.
            Log.e(TAG, "Couldn't arm a reminder for task ${task.id}", e)
            false
        }
    }

    private fun cancelAlarms(taskId: Long) {
        ReminderSlot.entries.forEach { slot ->
            ReminderIntents.existingAlarm(context, taskId, slot)?.let {
                alarmManager.cancel(it)
                it.cancel()
            }
        }
    }

    private fun forgetCatchUp(taskId: Long) {
        if (catchUps.contains(taskId.toString())) catchUps.edit { remove(taskId.toString()) }
    }

    /** A 10-year inexact alarm that only exists to keep the sentinel PendingIntent alive. */
    private fun ensureSentinel() {
        if (!alarmsMayBeMissing()) return
        alarmManager.set(
            AlarmManager.RTC,
            clock.millis() + SENTINEL_DELAY.toMillis(),
            ReminderIntents.sentinel(context),
        )
    }

    /** Runs [block], logging instead of throwing, so one bad task can't break a reschedule. */
    private inline fun <T> guarded(what: String, block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Reminder scheduling failed ($what)", e)
        null
    }

    companion object {
        /** Margin under Android's 500 alarms per app (WorkManager and the sentinel use a couple too). */
        const val MAX_ARMED = 400

        /** How late a reminder may be without exact-alarm permission (outside Doze). */
        val FALLBACK_WINDOW: Duration = Duration.ofMinutes(10)

        private val SENTINEL_DELAY: Duration = Duration.ofDays(3650)
        private const val CATCH_UP_PREFS = "reminder-catch-ups"
        private const val NONE = Long.MIN_VALUE
    }
}
