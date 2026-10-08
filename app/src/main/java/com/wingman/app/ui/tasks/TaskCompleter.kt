package com.wingman.app.ui.tasks

import com.wingman.app.data.CompletionUndo
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.TaskStatus
import com.wingman.app.domain.formatDay
import com.wingman.app.ui.AppScope
import com.wingman.app.ui.components.AppMessages
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** A completion that just happened, with the snackbar text and what Undo needs. */
data class CompletedEvent(val undo: CompletionUndo, val message: String)

/**
 * Tap-to-complete with Undo, shared by Home and the task list (and Chat, the widget and notifications for the
 * completion itself). One instance app-wide, so a task being completed from one screen can't be completed again
 * from another until the first call finishes.
 */
@Singleton
class TaskCompleter @Inject constructor(
    private val repository: TaskRepository,
    private val clock: Clock,
    private val appScope: AppScope,
    private val messages: AppMessages,
) {
    private val inFlight = InFlight<Long>()

    private val _pending = MutableStateFlow<Map<Long, Long>>(emptyMap())

    /**
     * Rings tapped on Home or the list: task id → the `updatedAt` the tap saw. A row draws its ring filled while
     * its id maps to the `updatedAt` it shows, so a recurring task that has moved on draws an empty ring again.
     */
    val pending: StateFlow<Map<Long, Long>> = _pending.asStateFlow()

    /**
     * A ring tap: the ring shows as done at once, and the completion runs after [holdMs] (the fill and the check
     * drawing in) in the app scope, so leaving the screen, rotating or the row scrolling away can't lose it.
     * Then "Consider it handled." with Undo. A second tap on the same task while it's pending does nothing.
     */
    fun completeFromTap(taskId: Long, seenUpdatedAt: Long, holdMs: Long) {
        var started = false
        _pending.update { current ->
            started = false
            if (current.containsKey(taskId)) current else current.plus(taskId to seenUpdatedAt).also { started = true }
        }
        if (!started) return
        appScope.launch {
            var done = false
            try {
                delay(holdMs)
                val event = complete(taskId, seenUpdatedAt)
                if (event != null) {
                    done = true
                    messages.showUndo(event.message) { tryUndo(event.undo) }
                }
            } finally {
                // On success the row's new data arrives from Room within a frame or two; keep the ring filled
                // until then instead of letting it flash empty.
                if (done) delay(LINGER_MS)
                _pending.update { it - taskId }
            }
        }
    }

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

    suspend fun undo(undo: CompletionUndo) {
        repository.undoCompletion(undo)
    }

    /** [undo], saying whether the task was put back (false: something changed it since, the later change wins). */
    suspend fun tryUndo(undo: CompletionUndo): Boolean = repository.undoCompletion(undo)

    private fun message(undo: CompletionUndo): String {
        val next = undo.after.dueAt
        if (undo.after.status == TaskStatus.DONE || next == null) return HANDLED
        val zone = ZoneId.systemDefault()
        val today = clock.instant().atZone(zone).toLocalDate()
        return "$HANDLED Next one ${formatDay(Instant.ofEpochMilli(next).atZone(zone).toLocalDate(), today)}."
    }

    private companion object {
        const val HANDLED = "Consider it handled."
        const val LINGER_MS = 600L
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

/** Emits "now" straight away and then at the start of every minute, so relative labels stay fresh. */
fun minuteTicker(clock: Clock): Flow<Instant> = flow {
    while (true) {
        val now = clock.instant()
        emit(now)
        delay(MINUTE_MS - now.toEpochMilli() % MINUTE_MS)
    }
}

private const val MINUTE_MS = 60_000L
