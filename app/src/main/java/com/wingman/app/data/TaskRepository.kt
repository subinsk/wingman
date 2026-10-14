package com.wingman.app.data

import androidx.room.withTransaction
import com.wingman.app.data.db.ActionLogEntity
import com.wingman.app.data.db.CompletionDao
import com.wingman.app.data.db.CompletionEntity
import com.wingman.app.data.db.TaskDao
import com.wingman.app.data.db.TaskEntity
import com.wingman.app.data.db.WingmanDatabase
import com.wingman.app.domain.Completion
import com.wingman.app.domain.DoneTask
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskStatus
import com.wingman.app.domain.afterCompletion
import com.wingman.app.domain.canComplete
import com.wingman.app.domain.editedIfUnchanged
import com.wingman.app.domain.reminded
import com.wingman.app.domain.reopened
import com.wingman.app.domain.revertTo
import com.wingman.app.domain.snoozed
import com.wingman.app.domain.undoCompletion
import com.wingman.app.domain.untouchedSinceAdded
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** Everything needed to take back a completion: the task before and the completion row that was added. */
data class CompletionUndo(val before: Task, val after: Task, val completionId: Long)

/** One change as it happened in its transaction: the row just before and as saved, for an Undo. */
data class TaskEdit(val before: Task, val after: Task)

/** What saving an edit made on a screen did (see [TaskRepository.edit]). */
sealed interface EditResult {
    data class Saved(val change: TaskEdit) : EditResult

    /** The row changed since the screen loaded it (a reminder's Done, the widget): nothing was written. */
    data class Changed(val current: Task) : EditResult

    data object Missing : EditResult
}

/**
 * The only writer to the tasks and completions tables. Every change ends in [notify], which is where the
 * reminder scheduler (M2) and widget refresh (M3) plug in via [TaskChangeListener].
 */
