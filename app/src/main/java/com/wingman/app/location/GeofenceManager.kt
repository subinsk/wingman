package com.wingman.app.location

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.tasks.Task as GmsTask
import com.wingman.app.data.TaskChange
import com.wingman.app.data.TaskChangeListener
import com.wingman.app.data.db.MemoryDao
import com.wingman.app.data.toDomain
import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.hasLocation
import com.wingman.app.domain.location.FenceSpec
import com.wingman.app.domain.location.planFenceSync
import com.wingman.app.domain.location.selectFences
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Registers Play services geofences for location reminders. Room is the source of truth: every sync computes the
 * fences that should exist ([selectFences]: open tasks with a place, at most 100, nearest due first) and adds or
 * removes the difference from what's registered (kept in prefs, request id → signature).
 *
 * - Hangs off [TaskChangeListener], so adding, editing, completing, snoozing or deleting a task updates its fence.
 *   A task without a place that never had a fence costs nothing.
 * - Play services drops every fence on reboot, app update, force-stop and when location is turned off
 *   (GEOFENCE_NOT_AVAILABLE). [reRegisterAll] adds them all again: from [GeofenceRescheduleReceiver] (boot, package
 *   replaced, location switched back on), on each app start, and after a geofence error.
 * - Needs fine and background location ([LocationHelper.canGeofence]); without them nothing is registered.
 * - One explicit, **mutable** PendingIntent (Play services fills in the event extras), to [GeofenceBroadcastReceiver].
 * - No initial trigger: a fence added while you're already there doesn't fire at once; it fires on the next arrival
 *   (or leaving).
 */
@Singleton
class GeofenceManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val memoryDao: MemoryDao,
) : TaskChangeListener {

    private val client by lazy { LocationServices.getGeofencingClient(context) }
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val pendingIntent: PendingIntent by lazy {
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, GeofenceBroadcastReceiver::class.java).setAction(ACTION_GEOFENCE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
    }

    /**
     * Doesn't hold up the write (or the Undo snackbar): the sync runs on its own scope. If the process is frozen before
     * it ends, a stale fence can still fire; [shouldNotifyFence][com.wingman.app.domain.location.shouldNotifyFence]
     * ignores it (the task is done or moved) and the next sync, at the latest on the next app start, fixes it.
     */
    override suspend fun onTaskChanged(change: TaskChange) {
        scope.launch {
            val relevant = when (change) {
                is TaskChange.Saved -> change.task.hasLocation || FenceSpec.requestIdFor(change.task.id) in registered()
                is TaskChange.Deleted -> FenceSpec.requestIdFor(change.taskId) in registered()
                TaskChange.All -> true
            }
            if (relevant) guarded { sync(force = false) }
        }
    }

    /** Re-adds every fence from Room (Play services may have dropped them all). */
    suspend fun reRegisterAll() = guarded { sync(force = true) }

    /** Adds and removes what changed. */
    suspend fun syncNow() = guarded { sync(force = false) }

    /** Request id → signature of the fences registered, as far as Wingman knows. */
    fun registered(): Map<String, String> =
        prefs.getStringSet(KEY_REGISTERED, emptySet()).orEmpty().mapNotNull { entry ->
            val at = entry.indexOf('=')
            if (at <= 0) null else entry.substring(0, at) to entry.substring(at + 1)
        }.toMap()

    /** A geofence error said location is off (or Play services lost them): nothing is registered any more. */
    fun forgetRegistered() = prefs.edit { remove(KEY_REGISTERED) }

    private fun save(registered: Map<String, String>) =
        prefs.edit { putStringSet(KEY_REGISTERED, registered.map { (id, sig) -> "$id=$sig" }.toSet()) }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            withTimeoutOrNull(SYNC_TIMEOUT_MS) { block() } ?: Log.w(TAG, "Geofence sync timed out")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Geofence sync failed", e)
        }
    }

    @SuppressLint("MissingPermission") // canGeofence() is checked first.
    private suspend fun sync(force: Boolean) = lock.withLock {
        val tasks = memoryDao.openWithLocation().map { it.toDomain() }
        val current = if (force) emptyMap() else registered()
        if (!LocationHelper.canGeofence(context)) {
            if (registered().isNotEmpty()) {
                runCatching { client.removeGeofences(pendingIntent).awaitTask() }
                forgetRegistered()
            }
            if (tasks.isNotEmpty()) Log.i(TAG, "${tasks.size} location reminders wait for location permission")
            return@withLock
        }
        if (force && registered().isNotEmpty()) {
            runCatching { client.removeGeofences(pendingIntent).awaitTask() }
            forgetRegistered()
        }
        val desired = selectFences(tasks)
        val plan = planFenceSync(desired, current)
        if (plan.isEmpty) return@withLock
        val now = current.toMutableMap()
        if (plan.remove.isNotEmpty()) {
            client.removeGeofences(plan.remove).awaitTask()
            plan.remove.forEach { now.remove(it) }
        }
        if (plan.add.isNotEmpty()) {
            val request = GeofencingRequest.Builder()
                .setInitialTrigger(0)
                .addGeofences(plan.add.map(::geofence))
                .build()
            try {
                client.addGeofences(request, pendingIntent).awaitTask()
                plan.add.forEach { now[it.requestId] = it.signature }
            } catch (e: ApiException) {
                Log.w(TAG, "Adding ${plan.add.size} geofences failed: ${GeofenceStatusCodes.getStatusCodeString(e.statusCode)}")
                if (e.statusCode == GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE) {
                    // Location is off; PROVIDERS_CHANGED brings them back when it's on again.
                    save(emptyMap())
                    return@withLock
                }
                throw e
            }
        }
        save(now)
        Log.i(TAG, "Geofences: ${now.size} registered (+${plan.add.size} −${plan.remove.size})")
    }

    private fun geofence(spec: FenceSpec): Geofence = Geofence.Builder()
        .setRequestId(spec.requestId)
        .setCircularRegion(spec.lat, spec.lng, spec.radiusMeters.toFloat())
        .setExpirationDuration(Geofence.NEVER_EXPIRE)
        .setTransitionTypes(
            when (spec.trigger) {
                LocationTrigger.ARRIVE -> Geofence.GEOFENCE_TRANSITION_ENTER
                LocationTrigger.LEAVE -> Geofence.GEOFENCE_TRANSITION_EXIT
            },
        )
        .setNotificationResponsiveness(RESPONSIVENESS_MS)
        .build()

    companion object {
        private const val TAG = "Geofences"
        private const val PREFS = "geofences"
        private const val KEY_REGISTERED = "registered"
        const val ACTION_GEOFENCE = "com.wingman.app.action.GEOFENCE"
        private const val RESPONSIVENESS_MS = 60_000
        private const val SYNC_TIMEOUT_MS = 20_000L
    }
}

/** Awaits a Play services task without the kotlinx-coroutines-play-services dependency. */
internal suspend fun <T> GmsTask<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        val e = task.exception
        when {
            e != null -> cont.resumeWithException(e)
            task.isCanceled -> cont.cancel()
            else -> cont.resume(task.result)
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class LocationModule {
    /** Every task write keeps its geofence in step. */
    @Binds
    @IntoSet
    abstract fun geofences(manager: GeofenceManager): TaskChangeListener
}

internal fun Context.hasPermission(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
