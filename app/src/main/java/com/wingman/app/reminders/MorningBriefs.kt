package com.wingman.app.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.wingman.app.MainActivity
import com.wingman.app.data.db.TaskDao
import com.wingman.app.data.toDomain
import com.wingman.app.domain.DEFAULT_BRIEF_TIME
import com.wingman.app.domain.briefDelivery
import com.wingman.app.domain.briefHandledDayOnChange
import com.wingman.app.domain.morningBrief
import com.wingman.app.domain.nextBriefAt
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The morning brief's settings (SharedPreferences `morning-brief`): off by default, 08:00 by default. Every change
 * re-arms (or cancels) the brief's alarm. For the Settings screen: collect [enabled] and [time], call [setEnabled]
 * and [setTime].
 */
@Singleton
class BriefSettings @Inject constructor(
    @ApplicationContext context: Context,
    private val alarm: MorningBriefAlarm,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _time = MutableStateFlow(readTime())
    val time: StateFlow<LocalTime> = _time.asStateFlow()

    fun setEnabled(value: Boolean) {
        prefs.edit { putBoolean(KEY_ENABLED, value) }
        _enabled.value = value
        // Turning it on after today's time doesn't send one straight away; it starts tomorrow.
        if (value) skipTodayIfPassed()
        reschedule(catchUp = false)
    }

    /** Minutes are kept; seconds are dropped. */
    fun setTime(value: LocalTime) {
        val time = value.withSecond(0).withNano(0)
        prefs.edit { putString(KEY_TIME, time.toString()) }
        _time.value = time
        if (_enabled.value) skipTodayIfPassed()
        reschedule(catchUp = false)
    }

    /**
     * See [briefHandledDayOnChange]: persisted, so a later catch-up re-arm doesn't post today's brief anyway. Kept
     * apart from [lastPostedOn] and replaced on every change, so moving the time to later today (after switching
     * on late) still sends today's brief, while one that really went out is never sent twice.
     */
    private fun skipTodayIfPassed() {
        val day = briefHandledDayOnChange(alarm.now(), ZoneId.systemDefault(), _time.value)
        // From the Settings screen (main thread): apply, not commit. The alarm below is set for tomorrow either way.
        prefs.edit { if (day != null) putString(KEY_SKIPPED_ON, day.toString()) else remove(KEY_SKIPPED_ON) }
    }

    /** The local day the last brief went out (in the zone of that moment), or null. */
    fun lastPostedOn(): LocalDate? = readDay(KEY_LAST_POSTED)

    /** The day switching the brief on (or moving it) after its time skipped, or null ([briefHandledDayOnChange]). */
    fun skippedOn(): LocalDate? = readDay(KEY_SKIPPED_ON)

    private fun readDay(key: String): LocalDate? = prefs.getString(key, null)?.let {
        runCatching { LocalDate.parse(it) }.getOrNull()
    }

    /**
     * Committed, not applied: the process may be gone the moment the worker returns, and a lost write would let
     * the next start's catch-up post the same day's brief again. Called off the main thread.
     */
    internal fun markPosted(day: LocalDate) = prefs.edit(commit = true) { putString(KEY_LAST_POSTED, day.toString()) }

    /**
     * Arms the next brief, or cancels it when the brief is off. [catchUp]: if today's brief should have gone out
     * in the last few hours and didn't (reboot, force-stop), it goes out now (see [nextBriefAt]).
     */
    fun reschedule(catchUp: Boolean = true) {
        if (!_enabled.value) {
            alarm.cancel()
            return
        }
        alarm.arm(_time.value, lastPosted = if (catchUp) lastPostedOn() else alarm.today(), skippedOn = skippedOn())
    }

    private fun readTime(): LocalTime = prefs.getString(KEY_TIME, null)?.let {
        try {
            LocalTime.parse(it)
        } catch (e: DateTimeParseException) {
            null
        }
    } ?: DEFAULT_BRIEF_TIME

    private companion object {
        const val PREFS = "morning-brief"
        const val KEY_ENABLED = "enabled"
        const val KEY_TIME = "time"
        const val KEY_LAST_POSTED = "last_posted_on"
        const val KEY_SKIPPED_ON = "skipped_on"
    }
}

/**
 * The brief's daily alarm: one **non-wakeup exact** alarm (`RTC`), like the widget's. It fires on time when the
 * phone is awake; when it's asleep in Doze, it fires the moment the phone wakes (the user picks it up), which is
 * when a brief is worth reading anyway, and it never wakes the phone for a low-importance notification. With
 * exact alarms off (Android 12 only) it uses a 10-minute window. Cleared by reboot and force-stop like every
 * alarm; boot, time changes, the daily sweep and app start re-arm it (with a catch-up, see [nextBriefAt]).
 */
