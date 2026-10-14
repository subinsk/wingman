package com.wingman.app.location

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.hilt.work.HiltWorker
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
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
import com.wingman.app.domain.location.FenceSpec
import com.wingman.app.domain.location.fenceChangeMatters
import com.wingman.app.domain.location.forceFenceSyncOnStart
import com.wingman.app.domain.location.planFenceSync
import com.wingman.app.domain.location.selectFences
import dagger.Binds
import dagger.Module
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** How a sync ended. */
enum class FenceSyncResult {
    DONE,

    /** No fine + background location: nothing registered (and anything registered removed). */
    NO_PERMISSION,

    /** Location services are off (GEOFENCE_NOT_AVAILABLE): nothing registered until they're back on. */
    LOCATION_OFF,

    /** Play services failed, or there were too many fences: a forced re-sync is worth retrying. */
    RETRY,
}

/**
 * Registers Play services geofences for location reminders. Room is the source of truth: every sync computes the
 * fences that should exist ([selectFences]: open tasks with a place, at most 100, nearest due first) and adds or
 * removes the difference from what's registered (kept in prefs, request id → signature).
 *
 * - Hangs off [TaskChangeListener], so adding, editing, completing, snoozing or deleting a task updates its fence.
 *   The sync runs on its own scope (writes and Undo don't wait); whether a change matters is decided under the lock,
 *   and a delete always syncs, so an Undo right after an add can't leave a fence behind.
 * - Play services drops every fence on reboot, app update, force-stop and when location is turned off. A **forced**
 *   sync removes everything by PendingIntent (including fences prefs don't know about) and adds the set again:
 *   [onAppStart] forces only when the PendingIntent sentinel is gone (reboot, force-stop), [GeofenceRescheduleReceiver]
 *   forces after boot and app updates (through [GeofenceSyncWorker], not inside the receiver's few seconds), the
 *   daily reminder sweep forces once a day, and location coming back on (a runtime PROVIDERS_CHANGED receiver while
 *   the process lives, plus a plain sync each time the app comes to the foreground) re-adds them.
 * - A failure, or too many fences, is retried by [GeofenceSyncWorker] with backoff, forced.
 * - Needs fine and background location ([LocationHelper.canGeofence]); the UI calls [onPermissionChanged] after a
 *   grant.
 * - One explicit, **mutable** PendingIntent (Play services fills in the event extras), to [GeofenceBroadcastReceiver].
 * - No initial trigger: a fence added while you're already there doesn't fire at once; it fires on the next arrival
 *   (or leaving).
 */
