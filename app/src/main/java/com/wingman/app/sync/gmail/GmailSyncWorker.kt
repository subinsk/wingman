package com.wingman.app.sync.gmail

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wingman.app.data.SuggestionRepository
import com.wingman.app.domain.suggest.SuggestionSource
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import java.io.IOException
import java.time.Clock
import java.time.Duration

/**
 * Gmail read-only sync (v4): reads new mail since the last successful sync and offers bills, renewals and
 * appointments to the "Wingman noticed" inbox as GMAIL suggestions. Nothing becomes a task without the user's Add.
 *
 * Daily while charging on an unmetered network ([schedulePeriodic]), and on demand from Settings ([runNow],
 * expedited, any network). Does nothing unless signed in, the switch is on and consent is current. The watermark
 * moves only after a complete run. When Google wants consent again, it marks [GmailSnapshot.needsReconsent], posts
 * one quiet notification and stops until the user signs in from Settings.
 */
@HiltWorker
class GmailSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val prefs: GmailPrefs,
    private val auth: GmailAuth,
    private val notifier: GmailNotifier,
    private val suggestions: SuggestionRepository,
    private val clock: Clock,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val snapshot = prefs.current
        val email = snapshot.email
        if (email == null || !snapshot.enabled || snapshot.needsReconsent) {
            Log.i(TAG, "Gmail sync skipped: signedIn=${email != null} enabled=${snapshot.enabled} reconsent=${snapshot.needsReconsent}")
            return Result.success()
        }
        // The daily run and "Sync now" can overlap: the second one has nothing to add.
        if (!RUN_LOCK.tryLock()) return Result.success()
        try {
            return sync(email, snapshot.cursor)
        } finally {
            RUN_LOCK.unlock()
        }
    }

    private suspend fun sync(email: String, cursor: SyncCursor): Result {
        val client = GmailClient(UrlConnectionTransport(), AuthTokenSource(auth, email))
        val sink = SuggestionSink { key, candidate, text, origin, zone ->
            suggestions.offer(SuggestionSource.GMAIL, key, candidate, text, origin, zone)
        }
        return try {
            val outcome = GmailSyncRun(client, sink, clock).run(cursor) { isStopped }
            val status = when {
                outcome.aborted -> SyncStatus.FAILED
                outcome.completed -> SyncStatus.OK
                else -> SyncStatus.PARTIAL
            }
            val note = when {
                outcome.aborted -> "Couldn't reach Gmail; I'll try again later"
                outcome.errors > 0 -> "${outcome.errors} of ${outcome.listed} emails didn't load; I'll retry them next time"
                !outcome.completed -> "Stopped early; I'll pick up from here next time"
                outcome.backfillLeft -> "Lots of mail; I'll read the older ones on the next runs"
                else -> null
            }
            // The cursor is right as returned: it only moved for what was read completely.
            prefs.recordRun(
                SyncSummary(clock.millis(), status, outcome.added, outcome.read, outcome.errors, note),
                cursor = outcome.cursor,
                completedAt = if (outcome.completed) clock.millis() else null,
            )
            Log.i(
                TAG,
                "Gmail sync $status: after=${outcome.afterEpochSeconds} listed=${outcome.listed} read=${outcome.read} " +
                    "skipped=${outcome.skipped} malformed=${outcome.malformed} candidates=${outcome.candidates} " +
                    "added=${outcome.added} errors=${outcome.errors} capped=${outcome.capped} " +
                    "backfillLeft=${outcome.backfillLeft} aborted=${outcome.aborted}",
            )
            if (outcome.aborted && runAttemptCount < MAX_ATTEMPTS - 1) Result.retry() else Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ReconsentNeededException) {
            Log.i(TAG, "Gmail sync stopped: consent needed")
            prefs.setNeedsReconsent(true)
            prefs.recordRun(SyncSummary(clock.millis(), SyncStatus.NEEDS_SIGN_IN, 0, 0, 0, "Sign in again to keep Gmail sync going"))
            notifier.showReconsent()
            Result.success()
        } catch (e: AuthUnavailableException) {
            Log.w(TAG, "Gmail sync stopped: ${e.failure}")
            if (e.failure == AuthFailure.NOT_CONFIGURED) prefs.setNotConfigured(true)
            prefs.recordRun(SyncSummary(clock.millis(), SyncStatus.FAILED, 0, 0, 1, describe(e.failure)))
            Result.success()
        } catch (e: IOException) {
            val reason = (e as? GmailHttpException)?.let { "Gmail said ${it.code}${it.reason?.let { r -> " ($r)" } ?: ""}" }
                ?: "Couldn't reach Gmail"
            Log.w(TAG, "Gmail sync failed (attempt ${runAttemptCount + 1}): $reason")
            prefs.recordRun(SyncSummary(clock.millis(), SyncStatus.FAILED, 0, 0, 1, reason))
            if (runAttemptCount < MAX_ATTEMPTS - 1) Result.retry() else Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Gmail sync failed: ${e.javaClass.simpleName}")
            prefs.recordRun(SyncSummary(clock.millis(), SyncStatus.FAILED, 0, 0, 1, "Something went wrong on my side"))
            Result.failure()
        }
    }

    companion object {
        private const val TAG = "GmailSync"
        const val NAME_PERIODIC = "gmail-sync"
        const val NAME_NOW = "gmail-sync-now"
        private const val MAX_ATTEMPTS = 3
        private val RUN_LOCK = Mutex()

        fun describe(failure: AuthFailure): String = when (failure) {
            AuthFailure.NOT_CONFIGURED -> "This build isn't registered in the Google Cloud project yet"
            AuthFailure.PLAY_SERVICES -> "Google Play services isn't available"
            AuthFailure.NETWORK -> "Couldn't reach Google"
            AuthFailure.CANCELLED, AuthFailure.SCOPE_DENIED -> "Gmail access wasn't granted"
            AuthFailure.OTHER -> "Google sign-in didn't work"
        }

        /** Daily, while charging on Wi-Fi (or another unmetered network). [policy] UPDATE re-applies the constraints. */
        fun schedulePeriodic(context: Context, policy: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.KEEP) {
            val request = PeriodicWorkRequestBuilder<GmailSyncWorker>(Duration.ofHours(24))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresCharging(true)
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, Duration.ofMinutes(30))
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME_PERIODIC, policy, request)
        }

        /** "Sync now": expedited when the quota allows, any network, no charging needed. A second tap is ignored. */
        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<GmailSyncWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, Duration.ofMinutes(1))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME_NOW, ExistingWorkPolicy.KEEP, request)
        }

        fun cancelAll(context: Context) {
            WorkManager.getInstance(context).apply {
                cancelUniqueWork(NAME_PERIODIC)
                cancelUniqueWork(NAME_NOW)
            }
        }
    }
}
