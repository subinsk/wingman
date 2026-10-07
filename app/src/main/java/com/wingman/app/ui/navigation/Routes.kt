package com.wingman.app.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

/**
 * [focusInput]: focus the input bar and show the keyboard on arrival (the widget's "+").
 * [message]: a sentence typed on Home, sent as soon as Chat opens. [query]: a question chip's
 * [com.wingman.app.ai.QueryFilter] wire value, answered in code with [message] as the user's bubble.
 */
@Serializable
data class ChatRoute(val focusInput: Boolean = false, val message: String? = null, val query: String? = null)

@Serializable
data object TaskListRoute

/**
 * [taskId] 0 means a new task (Room ids start at 1). For a new task:
 * - [title] prefills the title (the AI fallback opens the form with the raw sentence);
 * - [prefill] is a whole form ([com.wingman.app.ui.tasks.TaskForm.encode]): the AI card's Edit, "Add a bill";
 * - [sourceText] marks the saved task as made by the AI from that sentence;
 * - [aiCard] is the Chat card that opened the form, told when the form is saved.
 */
@Serializable
data class TaskEditRoute(
    val taskId: Long = NEW_TASK,
    val title: String? = null,
    val prefill: String? = null,
    val sourceText: String? = null,
    val aiCard: Long? = null,
) {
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
