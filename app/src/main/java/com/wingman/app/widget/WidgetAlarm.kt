package com.wingman.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.wingman.app.reminders.runAsync
import dagger.hilt.android.AndroidEntryPoint
import java.time.Duration
import java.time.Instant
import javax.inject.Inject

/**
 * Redraws the widget when a label changes during the day: a timed task turning overdue, or a snooze ending
 * ([com.wingman.app.domain.nextLabelChange]). One **non-wakeup exact** alarm (`RTC`), replaced on every re-arm.
 *
 * Why an alarm and not WorkManager: periodic work honours `setNextScheduleTimeOverride` exactly only before its
 * first run (after that it's at least 15 minutes after the last enqueue), and one-time work goes through
 * JobScheduler's standby quotas. Inexact `set()` may be deferred by up to 75 % of the time until it's due. A
 * non-wakeup exact alarm fires on time while the phone is awake and otherwise on the next wake-up, when
 * someone could see the widget anyway; it never wakes the phone. The app already holds USE_EXACT_ALARM; without
 * exact alarms (Android 12 only) it falls back to a 10-minute window.
 *
 * Like every alarm it's cleared by reboot and force-stop; the boot broadcast and the next app start refresh the
 * widget, which re-arms it.
 */
object WidgetAlarm {
    private const val ACTION = "com.wingman.app.action.WIDGET_REFRESH"
    private val FALLBACK_WINDOW: Duration = Duration.ofMinutes(10)

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, WidgetRefreshReceiver::class.java).setAction(ACTION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Arms the alarm for [at], or cancels it when nothing will change. */
    fun arm(context: Context, at: Instant?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val pending = pendingIntent(context)
        when {
            at == null -> alarms.cancel(pending)
            alarms.canScheduleExactAlarms() -> alarms.setExact(AlarmManager.RTC, at.toEpochMilli(), pending)
            else -> alarms.setWindow(AlarmManager.RTC, at.toEpochMilli(), FALLBACK_WINDOW.toMillis(), pending)
        }
    }

    fun cancel(context: Context) = arm(context, null)

    internal fun matches(intent: Intent) = intent.action == ACTION
}

/** [WidgetAlarm] went off: redraw, then arm the next change. */
@AndroidEntryPoint
class WidgetRefreshReceiver : BroadcastReceiver() {

    @Inject lateinit var updater: WidgetUpdater
    @Inject lateinit var data: WidgetData

    override fun onReceive(context: Context, intent: Intent) {
        if (!WidgetAlarm.matches(intent)) return
        Log.i(TAG, "Timed widget refresh (a label changes now)")
        runAsync {
            updater.refreshQuietly()
            data.armNext()
        }
    }
}
