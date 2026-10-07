package com.wingman.app.reminders

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.wingman.app.domain.ReminderSlot
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** A reminder alarm went off. */
@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {

    @Inject lateinit var handler: ReminderHandler

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ReminderIntents.ACTION_ALARM) return
        val taskId = intent.getLongExtra(ReminderIntents.EXTRA_TASK_ID, 0L)
        val slot = intent.getStringExtra(ReminderIntents.EXTRA_SLOT)
            ?.let { name -> ReminderSlot.entries.firstOrNull { it.name == name } }
        if (taskId <= 0 || slot == null) return
        val updatedAt = intent.getLongExtra(ReminderIntents.EXTRA_UPDATED_AT, ReminderIntents.NO_TIME)
        val dueAt = intent.getLongExtra(ReminderIntents.EXTRA_DUE_AT, ReminderIntents.NO_TIME)
            .takeIf { it != ReminderIntents.NO_TIME }
        runAsync { handler.onAlarm(taskId, slot, updatedAt, dueAt) }
    }
}

/** Done / Snooze 1h / Tomorrow 9 AM from the notification shade. Runs without opening the app. */
@AndroidEntryPoint
class NotificationActionReceiver : BroadcastReceiver() {

    @Inject lateinit var handler: ReminderHandler

    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getLongExtra(ReminderIntents.EXTRA_TASK_ID, 0L)
        if (taskId <= 0) return
        val shownDueAt = intent.getLongExtra(ReminderIntents.EXTRA_DUE_AT, ReminderIntents.NO_TIME)
            .takeIf { it != ReminderIntents.NO_TIME }
        val action = intent.action
        Log.i(TAG, "Notification action $action for task $taskId")
        when (action) {
            ReminderIntents.ACTION_DONE -> runAsync { handler.done(taskId, shownDueAt) }
            ReminderIntents.ACTION_SNOOZE_HOUR -> runAsync { handler.snoozeHour(taskId, shownDueAt) }
            ReminderIntents.ACTION_TOMORROW -> runAsync { handler.snoozeTomorrow(taskId, shownDueAt) }
        }
    }
}

/**
 * Re-arms every reminder when alarms were wiped or wall-clock times moved: boot, clock or timezone changes,
 * app updates, and exact-alarm permission being granted. LOCKED_BOOT_COMPLETED is deliberately not handled:
 * Room lives in credential-encrypted storage, so it can't be opened before the first unlock; reminders due
 * before then fire right after unlock (as catch-ups).
 */
@AndroidEntryPoint
class RescheduleReceiver : BroadcastReceiver() {

    @Inject lateinit var scheduler: ReminderScheduler

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        Log.i(TAG, "Rescheduling all reminders after ${intent.action}")
        runAsync { scheduler.rescheduleAll() }
    }

    private companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            // Intent.ACTION_TIMEZONE_OFFSET_CHANGED (API 37): a DST offset change without a zone change.
            "android.intent.action.TIMEZONE_OFFSET_CHANGED",
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            // Our own 10-year sentinel alarm, in the unlikely case it ever goes off.
            ReminderIntents.ACTION_SENTINEL,
        )
    }
}
