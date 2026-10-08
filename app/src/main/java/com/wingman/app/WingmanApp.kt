package com.wingman.app

import android.app.Application
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.wingman.app.ai.embed.EmbeddingIndexer
import com.wingman.app.location.GeofenceManager
import com.wingman.app.reminders.BriefSettings
import com.wingman.app.reminders.ReminderNotifier
import com.wingman.app.reminders.ReminderScheduler
import com.wingman.app.reminders.ReminderSweepWorker
import com.wingman.app.suggest.SuggestionScanWorker
import com.wingman.app.sync.gmail.GmailSyncController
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
    @Inject lateinit var briefSettings: BriefSettings
    @Inject lateinit var geofences: GeofenceManager
    @Inject lateinit var embeddingIndexer: EmbeddingIndexer
    // Lazy: built off the main thread below (it talks to WorkManager).
    @Inject lateinit var gmailSync: dagger.Lazy<GmailSyncController>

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
        // One alarm, cheap to re-arm: covers a force-stop or reboot that wiped it (with a same-morning catch-up).
        appScope.launch { briefSettings.reschedule() }
        // Off the main thread: the first WorkManager call opens its database, which would delay the first frame.
        appScope.launch { ReminderSweepWorker.schedule(this@WingmanApp) }
        // Labels may have gone stale while the process was dead (a missed midnight run, a reboot).
        widgetUpdater.requestRefresh()
        appScope.launch { WidgetPreviews.publishIfNeeded(this@WingmanApp) }
        // v3. Geofences: a forced re-add only when a reboot or force-stop may have wiped them (sentinel), else a plain
        // sync (off the main thread); then a sync on each return to the foreground and when location comes back on.
        geofences.onAppStart()
        geofences.observeForeground()
        // v3 "Wingman noticed": the daily SMS/calendar scan, plus one now when either permission is granted.
        appScope.launch { SuggestionScanWorker.schedule(this@WingmanApp) }
        // v4 Gmail sync: the daily run exists only while signed in, switched on and consent is current.
        appScope.launch { gmailSync.get().reconcileSchedule() }
        // v3 semantic search: index on coming to the foreground (registering the observer is the only main-thread
        // part) and daily while charging.
        embeddingIndexer.observeForeground()
        appScope.launch { embeddingIndexer.scheduleDaily() }
    }
}
