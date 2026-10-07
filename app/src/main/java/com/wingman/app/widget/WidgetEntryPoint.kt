package com.wingman.app.widget

import android.content.Context
import com.wingman.app.data.TaskChangeListener
import com.wingman.app.data.TaskRepository
import com.wingman.app.ui.tasks.TaskCompleter
import dagger.Binds
import dagger.Module
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

/**
 * Hilt access for the widget classes Glance instantiates itself ([WingmanWidget], [CompleteTaskAction],
 * [WingmanWidgetReceiver]), which can't take constructor injection.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun widgetData(): WidgetData
    fun widgetUpdater(): WidgetUpdater
    fun taskCompleter(): TaskCompleter
    fun taskRepository(): TaskRepository
}

internal fun widgetEntryPoint(context: Context): WidgetEntryPoint =
    EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java)

@Module
@InstallIn(SingletonComponent::class)
abstract class WidgetModule {
    /** Every task write refreshes the widget. */
    @Binds
    @IntoSet
    abstract fun widgetUpdater(updater: WidgetUpdater): TaskChangeListener
}
