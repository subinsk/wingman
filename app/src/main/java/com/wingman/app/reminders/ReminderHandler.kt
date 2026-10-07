package com.wingman.app.reminders

import android.util.Log
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.AlarmDecision
import com.wingman.app.domain.ReminderSlot
import com.wingman.app.domain.Snooze
import com.wingman.app.domain.Task
import com.wingman.app.domain.alarmDecision
import com.wingman.app.domain.matchesShownReminder
import com.wingman.app.ui.tasks.TaskCompleter
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** What happens when a reminder alarm fires or a notification button is tapped. */
@Singleton
class ReminderHandler @Inject constructor(
    private val repository: TaskRepository,
    private val scheduler: ReminderScheduler,
    private val notifier: ReminderNotifier,
    private val completer: TaskCompleter,
    private val clock: Clock,
) {
    /**
     * An alarm armed when the task had [armedUpdatedAt]/[armedDueAt]. Shows the reminder, then records it
     * (which ends a finished snooze and, through the change listener, arms the next slot or tomorrow's nag).
     * A stale alarm is dropped and the task re-armed from Room, in case its own reschedule was lost.
     */
    suspend fun onAlarm(taskId: Long, slot: ReminderSlot, armedUpdatedAt: Long, armedDueAt: Long?) {
        val now = clock.instant()
        val task = repository.get(taskId)
        when (val decision = alarmDecision(task, armedUpdatedAt, armedDueAt, now)) {
            AlarmDecision.FIRE -> {
                val shown = notifier.show(task!!, now)
                Log.i(TAG, "Task $taskId $slot fired (shown: $shown)")
                repository.markReminded(taskId, now)
            }
            AlarmDecision.STALE, AlarmDecision.DUPLICATE -> {
                Log.i(TAG, "Task $taskId $slot dropped: $decision")
                scheduler.reschedule(taskId)
            }
        }
    }

    /**
     * "Done" from the notification. The notification goes first (action buttons don't dismiss it), and the
     * tap is refused unless the task is still on the occurrence that was shown ([shownDueAt]), so a double
     * tap or a stale notification can't complete next month's occurrence too. Completing goes through the
     * M1 guards (in-flight set and `updatedAt` check).
     */
    suspend fun done(taskId: Long, shownDueAt: Long?) {
        val task = currentShown(taskId, shownDueAt, "Done") ?: return
        completer.complete(taskId, task.updatedAt)
    }

    /** "Snooze 1h" from the notification; same occurrence check as [done]. */
    suspend fun snoozeHour(taskId: Long, shownDueAt: Long?) {
        snooze(taskId, shownDueAt, Snooze.oneHour(clock.instant()))
    }

    /** "Tomorrow 9 AM" from the notification; same occurrence check as [done]. */
    suspend fun snoozeTomorrow(taskId: Long, shownDueAt: Long?) {
        snooze(taskId, shownDueAt, Snooze.tomorrowMorning(clock.instant(), ZoneId.systemDefault()))
    }

    private suspend fun snooze(taskId: Long, shownDueAt: Long?, until: Instant) {
        currentShown(taskId, shownDueAt, "Snooze") ?: return
        repository.snooze(taskId, until)
    }

    /** Clears the notification, then returns the task if the button still applies to it. */
    private suspend fun currentShown(taskId: Long, shownDueAt: Long?, action: String): Task? {
        notifier.cancel(taskId)
        val task = repository.get(taskId)
        if (task == null || !task.matchesShownReminder(shownDueAt)) {
            Log.i(TAG, "$action for task $taskId ignored: it has moved on since the notification")
            return null
        }
        return task
    }

    /** Debug: shows [task]'s reminder now, without touching its alarms or bookkeeping. */
    fun showNow(task: Task): Boolean = notifier.show(task, clock.instant())
}
