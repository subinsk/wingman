package com.wingman.app.widget

import android.content.Context
import android.util.Log
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import com.wingman.app.data.TaskChange
import com.wingman.app.data.TaskChangeListener
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

internal const val TAG = "WingmanWidget"

/**
 * Redraws the home screen widget. Hangs off [TaskChangeListener], so every task write refreshes it; also
 * called on app start, after clock or timezone changes ([com.wingman.app.reminders.RescheduleReceiver]), when
 * labels change with time ([WidgetRefreshWorker] just after midnight, [WidgetAlarm] when a task turns overdue
 * or a snooze ends), and at the end of the reminder and notification-action receivers.
 *
 * - The listener doesn't wait for the redraw (the app's Undo snackbar waits for listeners). Receivers that
 *   end with `goAsync` can't rely on that, since the process may be frozen right after; they await
 *   [refreshQuietly] instead.
 * - Bursts are folded together by a [Coalescer].
 * - [ticks] tells a widget session that is still running to recompute with a fresh "now"; Glance's
 *   `update` doesn't restart a running session, and Room's flow only fires on writes. A session that has
 *   ended is simply started again by `updateAll`, and reads everything fresh.
 * - Does nothing when no widget is placed.
 *
 * Depends only on the context: the repository depends on this listener, so it can't depend on the
 * repository ([WidgetData] reads the tasks).
 */
@Singleton
class WidgetUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
) : TaskChangeListener {

    private val _ticks = MutableStateFlow(0L)
    val ticks: StateFlow<Long> = _ticks.asStateFlow()

    private val coalescer = Coalescer(::refreshNow)

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.e(TAG, "Widget refresh failed", e) },
    )

    /** Doesn't hold up the write that triggered it (the app's Undo snackbar waits for listeners). */
    override suspend fun onTaskChanged(change: TaskChange) {
        requestRefresh()
    }

    /** Fire and forget; failures are logged. */
    fun requestRefresh() {
        scope.launch { coalescer.run() }
    }

    /** Refreshes and waits for it; throws on failure (the worker retries). */
    suspend fun refresh() = coalescer.run()

    /** Refreshes and waits for it; failures are logged, for receivers that must not throw. */
    suspend fun refreshQuietly() {
        try {
            refresh()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Widget refresh failed", e)
        }
    }

    private suspend fun refreshNow() {
        if (GlanceAppWidgetManager(context).getGlanceIds(WingmanWidget::class.java).isEmpty()) return
        _ticks.update { it + 1 }
        WingmanWidget().updateAll(context)
    }
}
