package com.wingman.app.ui.tasks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import com.wingman.app.data.CompletionUndo
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.TaskStatus
import com.wingman.app.domain.formatDay
import com.wingman.app.ui.components.LocalAppMessages
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** A completion that just happened, with the snackbar text and what Undo needs. */
data class CompletedEvent(val undo: CompletionUndo, val message: String)

/**
 * Tap-to-complete with Undo, shared by Home and the task list. One instance app-wide, so a task being
 * completed from one screen can't be completed again from another until the first call finishes.
 */
@Singleton
class TaskCompleter @Inject constructor(
    private val repository: TaskRepository,
    private val clock: Clock,
) {
    private val inFlight = InFlight<Long>()

    /**
     * [seenUpdatedAt] is the task's `updatedAt` as the screen showed it; the repository refuses if the row
     * has moved on. Null if it was refused, already finished, gone, or already being completed.
     */
    suspend fun complete(taskId: Long, seenUpdatedAt: Long): CompletedEvent? {
        if (!inFlight.tryStart(taskId)) return null
        try {
            val undo = repository.complete(taskId, expectedUpdatedAt = seenUpdatedAt) ?: return null
            return CompletedEvent(undo, message(undo))
        } finally {
            inFlight.finish(taskId)
        }
    }

    suspend fun undo(undo: CompletionUndo) = repository.undoCompletion(undo)

    private fun message(undo: CompletionUndo): String {
        val next = undo.after.dueAt
        if (undo.after.status == TaskStatus.DONE || next == null) return HANDLED
        val zone = ZoneId.systemDefault()
        val today = clock.instant().atZone(zone).toLocalDate()
        return "$HANDLED Next one ${formatDay(Instant.ofEpochMilli(next).atZone(zone).toLocalDate(), today)}."
    }

    private companion object {
        const val HANDLED = "Consider it handled."
    }
}

/** Keys with work in progress. Thread-safe. */
class InFlight<K> {
    private val keys = mutableSetOf<K>()

    /** False if [key] is already in progress. */
    fun tryStart(key: K): Boolean = synchronized(keys) { keys.add(key) }

    fun finish(key: K) {
        synchronized(keys) { keys.remove(key) }
    }
}

/**
 * Shows "Consider it handled." with Undo for each event on the activity's snackbar; a new completion replaces
 * the previous snackbar. [onUndo] runs in the app-level scope, so Undo still works after leaving the screen.
 */
@Composable
fun CompletionSnackbarEffect(events: Flow<CompletedEvent>, onUndo: suspend (CompletionUndo) -> Unit) {
    val app = LocalAppMessages.current
    val currentOnUndo = rememberUpdatedState(onUndo)
    LaunchedEffect(events, app) {
        events.collect { event -> app.showUndo(event.message) { currentOnUndo.value(event.undo) } }
    }
}

/** Emits "now" straight away and then at the start of every minute, so relative labels stay fresh. */
fun minuteTicker(clock: Clock): Flow<Instant> = flow {
    while (true) {
        val now = clock.instant()
        emit(now)
        delay(MINUTE_MS - now.toEpochMilli() % MINUTE_MS)
    }
}

private const val MINUTE_MS = 60_000L