@Singleton
class TaskRepository @Inject constructor(
    private val database: WingmanDatabase,
    private val taskDao: TaskDao,
    private val completionDao: CompletionDao,
    private val clock: Clock,
    private val listeners: Set<@JvmSuppressWildcards TaskChangeListener>,
) {
    fun observeOpenTasks(): Flow<List<Task>> =
        taskDao.observeOpen().map { rows -> rows.map(TaskEntity::toDomain) }

    /** Recently finished one-off tasks, most recently finished first. */
    fun observeDoneTasks(limit: Int = DONE_LIMIT): Flow<List<DoneTask>> =
        taskDao.observeDone(limit).map { rows -> rows.map { DoneTask(it.task.toDomain(), it.doneAt) } }

    fun observeTask(id: Long): Flow<Task?> = taskDao.observe(id).map { it?.toDomain() }

    /** Newest first. */
    fun observeCompletions(taskId: Long): Flow<List<Completion>> =
        completionDao.observeForTask(taskId).map { rows -> rows.map(CompletionEntity::toDomain) }

    suspend fun get(id: Long): Task? = taskDao.get(id)?.toDomain()

    /** Inserts [task] as new, stamping createdAt/updatedAt. Returns the new id. */
    suspend fun add(task: Task): Long {
        val now = clock.millis()
        val saved = task.copy(id = 0, createdAt = now, updatedAt = now)
        val id = taskDao.insert(saved.toEntity())
        notify(TaskChange.Saved(saved.copy(id = id)))
        return id
    }

    /**
     * Saves an edit. Keeps the stored createdAt and reminder bookkeeping (the screen's copy may be older);
     * returns false if the task no longer exists.
     */
    suspend fun update(task: Task): Boolean = updateAndGet(task) != null

    /** [update], returning the row as saved (null if the task no longer exists), for an Undo. */
    suspend fun updateAndGet(task: Task): Task? {
        val saved = database.withTransaction {
            val existing = taskDao.get(task.id) ?: return@withTransaction null
            task.copy(
                createdAt = existing.createdAt,
                lastRemindedAt = existing.lastRemindedAt,
                updatedAt = clock.millis(),
            ).also {
                taskDao.update(it.toEntity())
            }
        } ?: return null
        notify(TaskChange.Saved(saved))
        return saved
    }

    /**
     * Saves an edit made on a screen that loaded the task when its `updatedAt` was [expectedUpdatedAt]. In one
     * transaction: if the row has changed since (Done from a notification, the widget, Chat), nothing is written
     * and the current row comes back, so a stale copy can never overwrite its status, snooze or due time.
     * Otherwise [edit] is applied to the current row (so status, snooze and reminder bookkeeping are the stored
     * ones) and the row as it was just before comes back for Undo.
     */
    suspend fun edit(id: Long, expectedUpdatedAt: Long, edit: (Task) -> Task): EditResult {
        val result = database.withTransaction {
            val current = taskDao.get(id)?.toDomain() ?: return@withTransaction EditResult.Missing
            val saved = current.editedIfUnchanged(expectedUpdatedAt, clock.millis(), edit)
                ?: return@withTransaction EditResult.Changed(current)
            taskDao.update(saved.toEntity())
            EditResult.Saved(TaskEdit(current, saved))
        }
        if (result is EditResult.Saved) notify(TaskChange.Saved(result.change.after))
        return result
    }

    /**
     * Undo for an edit, a snooze or a reopen: puts the task back to [before], only if it's still exactly what
     * the change saved ([after]). Returns the restored task, or null if something changed it since.
     */
    suspend fun revert(before: Task, after: Task): Task? {
        val restored = database.withTransaction {
            val current = taskDao.get(before.id)?.toDomain() ?: return@withTransaction null
            current.revertTo(before, after, clock.instant())?.also { taskDao.update(it.toEntity()) }
        } ?: return null
        notify(TaskChange.Saved(restored))
        return restored
    }

    /** Undo for adding a task: deletes it if nothing has changed it since. Returns whether it was deleted. */
    suspend fun deleteIfUntouched(id: Long): Boolean {
        val deleted = database.withTransaction {
            val task = taskDao.get(id)?.toDomain() ?: return@withTransaction false
            if (!task.untouchedSinceAdded()) return@withTransaction false
            taskDao.delete(id)
            true
        }
        if (deleted) notify(TaskChange.Deleted(id))
        return deleted
    }

    /** Deletes the task; its completions go with it (foreign-key cascade). */
    suspend fun delete(id: Long) {
        taskDao.delete(id)
        notify(TaskChange.Deleted(id))
    }

    /**
     * Marks one occurrence done, in one transaction: records a completion, then either moves a recurring
     * task to its next due time or marks a one-off task DONE. Returns null (and changes nothing) if the task
     * is gone, already finished, or — when [expectedUpdatedAt] is given — changed since the caller saw it,
     * so a double tap can't complete a recurring task twice.
     */
    suspend fun complete(id: Long, expectedUpdatedAt: Long? = null): CompletionUndo? {
        val now = clock.instant()
        val undo = database.withTransaction {
            val before = taskDao.get(id)?.toDomain() ?: return@withTransaction null
            if (!before.canComplete(expectedUpdatedAt)) return@withTransaction null
            val completionId = completionDao.insert(
                CompletionEntity(taskId = id, completedAt = now.toEpochMilli(), dueAtThen = before.dueAt),
            )
            val after = before.afterCompletion(now, ZoneId.systemDefault())
            taskDao.update(after.toEntity())
            CompletionUndo(before, after, completionId)
        } ?: return null
        notify(TaskChange.Saved(undo.after))
        return undo
    }

    /**
     * Takes back [complete]: removes the completion row and restores the due time, status and snooze, but
     * only if the task hasn't been changed since (an edit, or a notification action in M2). Otherwise the
     * later change wins and only the completion row goes.
     */
    suspend fun undoCompletion(undo: CompletionUndo): Boolean {
        val restored = database.withTransaction {
            completionDao.delete(undo.completionId)
            val current = taskDao.get(undo.before.id)?.toDomain() ?: return@withTransaction null
            current.undoCompletion(undo.before, undo.after, clock.instant())?.also { taskDao.update(it.toEntity()) }
        }
        // Nothing to report when the task was left alone: tasks didn't change, only history did.
        if (restored != null) notify(TaskChange.Saved(restored))
        return restored != null
    }

    /** A DONE task back to ACTIVE. Returns the reopened task, or null if it's gone or not done. */
    suspend fun reopen(id: Long): Task? = reopenChange(id)?.after

    /** [reopen], with the row as it was just before (from the same transaction) for Undo. */
    suspend fun reopenChange(id: Long): TaskEdit? {
        val change = database.withTransaction {
            val task = taskDao.get(id)?.toDomain() ?: return@withTransaction null
            if (task.status != TaskStatus.DONE) return@withTransaction null
            TaskEdit(task, task.reopened(clock.instant()).also { taskDao.update(it.toEntity()) })
        } ?: return null
        notify(TaskChange.Saved(change.after))
        return change
    }

    /**
     * Snoozes an open task until [until] (status SNOOZED); its reminders move there. Returns the saved task,
     * or null if it's gone, finished, or [until] isn't in the future.
     */
    suspend fun snooze(id: Long, until: Instant): Task? = snoozeChange(id, until)?.after

    /** [snooze], with the row as it was just before (from the same transaction) for Undo. */
    suspend fun snoozeChange(id: Long, until: Instant): TaskEdit? {
        val change = database.withTransaction {
            val task = taskDao.get(id)?.toDomain() ?: return@withTransaction null
            task.snoozed(until, clock.instant())?.also { taskDao.update(it.toEntity()) }?.let { TaskEdit(task, it) }
        } ?: return null
        notify(TaskChange.Saved(change.after))
        return change
    }

    /**
     * Records that a reminder for the task was shown at [at]. A snooze that has ended goes back to ACTIVE
     * (see [com.wingman.app.domain.reminded]). Listeners run so the next reminder gets armed. Null if the
     * task is gone or finished.
     */
    suspend fun markReminded(id: Long, at: Instant): Task? {
        val saved = database.withTransaction {
            val task = taskDao.get(id)?.toDomain() ?: return@withTransaction null
            if (task.status != TaskStatus.ACTIVE && task.status != TaskStatus.SNOOZED) return@withTransaction null
            task.reminded(at).also { taskDao.update(it.toEntity()) }
        } ?: return null
        notify(TaskChange.Saved(saved))
        return saved
    }

    suspend fun addAll(tasks: List<Task>) {
        taskDao.insertAll(tasks.map(Task::toEntity))
        notify(TaskChange.All)
    }

    suspend fun deleteAll() {
        taskDao.deleteAll()
        notify(TaskChange.All)
    }

    /** Everything, read in one transaction so tasks and their history match (backup export). */
    suspend fun snapshot(includeActionLog: Boolean): DataSnapshot = database.withTransaction {
        DataSnapshot(
            tasks = taskDao.getAll().map(TaskEntity::toDomain),
            completions = completionDao.getAll().map(CompletionEntity::toDomain),
            actionLog = if (includeActionLog) database.actionLogDao().getAll().map(ActionLogEntity::toLogEntry) else null,
        )
    }

    /**
     * Restores a backup ([planRestore] decides what goes in) in one transaction: either all of it lands or none
     * of it. Then every listener hears [TaskChange.All], so all reminders are re-armed and the widget redraws.
     */
    suspend fun restore(backup: DataSnapshot, mode: RestoreMode): RestoreResult {
        val logDao = database.actionLogDao()
        val plan = database.withTransaction {
            val plan = planRestore(
                existingTasks = if (mode == RestoreMode.MERGE) taskDao.getAll().map(TaskEntity::toDomain) else emptyList(),
                existingLog = if (mode == RestoreMode.MERGE) logDao.getAll().map(ActionLogEntity::toLogEntry) else emptyList(),
                incoming = backup,
                mode = mode,
                now = clock.millis(),
            )
            if (plan.unlinkSuggestions) {
                // Before the delete, in the same transaction: no suggestion is ever left pointing at a deleted
                // task (or, after the inserts below, at an unrelated task that reuses its id).
                database.suggestionDao().unlinkAllTasks()
            }
            if (mode == RestoreMode.REPLACE) {
                taskDao.deleteAll() // completions and embeddings go with them (cascade)
            }
            if (plan.replaceLog) logDao.deleteAll()
            val newIds = HashMap<Long, Long>()
            plan.tasks.forEach { task ->
                newIds[task.id] = taskDao.insert(task.copy(id = if (plan.keepIds) task.id else 0).toEntity())
            }
            completionDao.insertAll(
                plan.completions.map { it.copy(id = 0, taskId = newIds.getValue(it.taskId)).toEntity() },
            )
            logDao.insertAll(plan.actionLog.map(LogEntry::toEntity))
            plan
        }
        notify(TaskChange.All)
        return RestoreResult(
            mode = mode,
            tasksAdded = plan.tasks.size,
            tasksSkipped = plan.tasksSkipped,
            completionsAdded = plan.completions.size,
            logEntriesAdded = plan.actionLog.size,
        )
    }

    // Non-cancellable: once a write is committed, reminders and the widget must hear about it even if the caller
    // is cancelled right now (the screen closed, an Undo's scope went away).
    private suspend fun notify(change: TaskChange) = withContext(NonCancellable) {
        listeners.forEach { it.onTaskChanged(change) }
    }

    private companion object {
        const val DONE_LIMIT = 30
    }
}
