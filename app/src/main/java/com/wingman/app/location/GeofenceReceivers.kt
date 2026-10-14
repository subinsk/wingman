package com.wingman.app.location

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.location.FenceSpec
import com.wingman.app.domain.location.locationPingEndsSnooze
import com.wingman.app.domain.location.shouldNotifyFence
import com.wingman.app.reminders.ReminderNotifier
import com.wingman.app.reminders.runAsync
import com.wingman.app.widget.WidgetUpdater
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A geofence transition from Play services (only through [GeofenceManager]'s PendingIntent). Shows the task's
 * location reminder, with Done / Next visit / Tomorrow 9 AM. An error that means location went off clears the
 * registered set; the fences come back when it's on again.
 */
@AndroidEntryPoint
class GeofenceBroadcastReceiver : BroadcastReceiver() {

    @Inject lateinit var handler: LocationReminderHandler
    @Inject lateinit var manager: GeofenceManager

    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) {
            Log.w(TAG, "Geofence error ${GeofenceStatusCodes.getStatusCodeString(event.errorCode)}")
            if (event.errorCode == GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE) manager.forgetRegistered()
            return
        }
        val trigger = when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_ENTER, Geofence.GEOFENCE_TRANSITION_DWELL -> LocationTrigger.ARRIVE
            Geofence.GEOFENCE_TRANSITION_EXIT -> LocationTrigger.LEAVE
            else -> return
        }
        val ids = event.triggeringGeofences.orEmpty().mapNotNull { FenceSpec.taskIdOf(it.requestId) }
        if (ids.isEmpty()) return
        Log.i(TAG, "Geofence $trigger for tasks $ids")
        runAsync { ids.forEach { handler.onTransition(it, trigger) } }
    }
}

/**
 * Play services drops every geofence on reboot and on each app update (every sideloaded update). The re-add runs in
 * [GeofenceSyncWorker], not here: a receiver has a few seconds, and a sync cut between remove and add would leave
 * nothing registered. (Location being switched back on is caught by a runtime receiver: manifest receivers don't get
 * PROVIDERS_CHANGED on API 26+.)
 */
class GeofenceRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Log.i(TAG, "Re-registering geofences after ${intent.action}")
        GeofenceSyncWorker.enqueue(context, force = true)
    }
}

/** "Next visit" on a location reminder: just clears it; the fence stays and fires on the next visit. */
@AndroidEntryPoint
class LocationActionReceiver : BroadcastReceiver() {

    @Inject lateinit var notifier: ReminderNotifier

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != LocationIntents.ACTION_NEXT_VISIT) return
        val taskId = intent.getLongExtra(LocationIntents.EXTRA_TASK_ID, 0L).takeIf { it > 0 } ?: return
        Log.i(TAG, "Next visit for task $taskId")
        notifier.cancel(taskId)
    }
}

object LocationIntents {
    const val ACTION_NEXT_VISIT = "com.wingman.app.action.NEXT_VISIT"
    const val EXTRA_TASK_ID = "taskId"

    /** The "Next visit" button, unique per task through its data URI. */
    fun nextVisit(context: Context, taskId: Long): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, LocationActionReceiver::class.java)
            .setAction(ACTION_NEXT_VISIT)
            .setData(Uri.parse("wingman://next-visit/$taskId"))
            .putExtra(EXTRA_TASK_ID, taskId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** What a geofence transition does. */
@Singleton
class LocationReminderHandler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: TaskRepository,
    private val notifier: ReminderNotifier,
    private val widgetUpdater: WidgetUpdater,
    private val clock: Clock,
) {
    private val prefs = context.getSharedPreferences("geofence-fired", Context.MODE_PRIVATE)

    /**
     * Shows task [taskId]'s location reminder if it still applies ([shouldNotifyFence]: open, that trigger, not
     * snoozed, not fired in the last 30 minutes). The ping is recorded in prefs (the cooldown), **not** as the task's
     * `lastRemindedAt`: a place reminder mustn't count as the time reminder and cancel a due-time one. Only a snooze
     * that has ended is closed (`markReminded`, which puts the task back to ACTIVE).
     */
    suspend fun onTransition(taskId: Long, trigger: LocationTrigger) {
        val now = clock.millis()
        val task = repository.get(taskId)
        val last = prefs.getLong(taskId.toString(), 0L).takeIf { it > 0 }
        if (!shouldNotifyFence(task, trigger, now, last)) {
            Log.i(TAG, "Geofence $trigger for task $taskId ignored")
            return
        }
        val shown = notifier.showLocation(task!!, trigger, clock.instant(), LocationIntents.nextVisit(context, taskId))
        prefs.edit { putLong(taskId.toString(), now) }
        Log.i(TAG, "Location reminder for task $taskId shown: $shown")
        if (locationPingEndsSnooze(task, now)) {
            repository.markReminded(taskId, clock.instant())
            widgetUpdater.refreshQuietly()
        }
    }
}

private const val TAG = "Geofences"
