package com.wingman.app.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

/** [focusInput]: focus the input bar and show the keyboard on arrival (the widget's "+"). */
@Serializable
data class ChatRoute(val focusInput: Boolean = false)

@Serializable
data object TaskListRoute

/**
 * [taskId] 0 means a new task (Room ids start at 1). [title] prefills a new task's title; M4 uses it to
 * open the form with the raw sentence when the AI can't parse it.
 */
@Serializable
data class TaskEditRoute(val taskId: Long = NEW_TASK, val title: String? = null) {
    companion object {
        const val NEW_TASK = 0L
    }
}

@Serializable
data object SettingsRoute

@Serializable
data object DebugRoute

/** Something outside the app asked MainActivity to open a screen. */
sealed interface LaunchRequest {
    /** A reminder notification or a widget row: the task's edit screen. */
    data class OpenTask(val taskId: Long) : LaunchRequest

    /** The widget's "+": Chat with the input bar focused. */
    data object QuickAdd : LaunchRequest
}