@Singleton
class MorningBriefAlarm @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: Clock,
) {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    internal fun now(): Instant = clock.instant()

    internal fun today(): LocalDate = clock.instant().atZone(ZoneId.systemDefault()).toLocalDate()

    fun arm(time: LocalTime, lastPosted: LocalDate?, skippedOn: LocalDate? = null) {
        val at = nextBriefAt(clock.instant(), ZoneId.systemDefault(), time, lastPosted, skippedOn)
        val pending = pendingIntent(scheduledAt = at.toEpochMilli())
        try {
            if (alarms.canScheduleExactAlarms()) {
                alarms.setExact(AlarmManager.RTC, at.toEpochMilli(), pending)
            } else {
                alarms.setWindow(AlarmManager.RTC, at.toEpochMilli(), FALLBACK_WINDOW.toMillis(), pending)
            }
            Log.i(TAG, "Morning brief armed for $at")
        } catch (e: RuntimeException) {
            Log.e(TAG, "Couldn't arm the morning brief", e)
        }
    }

    fun cancel() = alarms.cancel(pendingIntent(scheduledAt = null))

    /** One PendingIntent (same action and component); [scheduledAt] rides along so a late delivery knows its day. */
    private fun pendingIntent(scheduledAt: Long?): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, MorningBriefReceiver::class.java).setAction(ACTION_BRIEF).apply {
            if (scheduledAt != null) putExtra(EXTRA_SCHEDULED_AT, scheduledAt)
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    internal companion object {
        const val ACTION_BRIEF = "com.wingman.app.action.MORNING_BRIEF"
        const val EXTRA_SCHEDULED_AT = "scheduledAt"
        val FALLBACK_WINDOW: Duration = Duration.ofMinutes(10)
    }
}

/** The brief's alarm went off: hand over to [MorningBriefWorker], which posts and arms the next one. */
class MorningBriefReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != MorningBriefAlarm.ACTION_BRIEF) return
        val scheduledAt = intent.getLongExtra(MorningBriefAlarm.EXTRA_SCHEDULED_AT, 0L).takeIf { it > 0 }
        Log.i(TAG, "Morning brief alarm (set for ${scheduledAt?.let { Instant.ofEpochMilli(it) }})")
        MorningBriefWorker.enqueue(context, scheduledAt)
    }
}

/**
 * Posts the morning brief ([morningBrief] over the open tasks) on the quiet "Morning brief" channel, once per day,
 * then arms the next. Skipped when the brief is off, that day's already went out (an alarm delivered twice), or it
 * arrived more than 12 hours late ([briefDelivery]); the day counted is the one the alarm was set for.
 * Reads Room directly, like the reminder scheduler. Never touches the model.
 */
@HiltWorker
class MorningBriefWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val taskDao: TaskDao,
    private val notifier: ReminderNotifier,
    private val settings: BriefSettings,
    private val clock: Clock,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        val force = inputData.getBoolean(KEY_FORCE, false)
        val now = clock.instant()
        val zone = ZoneId.systemDefault()
        val scheduledAt = inputData.getLong(KEY_SCHEDULED_AT, 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        val delivery = briefDelivery(scheduledAt, now, zone, settings.lastPostedOn(), settings.skippedOn())
        if (force || (settings.enabled.value && delivery.post)) {
            val brief = morningBrief(taskDao.getOpen().map { it.toDomain() }, now, zone)
            val shown = notifier.showBrief(brief, now)
            Log.i(TAG, "Morning brief (${brief.count} today, shown: $shown, forced: $force)")
        } else if (!force) {
            Log.i(TAG, "Morning brief for ${delivery.day} skipped (off, already sent, or delivered too late)")
        }
        if (!force) {
            // Recorded even when notifications are blocked or it came too late, so a re-arm can't fire it again.
            if (settings.enabled.value) settings.markPosted(delivery.day)
            settings.reschedule()
        }
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Morning brief failed", e)
        Result.retry()
    }

    companion object {
        const val NAME = "morning-brief"
        private const val KEY_FORCE = "force"
        private const val KEY_SCHEDULED_AT = "scheduledAt"

        /** From the alarm: expedited (it's a moment the user asked for), one at a time. */
        fun enqueue(context: Context, scheduledAt: Long? = null) {
            val request = OneTimeWorkRequestBuilder<MorningBriefWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .apply { if (scheduledAt != null) setInputData(workDataOf(KEY_SCHEDULED_AT to scheduledAt)) }
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)
        }

        /** Debug: posts a brief now whatever the settings say, and leaves the schedule alone. */
        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<MorningBriefWorker>()
                .setInputData(workDataOf(KEY_FORCE to true))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("$NAME-debug", ExistingWorkPolicy.REPLACE, request)
        }
    }
}

/** Tapping the brief opens the app on Home. */
object BriefIntents {
    const val ACTION_OPEN_HOME = "com.wingman.app.action.OPEN_HOME"

    fun openHome(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_HOME)
            .setData(Uri.parse("wingman://home"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** For MainActivity: whether [intent] is a brief tap (not a replay from Recents). */
    fun isOpenHome(intent: Intent?): Boolean =
        intent?.action == ACTION_OPEN_HOME && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
}
