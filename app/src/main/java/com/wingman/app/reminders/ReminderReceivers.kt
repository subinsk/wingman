package com.wingman.app.reminders

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.wingman.app.domain.ReminderSlot
import com.wingman.app.widget.WidgetUpdater
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A reminder alarm went off. */
@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {

    @Inject lateinit var handler: ReminderHandler
    @Inject lateinit var widgetUpdater: WidgetUpdater

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ReminderIntents.ACTION_ALARM) return
        val taskId = intent.getLongExtra(ReminderIntents.EXTRA_TASK_ID, 0L)
        val slot = intent.getStringExtra(ReminderIntents.EXTRA_SLOT)
            ?.let { name -> ReminderSlot.entries.firstOrNull { it.name == name } }
        if (taskId <= 0 || slot == null) return
        val updatedAt = intent.getLongExtra(ReminderIntents.EXTRA_UPDATED_AT, ReminderIntents.NO_TIME)
        val dueAt = intent.getLongExtra(ReminderIntents.EXTRA_DUE_AT, ReminderIntents.NO_TIME)
            .takeIf { it != ReminderIntents.NO_TIME }
        runAsync {
            try {
                handler.onAlarm(taskId, slot, updatedAt, dueAt)
            } finally {
                // Firing can end a snooze; redraw before goAsync finishes, or a frozen process could lose it.
                widgetUpdater.refreshQuietly()
            }
        }
    }
}

/** Done / Snooze 1h / Tomorrow 9 AM from the notification shade. Runs without opening the app. */
@AndroidEntryPoint
class NotificationActionReceiver : BroadcastReceiver() {

    @Inject lateinit var handler: ReminderHandler
    @Inject lateinit var widgetUpdater: WidgetUpdater

    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getLongExtra(ReminderIntents.EXTRA_TASK_ID, 0L)
        if (taskId <= 0) return
        val shownDueAt = intent.getLongExtra(ReminderIntents.EXTRA_DUE_AT, ReminderIntents.NO_TIME)
            .takeIf { it != ReminderIntents.NO_TIME }
        val action = intent.action
        Log.i(TAG, "Notification action $action for task $taskId")
        val work: suspend () -> Unit = when (action) {
            ReminderIntents.ACTION_DONE -> { -> handler.done(taskId, shownDueAt) }
            ReminderIntents.ACTION_SNOOZE_HOUR -> { -> handler.snoozeHour(taskId, shownDueAt) }
            ReminderIntents.ACTION_TOMORROW -> { -> handler.snoozeTomorrow(taskId, shownDueAt) }
            else -> return
        }
        runAsync {
            try {
                work()
            } finally {
                // The widget's change listener doesn't wait; finish the redraw before goAsync ends.
                widgetUpdater.refreshQuietly()
            }
        }
    }
}

/**
 * Re-arms every reminder when alarms were wiped or wall-clock times moved: boot, clock or timezone changes,
 * app updates, and exact-alarm permission being granted. LOCKED_BOOT_COMPLETED is deliberately not handled:
 * Room lives in credential-encrypted storage, so it can't be opened before the first unlock; reminders due
 * before then fire right after unlock (as catch-ups). The widget is redrawn alongside, since its relative
 * labels depend on the clock and zone as well, and the morning brief's alarm is re-armed.
 */
@AndroidEntryPoint
class RescheduleReceiver : BroadcastReceiver() {

    @Inject lateinit var scheduler: ReminderScheduler
    @Inject lateinit var widgetUpdater: WidgetUpdater
    @Inject lateinit var briefSettings: BriefSettings

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        Log.i(TAG, "Rescheduling all reminders after ${intent.action}")
        runAsync {
            // Side by side, each on its own: a slow or failing reschedule can't skip the widget (its relative
            // labels depend on the clock and zone too), and the other way round.
            coroutineScope {
                launch {
                    try {
                        scheduler.rescheduleAll()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Rescheduling after ${intent.action} failed", e)
                    }
                }
                launch { widgetUpdater.refreshQuietly() }
                // The morning brief's alarm is wall-clock too (and wiped by a reboot).
                launch {
                    try {
                        briefSettings.reschedule()
                    } catch (e: Exception) {
                        Log.e(TAG, "Re-arming the morning brief after ${intent.action} failed", e)
                    }
                }
            }
        }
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
