package com.wingman.app

import android.app.Application
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.wingman.app.reminders.ReminderNotifier
import com.wingman.app.reminders.ReminderScheduler
import com.wingman.app.reminders.ReminderSweepWorker
import com.wingman.app.widget.WidgetPreviews
import com.wingman.app.widget.WidgetUpdater
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class WingmanApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var notifier: ReminderNotifier
    @Inject lateinit var scheduler: ReminderScheduler
    @Inject lateinit var widgetUpdater: WidgetUpdater

    // A failure in start-up work is logged, never rethrown: an uncaught exception here would crash the app
    // on every start.
    private val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.e("WingmanApp", "Start-up work failed", e) },
    )

    // WorkManager's default initializer is removed in the manifest, so it asks for this on first use.
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        notifier.createChannels()
        // Force-stop (Android 15+) and reboots wipe every alarm, and the sentinel with them. Only then is a
        // full re-arm needed here; otherwise per-task reschedules, system broadcasts and the sweep keep up, and
        // an alarm or a notification button waking the process doesn't re-arm everything.
        appScope.launch { if (scheduler.alarmsMayBeMissing()) scheduler.rescheduleAll() }
        // Off the main thread: the first WorkManager call opens its database, which would delay the first frame.
        appScope.launch { ReminderSweepWorker.schedule(this@WingmanApp) }
        // Labels may have gone stale while the process was dead (a missed midnight run, a reboot).
        widgetUpdater.requestRefresh()
        appScope.launch { WidgetPreviews.publishIfNeeded(this@WingmanApp) }
    }
}
