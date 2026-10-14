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
data class ChatRoute(
    val focusInput: Boolean = false,
    val message: String? = null,
    val query: String? = null,
    /** Start listening on arrival (the mic on Home). */
    val voice: Boolean = false,
)

@Serializable
data object TaskListRoute

/**
 * [taskId] 0 means a new task (Room ids start at 1). For a new task:
 * - [title] prefills the title (the AI fallback opens the form with the raw sentence);
 * - [prefill] is a whole form ([com.wingman.app.ui.tasks.TaskForm.encode]): the AI card's Edit, "Add a bill";
 * - [sourceText] marks the saved task as made by the AI from that sentence;
 * - [aiCard] is the Chat card that opened the form, told when the form is saved;
 * - [suggestionId] is the "Wingman noticed" card whose Edit opened the form (v3): saving claims it, and [sourceText]
 *   is then the text it was noticed in (the task's source stays SUGGESTION, not AI).
 */
@Serializable
data class TaskEditRoute(
    val taskId: Long = NEW_TASK,
    val title: String? = null,
    val prefill: String? = null,
    val sourceText: String? = null,
    val aiCard: Long? = null,
    val suggestionId: Long? = null,
) {
    companion object {
        const val NEW_TASK = 0L
    }
}

/** [section]: scroll to it on arrival ([SettingsSection]), e.g. Gmail from its sign-in-again notification. */
@Serializable
data class SettingsRoute(val section: String? = null)

/** Settings sections that can be opened directly. */
object SettingsSection {
    const val GMAIL = "gmail"
}

@Serializable
data object DebugRoute

/** Something outside the app asked MainActivity to open a screen. */
sealed interface LaunchRequest {
    /** A reminder notification or a widget row: the task's edit screen. */
    data class OpenTask(val taskId: Long) : LaunchRequest

    /** The widget's "+": Chat with the input bar focused. */
    data object QuickAdd : LaunchRequest

    /** Text shared from another app: Chat, with it sent (every action still waits for its card). */
    data class ChatWithMessage(val message: String) : LaunchRequest

    /** The morning brief's tap: back to Home. */
    data object OpenHome : LaunchRequest

    /** Gmail's "sign in again" notification: Settings, at the Gmail section. */
    data object OpenGmailSettings : LaunchRequest
}
