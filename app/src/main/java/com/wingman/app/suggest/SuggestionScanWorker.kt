package com.wingman.app.suggest

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wingman.app.data.SuggestionRepository
import com.wingman.app.domain.suggest.shouldScanOnStart
import com.wingman.app.reminders.DailyWork
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * The daily "Wingman noticed" scan (and once on each app start): new SMS since the last scan and the next two weeks
 * of the calendar, each only when its permission is granted, then housekeeping. Notifications need no scan: the
 * listener sees them as they're posted.
 */
@HiltWorker
class SuggestionScanWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sms: SmsScanner,
    private val calendar: CalendarScanner,
    private val repository: SuggestionRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        val fromSms = if (sms.canRead()) sms.scanSinceLast() else 0
        val fromCalendar = if (calendar.canRead()) calendar.scan() else 0
        repository.prune()
        Log.i(TAG, "Suggestion scan: $fromSms from SMS, $fromCalendar from the calendar")
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Suggestion scan failed", e)
        Result.retry()
    }

    companion object {
        private const val TAG = "Suggestions"
        const val NAME = "suggestion-scan"
        const val NAME_NOW = "suggestion-scan-now"

        /**
         * Daily (KEEP), and a run now if SMS or calendar access is granted (and switched on) and that source wasn't
         * scanned in the last 6 hours ([shouldScanOnStart]). Called on every app start.
         */
        fun schedule(context: Context) {
            DailyWork.enqueue(context, NAME, SuggestionScanWorker::class.java)
            val (lastSms, lastCalendar) = SuggestSettings.lastScans(context)
            // A paused source never records a scan, so it mustn't count as due (or every start would enqueue a run).
            val (smsOn, calendarOn) = SuggestSettings.sourcesOn(context)
            val scan = shouldScanOnStart(
                now = System.currentTimeMillis(),
                lastSmsScan = lastSms,
                lastCalendarScan = lastCalendar,
                smsGranted = smsOn && SuggestPermissions.smsGranted(context),
                calendarGranted = calendarOn && SuggestPermissions.calendarGranted(context),
            )
            if (scan) runNow(context)
        }

        /** A scan now, e.g. right after the user grants SMS or calendar access. */
        fun runNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                NAME_NOW,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequest.from(SuggestionScanWorker::class.java),
            )
        }
    }
}

/**
 * Permission state for the UI. SMS and notification access are **restricted settings** for a sideloaded APK
 * (Android 13+): the request shows "Restricted setting" until the user opens App info ([appDetailsIntent]) → ⋮ →
 * Allow restricted settings (confirmed with the PIN), then asks again.
 */
object SuggestPermissions {
    /** Runtime-requested together: READ_SMS and RECEIVE_SMS. */
    val SMS = arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
    const val CALENDAR = Manifest.permission.READ_CALENDAR

    fun smsGranted(context: Context): Boolean = SMS.all { granted(context, it) }

    fun calendarGranted(context: Context): Boolean = granted(context, CALENDAR)

    fun notificationAccessGranted(context: Context): Boolean = NotificationAccess.isGranted(context)

    /** Wingman's App info page (for "Allow restricted settings", or a permission the system won't ask for again). */
    fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
