package com.wingman.app.widget

import android.content.Context
import android.util.Log
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import com.wingman.app.domain.canCompleteFromWidget
import kotlinx.coroutines.CancellationException

/** Glance's broadcast receiver for [WingmanWidget] (placement, resize, system update requests). */
class WingmanWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = WingmanWidget()

    /** The last Wingman widget was removed: stop the timed refreshes. */
    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        cancelTimedRefreshes(context)
    }
}

/**
 * A row's ring: completes the task in the background (the app doesn't open). Runs in Glance's callback
 * receiver, so it needs no widget session.
 *
 * The tap is checked against the occurrence the row showed ([canCompleteFromWidget], like M2's notification
 * Done), not the row's `updatedAt`: a reminder firing can bump `updatedAt` (it ends a snooze) without moving
 * the task, and that shouldn't make the ring do nothing. Once the task is completed it's on another occurrence
 * (or finished), so a double tap or a stale row can't complete the next one too. Completing then goes through
 * [com.wingman.app.ui.tasks.TaskCompleter] with the current `updatedAt` (in-flight guard, and the repository's
 * check against a write racing this one). Reminders are re-planned by the repository's change listeners, like
 * any completion.
 */
class CompleteTaskAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val taskId = parameters[TaskIdKey] ?: return
        val shownDueAt = parameters[ShownDueAtKey]?.takeIf { it != NO_DUE }
        val deps = widgetEntryPoint(context)
        try {
            val task = deps.taskRepository().get(taskId)
            val done = if (task != null && task.canCompleteFromWidget(shownDueAt)) {
                deps.taskCompleter().complete(taskId, task.updatedAt) != null
            } else {
                false
            }
            Log.i(TAG, "Ring tapped for task $taskId: ${if (done) "completed" else "refused (moved on, or busy)"}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Completing task $taskId from the widget failed", e)
        }
        // Also redraws after a refused tap, so a stale row catches up.
        deps.widgetUpdater().refreshQuietly()
    }
}
