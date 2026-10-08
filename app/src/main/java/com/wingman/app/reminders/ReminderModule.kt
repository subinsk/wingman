package com.wingman.app.reminders

import com.wingman.app.data.TaskChangeListener
import com.wingman.app.data.TaskStateReset
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

@Module
@InstallIn(SingletonComponent::class)
abstract class ReminderModule {
    /** Every task write re-arms that task's reminders. */
    @Binds
    @IntoSet
    abstract fun reminderScheduler(scheduler: ReminderScheduler): TaskChangeListener

    /** A replace-restore clears per-task-id reminder state first (backup). */
    @Binds
    abstract fun taskStateReset(scheduler: ReminderScheduler): TaskStateReset
}
