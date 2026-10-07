package com.wingman.app.reminders

import com.wingman.app.data.TaskChangeListener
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
}
