package com.wingman.app.data

import androidx.room.withTransaction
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
import com.wingman.app.domain.reminded
import com.wingman.app.domain.reopened
import com.wingman.app.domain.revertTo
import com.wingman.app.domain.snoozed
import com.wingman.app.domain.undoCompletion
import com.wingman.app.domain.untouchedSinceAdded
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** Everything needed to take back a completion: the task before and the completion row that was added. */
data class CompletionUndo(val before: Task, val after: Task, val completionId: Long)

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
    suspend fun undoCompletion(undo: CompletionUndo) {
        val restored = database.withTransaction {
            completionDao.delete(undo.completionId)
            val current = taskDao.get(undo.before.id)?.toDomain() ?: return@withTransaction null
            current.undoCompletion(undo.before, undo.after, clock.instant())?.also { taskDao.update(it.toEntity()) }
        }
        // Nothing to report when the task was left alone: tasks didn't change, only history did.
        if (restored != null) notify(TaskChange.Saved(restored))
    }

    /** A DONE task back to ACTIVE. Returns the reopened task, or null if it's gone or not done. */
    suspend fun reopen(id: Long): Task? {
        val reopened = database.withTransaction {
            val task = taskDao.get(id)?.toDomain() ?: return@withTransaction null
            if (task.status != TaskStatus.DONE) return@withTransaction null
            task.reopened(clock.instant()).also { taskDao.update(it.toEntity()) }
        } ?: return null
        notify(TaskChange.Saved(reopened))
        return reopened
    }

    /**
     * Snoozes an open task until [until] (status SNOOZED); its reminders move there. Returns the saved task,
     * or null if it's gone, finished, or [until] isn't in the future.
     */
    suspend fun snooze(id: Long, until: Instant): Task? {
        val saved = database.withTransaction {
            val task = taskDao.get(id)?.toDomain() ?: return@withTransaction null
            task.snoozed(until, clock.instant())?.also { taskDao.update(it.toEntity()) }
        } ?: return null
        notify(TaskChange.Saved(saved))
        return saved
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

    private suspend fun notify(change: TaskChange) {
        listeners.forEach { it.onTaskChanged(change) }
    }

    private companion object {
        const val DONE_LIMIT = 30
    }
}
