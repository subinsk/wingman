package com.wingman.app.reminders

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wingman.app.location.GeofenceManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import java.time.Duration
import java.time.Instant

/** The daily safety sweep: re-arms every reminder from Room (and the morning brief) in case an alarm was lost. */
@HiltWorker
class ReminderSweepWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val scheduler: ReminderScheduler,
    private val briefSettings: BriefSettings,
    private val geofences: GeofenceManager,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        val armed = scheduler.rescheduleAll()
        briefSettings.reschedule()
        // v3: Play services can drop fences without telling us; a daily forced re-add catches it (it never throws).
        val fences = geofences.reRegisterAll()
        Log.i(TAG, "Daily sweep: $armed alarms armed, geofences $fences")
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Daily sweep failed", e)
        Result.retry()
    }

    companion object {
        const val NAME = "reminder-sweep"

        /** Called on every app start; KEEP leaves an existing schedule alone. */
        fun schedule(context: Context) = DailyWork.enqueue(context, NAME, ReminderSweepWorker::class.java)

        /** Debug: runs the sweep once through WorkManager (checks the Hilt worker factory end to end). */
        fun runOnce(context: Context) {
            WorkManager.getInstance(context).enqueue(OneTimeWorkRequest.from(ReminderSweepWorker::class.java))
        }
    }
}

/**
 * Unique once-a-day periodic work. Reused by M3's midnight widget refresh: pass [nextRunAt] (re-applied on
 * each run with [ExistingPeriodicWorkPolicy.UPDATE]) to pin the next run to a wall-clock time.
 */
object DailyWork {
    fun enqueue(
        context: Context,
        name: String,
        worker: Class<out ListenableWorker>,
        nextRunAt: Instant? = null,
        policy: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.KEEP,
    ) {
        val request = PeriodicWorkRequest.Builder(worker, Duration.ofHours(24)).apply {
            if (nextRunAt != null) setNextScheduleTimeOverride(nextRunAt.toEpochMilli())
        }.build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(name, policy, request)
    }
}
