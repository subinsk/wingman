package com.wingman.app.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object ChatRoute

@Serializable
data object TaskListRoute

/** [taskId] 0 means a new task (Room ids start at 1). */
@Serializable
data class TaskEditRoute(val taskId: Long = NEW_TASK) {
    companion object {
        const val NEW_TASK = 0L
    }
}

@Serializable
data object SettingsRoute

@Serializable
data object DebugRoute
