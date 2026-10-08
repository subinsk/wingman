package com.wingman.app.data

import com.wingman.app.domain.Task
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds

/** What changed, as reported by [TaskRepository] after the write has committed. */
sealed interface TaskChange {
    /** Added, edited, completed, or a completion undone. [task] is the saved state. */
    data class Saved(val task: Task) : TaskChange

    data class Deleted(val taskId: Long) : TaskChange

    /** Many tasks at once (sample data, clear all): re-read everything. */
    data object All : TaskChange
}

/**
 * Hook for side effects of task changes, bound with `@Binds @IntoSet`: the reminder scheduler
 * (`reminders/ReminderModule`) and the widget refresh (`widget/WidgetModule`). Listeners run on the caller's
 * coroutine after the database write, in no set order.
 */
fun interface TaskChangeListener {
    suspend fun onTaskChanged(change: TaskChange)
}

/**
 * Side state kept per task id outside Room (shown reminders, remembered catch-up times), wiped before a backup
 * *replaces* every task, since the restored tasks reuse ids. Bound to the reminder scheduler.
 */
fun interface TaskStateReset {
    suspend fun forgetAllTaskState()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class TaskChangeModule {
    /** Declares the set so it can be empty until M2/M3 add listeners. */
    @Multibinds
    abstract fun taskChangeListeners(): Set<TaskChangeListener>
}
