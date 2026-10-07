package com.wingman.app.reminders

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.wingman.app.MainActivity
import com.wingman.app.domain.ReminderSlot
import com.wingman.app.domain.Task
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

internal const val TAG = "WingmanReminders"

/**
 * Every intent and PendingIntent the reminders use. All are explicit; each PendingIntent is unique per task
 * (and per slot or action) through its data URI, so they never collapse into one another.
 */
internal object ReminderIntents {
    const val ACTION_ALARM = "com.wingman.app.action.REMINDER"
    const val ACTION_DONE = "com.wingman.app.action.DONE"
    const val ACTION_SNOOZE_HOUR = "com.wingman.app.action.SNOOZE_1H"
    const val ACTION_TOMORROW = "com.wingman.app.action.TOMORROW"
    const val ACTION_OPEN_TASK = "com.wingman.app.action.OPEN_TASK"
    const val ACTION_SENTINEL = "com.wingman.app.action.ALARMS_SENTINEL"

    const val EXTRA_TASK_ID = "taskId"
    const val EXTRA_SLOT = "slot"
    const val EXTRA_UPDATED_AT = "updatedAt"
    const val EXTRA_DUE_AT = "dueAt"

    /** Marks "no due time" in a Long extra. */
    const val NO_TIME = Long.MIN_VALUE

    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    private fun alarmIntent(context: Context, taskId: Long, slot: ReminderSlot) =
        Intent(context, ReminderReceiver::class.java)
            .setAction(ACTION_ALARM)
            .setData(Uri.parse("wingman://reminder/$taskId/${slot.name}"))

    /** The alarm for one (task, slot), carrying the task's version so a stale alarm can be recognised. */
    fun alarm(context: Context, task: Task, slot: ReminderSlot): PendingIntent {
        val intent = alarmIntent(context, task.id, slot)
            .putExtra(EXTRA_TASK_ID, task.id)
            .putExtra(EXTRA_SLOT, slot.name)
            .putExtra(EXTRA_UPDATED_AT, task.updatedAt)
            .putExtra(EXTRA_DUE_AT, task.dueAt ?: NO_TIME)
        return PendingIntent.getBroadcast(context, 0, intent, FLAGS)
    }

    /** The armed alarm for (task, slot), or null if there isn't one. */
    fun existingAlarm(context: Context, taskId: Long, slot: ReminderSlot): PendingIntent? =
        PendingIntent.getBroadcast(
            context, 0, alarmIntent(context, taskId, slot),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
        )

    /**
     * A notification button, handled by [NotificationActionReceiver] without opening the app. [shownDueAt] is
     * the occurrence the notification is about, so a second tap (or a stale notification) can be refused.
     */
    fun action(context: Context, taskId: Long, action: String, shownDueAt: Long?): PendingIntent {
        val intent = Intent(context, NotificationActionReceiver::class.java)
            .setAction(action)
            .setData(Uri.parse("wingman://task/$taskId"))
            .putExtra(EXTRA_TASK_ID, taskId)
            .putExtra(EXTRA_DUE_AT, shownDueAt ?: NO_TIME)
        return PendingIntent.getBroadcast(context, 0, intent, FLAGS)
    }

    private fun sentinelIntent(context: Context) =
        Intent(context, RescheduleReceiver::class.java).setAction(ACTION_SENTINEL)

    /**
     * Kept alive by a far-future alarm. The system deletes it with all other alarms on force-stop or reboot,
     * so its absence means "re-arm everything". If it ever fires, it just reschedules.
     */
    fun sentinel(context: Context): PendingIntent =
        PendingIntent.getBroadcast(context, 0, sentinelIntent(context), FLAGS)

    fun existingSentinel(context: Context): PendingIntent? =
        PendingIntent.getBroadcast(
            context, 0, sentinelIntent(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
        )

    /**
     * Opens the app on the task's edit screen (cold or warm start; MainActivity is singleTop). Also used by
     * the widget's rows, which wrap it in their own PendingIntent.
     */
    fun openTaskIntent(context: Context, taskId: Long): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_TASK)
            .setData(Uri.parse("wingman://task/$taskId"))
            .putExtra(EXTRA_TASK_ID, taskId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** [openTaskIntent] for a notification tap. */
    fun openTask(context: Context, taskId: Long): PendingIntent =
        PendingIntent.getActivity(context, 0, openTaskIntent(context, taskId), FLAGS)

    /**
     * The task id from an [openTask] intent, or null for any other intent. Relaunching from Recents replays
     * the old intent with FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY; that one is ignored (the task may be gone).
     */
    fun taskToOpen(intent: Intent?): Long? {
        if (intent?.action != ACTION_OPEN_TASK) return null
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        return intent.getLongExtra(EXTRA_TASK_ID, 0L).takeIf { it > 0 }
    }
}

/** Receivers have about 10 s; stop well before that. */
private const val RECEIVER_TIMEOUT_MS = 8_000L

/** Runs [block] off the main thread with [BroadcastReceiver.goAsync], finishing the broadcast when done. */
internal fun BroadcastReceiver.runAsync(block: suspend () -> Unit) {
    val pending = goAsync()
    CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
        try {
            withTimeout(RECEIVER_TIMEOUT_MS) { block() }
        } catch (e: Exception) {
            Log.e(TAG, "Receiver work failed", e)
        } finally {
            pending.finish()
        }
    }
}
