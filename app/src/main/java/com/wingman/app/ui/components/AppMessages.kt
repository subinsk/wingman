package com.wingman.app.ui.components

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.staticCompositionLocalOf
import com.wingman.app.ui.AppScope
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The app's one snackbar queue, a singleton: every screen's [WingmanSnackbarHost] shows [hostState], and messages
 * and their Undo run in [AppScope]. So a message outlives the screen that posted it (the form closes and its
 * "Saved." shows on the screen underneath), a rotation doesn't drop it, and an Undo that's been tapped always
 * finishes, reminders and widget included. A new message replaces the one showing.
 */
@Singleton
class AppMessages @Inject constructor(private val scope: AppScope) {

    val hostState = SnackbarHostState()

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

    /**
     * "Undo" with [undo] as the action. [undo] says whether it worked; when something changed the task since
     * (so the later change wins), the user is told instead of the snackbar just closing.
     */
    fun showUndo(message: String, undo: suspend () -> Boolean) = show(message, UNDO) {
        if (!undo()) show(UNDO_REFUSED)
    }

    companion object {
        const val UNDO = "Undo"
        const val UNDO_REFUSED = "Couldn't undo, it changed since."
    }
}

/** Provided by MainActivity (the injected singleton). */
val LocalAppMessages = staticCompositionLocalOf<AppMessages> { error("No AppMessages provided") }
