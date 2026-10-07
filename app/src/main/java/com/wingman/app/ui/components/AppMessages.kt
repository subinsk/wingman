package com.wingman.app.ui.components

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * The activity's one snackbar queue. Every screen's [WingmanSnackbarHost] shows [hostState], and messages run
 * in the NavHost's scope, so a message (and its Undo) outlives the screen that posted it: the form can close
 * and its "Saved." still shows on the screen underneath. A new message replaces the one showing.
 */
@Stable
class AppMessages(val hostState: SnackbarHostState, private val scope: CoroutineScope) {

    /** [onAction] runs in the app-level scope (not a ViewModel's), so Undo still works after the screen is gone. */
    fun show(message: String, actionLabel: String? = null, onAction: (suspend () -> Unit)? = null) {
        scope.launch {
            hostState.currentSnackbarData?.dismiss()
            val result = hostState.showSnackbar(
                message = message,
                actionLabel = actionLabel,
                duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) onAction?.invoke()
        }
    }

    /** "Undo" with [undo] as the action. */
    fun showUndo(message: String, undo: suspend () -> Unit) = show(message, UNDO, undo)

    companion object {
        const val UNDO = "Undo"
    }
}

val LocalAppMessages = staticCompositionLocalOf<AppMessages> { error("No AppMessages provided") }

@Composable
fun rememberAppMessages(): AppMessages {
    val scope = rememberCoroutineScope()
    return remember(scope) { AppMessages(SnackbarHostState(), scope) }
}

/** A one-line message for the snackbar, with an optional Undo that runs in the app-level scope. */
data class UiMessage(val text: String, val undo: (suspend () -> Unit)? = null)

/** Shows each [UiMessage] from [messages] (a ViewModel's channel) on the activity's snackbar. */
@Composable
fun MessagesEffect(messages: Flow<UiMessage>) {
    val app = LocalAppMessages.current
    LaunchedEffect(messages, app) {
        messages.collect { m -> if (m.undo != null) app.showUndo(m.text, m.undo) else app.show(m.text) }
    }
}
