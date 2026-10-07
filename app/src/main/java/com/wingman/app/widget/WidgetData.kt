package com.wingman.app.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetManager
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.WidgetSummary
import com.wingman.app.domain.nextLabelChange
import com.wingman.app.domain.nextMidnightRun
import com.wingman.app.domain.widgetSummary
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** What a widget session shows, kept current while the session runs, and the timed refreshes it needs. */
@Singleton
class WidgetData @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: TaskRepository,
    private val updater: WidgetUpdater,
    private val clock: Clock,
) {
    /**
     * The summary, recomputed on every task write and every [WidgetUpdater.ticks] bump, with "now" and the
     * zone read at that moment (so a timezone change shows up on the next refresh). Whenever the next
     * label change or the next midnight moves, the timed refreshes are re-armed.
     */
    fun summaries(): Flow<WidgetSummary> {
        var armed: Arming? = null
        return combine(repository.observeOpenTasks(), updater.ticks) { tasks, _ ->
            widgetSummary(tasks, clock.instant(), ZoneId.systemDefault())
        }
            .distinctUntilChanged()
            .onEach { summary ->
                val next = Arming(summary.nextChangeAt, nextMidnightRun(clock.instant(), ZoneId.systemDefault()))
                if (next != armed) {
                    arm(next)
                    armed = next
                }
            }
    }

    /**
     * Re-arms both timed refreshes from the current tasks, without waiting for a widget session (after a
     * timed refresh runs). Cancels them when no widget is placed.
     */
    suspend fun armNext() {
        if (GlanceAppWidgetManager(context).getGlanceIds(WingmanWidget::class.java).isEmpty()) {
            cancelTimedRefreshes(context)
            return
        }
        val tasks = repository.observeOpenTasks().first()
        val now = clock.instant()
        arm(Arming(nextLabelChange(tasks, now), nextMidnightRun(now, ZoneId.systemDefault())))
    }

    private fun arm(arming: Arming) {
        WidgetAlarm.arm(context, arming.change)
        WidgetRefreshWorker.schedule(context, arming.midnight)
    }

    /** The intra-day label change ([WidgetAlarm]) and the nightly run ([WidgetRefreshWorker]). */
    private data class Arming(val change: Instant?, val midnight: Instant)
}

/** The last widget was removed: no more timed refreshes. */
fun cancelTimedRefreshes(context: Context) {
    WidgetAlarm.cancel(context)
    WidgetRefreshWorker.cancel(context)
}