@Singleton
class GeofenceManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val memoryDao: MemoryDao,
    private val clock: Clock,
) : TaskChangeListener {

    private val client by lazy { LocationServices.getGeofencingClient(context) }
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Log.w(TAG, "Geofence work failed", e) },
    )

    private fun fenceIntent() = Intent(context, GeofenceBroadcastReceiver::class.java).setAction(ACTION_GEOFENCE)

    private val pendingIntent: PendingIntent by lazy {
        PendingIntent.getBroadcast(context, 0, fenceIntent(), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
    }

    override suspend fun onTaskChanged(change: TaskChange) {
        scope.launch {
            run(force = false) { registered ->
                fenceChangeMatters((change as? TaskChange.Saved)?.task, registered.keys)
            }
        }
    }

    /**
     * Process start: a forced re-sync when the fences may have been wiped (the PendingIntent sentinel is gone, as after
     * a reboot or force-stop, like the reminders' sentinel) and some were registered ([forceFenceSyncOnStart]), else a
     * plain sync. Everything, the sentinel check included, runs off the main thread.
     */
    fun onAppStart() {
        scope.launch { run(force = forceFenceSyncOnStart(fencesMayBeMissing(), registered().isNotEmpty())) }
    }

    /**
     * Main thread, once (WingmanApp): a plain sync each time the app comes to the foreground (location or permission
     * may have changed in Settings), and a runtime PROVIDERS_CHANGED receiver (manifest receivers don't get it on
     * API 26+) that re-adds the fences when location comes back on while the process lives.
     */
    fun observeForeground() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    scope.launch { run(force = false) }
                }
            },
        )
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val on = c.getSystemService(LocationManager::class.java)?.isLocationEnabled == true
                if (on && LocationHelper.canGeofence(c)) GeofenceSyncWorker.enqueue(c, force = true)
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** For the UI after the user grants (or revokes) location: re-syncs, forced, in the background. */
    fun onPermissionChanged() = GeofenceSyncWorker.enqueue(context, force = true)

    /** Adds and removes what changed (Settings, Debug). */
    suspend fun syncNow(): FenceSyncResult = sync(force = false)

    /** Removes everything and adds the set again (the daily sweep, Debug, [GeofenceSyncWorker]). */
    suspend fun reRegisterAll(): FenceSyncResult = sync(force = true)

    /** The PendingIntent is gone: a reboot or force-stop wiped it, and Play services dropped the fences with it. */
    fun fencesMayBeMissing(): Boolean =
        PendingIntent.getBroadcast(context, 0, fenceIntent(), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_MUTABLE) == null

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

    /** [sync] with a time limit; anything but DONE / NO_PERMISSION / LOCATION_OFF hands over to the retry worker. */
    private suspend fun run(force: Boolean, relevant: (Map<String, String>) -> Boolean = { true }) {
        val result = withTimeoutOrNull(SYNC_TIMEOUT_MS) { sync(force, relevant) } ?: FenceSyncResult.RETRY
        if (result == FenceSyncResult.RETRY) GeofenceSyncWorker.enqueue(context, force = true)
    }

    /**
     * One sync under the lock. [relevant] (given the registered set) says whether this call has anything to do; it's
     * decided inside the lock, so it sees the result of the sync before it. Never throws except cancellation.
     */
    @SuppressLint("MissingPermission") // canGeofence() is checked first.
    suspend fun sync(force: Boolean, relevant: (Map<String, String>) -> Boolean = { true }): FenceSyncResult = lock.withLock {
        try {
            if (!force && !relevant(registered())) return@withLock FenceSyncResult.DONE
            val tasks = memoryDao.openWithLocation().map { it.toDomain() }
            if (!LocationHelper.canGeofence(context)) {
                if (registered().isNotEmpty() || force) {
                    runCatching { client.removeGeofences(pendingIntent).awaitTask() }
                    forgetRegistered()
                }
                if (tasks.isNotEmpty()) Log.i(TAG, "${tasks.size} location reminders wait for location permission")
                return@withLock FenceSyncResult.NO_PERMISSION
            }
            if (force) {
                // By PendingIntent: also removes fences an earlier add registered without prefs knowing.
                client.removeGeofences(pendingIntent).awaitTask()
                forgetRegistered()
            }
            val current = registered()
            val plan = planFenceSync(selectFences(tasks, clock.millis()), current)
            if (plan.isEmpty) return@withLock FenceSyncResult.DONE
            val now = current.toMutableMap()
            if (plan.remove.isNotEmpty()) {
                client.removeGeofences(plan.remove).awaitTask()
                plan.remove.forEach { now.remove(it) }
                save(now)
            }
            if (plan.add.isNotEmpty()) {
                val request = GeofencingRequest.Builder()
                    .setInitialTrigger(0)
                    .addGeofences(plan.add.map(::geofence))
                    .build()
                client.addGeofences(request, pendingIntent).awaitTask()
                plan.add.forEach { now[it.requestId] = it.signature }
                save(now)
            }
            Log.i(TAG, "Geofences: ${now.size} registered (+${plan.add.size} −${plan.remove.size})")
            FenceSyncResult.DONE
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            Log.w(TAG, "Geofence sync failed: ${GeofenceStatusCodes.getStatusCodeString(e.statusCode)}")
            when (e.statusCode) {
                GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE -> {
                    // Location is off: they come back on PROVIDERS_CHANGED, the next foreground or the daily sweep.
                    forgetRegistered()
                    FenceSyncResult.LOCATION_OFF
                }
                else -> FenceSyncResult.RETRY // including GEOFENCE_TOO_MANY_GEOFENCES: a forced sync clears strays
            }
        } catch (e: Exception) {
            Log.w(TAG, "Geofence sync failed", e)
            FenceSyncResult.RETRY
        }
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

/**
 * A geofence sync outside a receiver's few seconds: after boot and app updates, location coming back on, a permission
 * change, and as the retry (exponential backoff, at most [MAX_ATTEMPTS] tries) when Play services failed or there were
 * too many fences.
 */
@HiltWorker
class GeofenceSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val manager: GeofenceManager,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val result = manager.sync(force = inputData.getBoolean(KEY_FORCE, true))
        Log.i("Geofences", "Sync worker: $result (attempt ${runAttemptCount + 1})")
        return if (result == FenceSyncResult.RETRY && runAttemptCount + 1 < MAX_ATTEMPTS) Result.retry() else Result.success()
    }

    companion object {
        const val NAME = "geofence-sync"
        private const val KEY_FORCE = "force"
        private const val MAX_ATTEMPTS = 5

        fun enqueue(context: Context, force: Boolean) {
            val request = OneTimeWorkRequestBuilder<GeofenceSyncWorker>()
                .setInputData(workDataOf(KEY_FORCE to force))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
        }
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
