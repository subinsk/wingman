package com.wingman.app.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.util.Log
import androidx.core.content.edit
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.location.FenceSpec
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
 * location reminder, with the same Done / Snooze 1h / Tomorrow 9 AM buttons as a time reminder. An error that
 * means location went off clears the registered set; the fences come back when it's on again.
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
 * Re-adds every geofence after Play services dropped them: boot, an app update (every sideloaded update wipes them),
 * and location being switched back on (PROVIDERS_CHANGED, allowed for manifest receivers).
 */
@AndroidEntryPoint
class GeofenceRescheduleReceiver : BroadcastReceiver() {

    @Inject lateinit var manager: GeofenceManager

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Unit
            LocationManager.PROVIDERS_CHANGED_ACTION -> {
                val on = context.getSystemService(LocationManager::class.java)?.isLocationEnabled == true
                if (!on) return
            }
            else -> return
        }
        Log.i(TAG, "Re-registering geofences after ${intent.action}")
        runAsync { manager.reRegisterAll() }
    }
}

/** What a geofence transition does. */
@Singleton
class LocationReminderHandler @Inject constructor(
    @ApplicationContext context: Context,
    private val repository: TaskRepository,
    private val notifier: ReminderNotifier,
    private val widgetUpdater: WidgetUpdater,
    private val clock: Clock,
) {
    private val prefs = context.getSharedPreferences("geofence-fired", Context.MODE_PRIVATE)

    /**
     * Shows task [taskId]'s location reminder if it still applies ([shouldNotifyFence]: open, that trigger, not
     * snoozed, not fired in the last 30 minutes), then records it like a time reminder (which ends an elapsed snooze).
     */
    suspend fun onTransition(taskId: Long, trigger: LocationTrigger) {
        val now = clock.millis()
        val task = repository.get(taskId)
        val last = prefs.getLong(taskId.toString(), 0L).takeIf { it > 0 }
        if (!shouldNotifyFence(task, trigger, now, last)) {
            Log.i(TAG, "Geofence $trigger for task $taskId ignored")
            return
        }
        val shown = notifier.showLocation(task!!, trigger, clock.instant())
        prefs.edit { putLong(taskId.toString(), now) }
        Log.i(TAG, "Location reminder for task $taskId shown: $shown")
        repository.markReminded(taskId, clock.instant())
        widgetUpdater.refreshQuietly()
    }
}

private const val TAG = "Geofences"
