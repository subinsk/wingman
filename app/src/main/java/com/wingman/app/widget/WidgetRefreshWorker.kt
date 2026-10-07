package com.wingman.app.widget

import android.content.Context
import android.util.Log
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wingman.app.reminders.DailyWork
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import java.time.Instant

/**
 * Redraws the widget just after local midnight, when every day-based label changes ("Today" becomes
 * "Overdue 1d"). One unique periodic work whose next run is pinned to 00:01 with [DailyWork]'s schedule
 * override, re-armed on every run, by each widget session, and after timezone changes (computed in the zone of
 * that moment). The override is only honoured as "at least 15 minutes after the last run", which is fine a day
 * apart; changes during the day use [WidgetAlarm] instead. Doze can delay the run; app start and every task
 * write refresh the widget anyway.
 */
@HiltWorker
class WidgetRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val updater: WidgetUpdater,
    private val data: WidgetData,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        if (GlanceAppWidgetManager(applicationContext).getGlanceIds(WingmanWidget::class.java).isNotEmpty()) {
            updater.refresh()
            data.armNext()
        }
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Scheduled widget refresh failed", e)
        Result.retry()
    }

    companion object {
        const val NAME = "widget-refresh"

        /** UPDATE keeps a running worker going and moves the next run to [at]. */
        fun schedule(context: Context, at: Instant) = DailyWork.enqueue(
            context, NAME, WidgetRefreshWorker::class.java, nextRunAt = at, policy = ExistingPeriodicWorkPolicy.UPDATE,
        )

        /** The last widget was removed. */
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(NAME)
        }
    }
}
