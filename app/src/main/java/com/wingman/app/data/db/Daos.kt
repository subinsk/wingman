package com.wingman.app.data.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** A DONE task with the time of its latest completion. */
data class DoneTaskRow(
    @Embedded val task: TaskEntity,
    val doneAt: Long,
)

@Dao
interface TaskDao {
    // Callers sort by the priority score (it depends on "now"); this order is only a stable fallback.
    @Query("SELECT * FROM tasks WHERE status IN ('ACTIVE', 'SNOOZED') ORDER BY dueAt IS NULL, dueAt, id")
    fun observeOpen(): Flow<List<TaskEntity>>

    /**
     * Finished one-off tasks, most recently finished first. "Finished" is the latest completion, so editing
     * a done task doesn't move it; `updatedAt` is only a fallback for rows without a completion.
     */
    @Query(
        """
        SELECT tasks.*,
            COALESCE((SELECT MAX(completedAt) FROM completions WHERE completions.taskId = tasks.id), tasks.updatedAt)
                AS doneAt
        FROM tasks
        WHERE status = 'DONE'
        ORDER BY doneAt DESC, id DESC
        LIMIT :limit
        """,
    )
    fun observeDone(limit: Int): Flow<List<DoneTaskRow>>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun get(id: Long): TaskEntity?

    /**
     * Open tasks that can have reminders: those with a due date, and (v3) undated ones that are snoozed (their snooze
     * time is a reminder; see `reminderPlan`).
     */
    @Query(
        "SELECT * FROM tasks WHERE status IN ('ACTIVE', 'SNOOZED') AND " +
            "(dueAt IS NOT NULL OR (status = 'SNOOZED' AND snoozedUntil IS NOT NULL))",
    )
    suspend fun getOpenDated(): List<TaskEntity>

    /** Every open task, for one-off reads (the debug screen's top task). */
    @Query("SELECT * FROM tasks WHERE status IN ('ACTIVE', 'SNOOZED')")
    suspend fun getOpen(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id = :id")
    fun observe(id: Long): Flow<TaskEntity?>

    @Query("SELECT COUNT(*) FROM tasks")
    fun observeCount(): Flow<Int>

    /** Every task, any status (backup). */
    @Query("SELECT * FROM tasks ORDER BY id")
    suspend fun getAll(): List<TaskEntity>

    @Insert
    suspend fun insert(task: TaskEntity): Long

    @Insert
    suspend fun insertAll(tasks: List<TaskEntity>)

    @Update
    suspend fun update(task: TaskEntity)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM tasks")
    suspend fun deleteAll()
}

@Dao
interface CompletionDao {
    @Insert
    suspend fun insert(completion: CompletionEntity): Long

    @Query("SELECT * FROM completions WHERE taskId = :taskId ORDER BY completedAt DESC, id DESC")
    fun observeForTask(taskId: Long): Flow<List<CompletionEntity>>

    @Query("DELETE FROM completions WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM completions")
    fun observeCount(): Flow<Int>

    /** Every completion (backup). */
    @Query("SELECT * FROM completions ORDER BY id")
    suspend fun getAll(): List<CompletionEntity>

    @Insert
    suspend fun insertAll(completions: List<CompletionEntity>)
}

@Dao
interface ActionLogDao {
    @Insert
    suspend fun insert(entry: ActionLogEntity): Long

    @Query("SELECT * FROM action_log ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<ActionLogEntity>>

    /** What finally happened to a parse (the user saved, cancelled, …), filled in after the card is answered. */
    @Query("UPDATE action_log SET finalAction = :finalAction WHERE id = :id")
    suspend fun setFinalAction(id: Long, finalAction: String?)

    @Query("SELECT COUNT(*) FROM action_log")
    fun observeCount(): Flow<Int>

    /** The whole log, oldest first (backup). */
    @Query("SELECT * FROM action_log ORDER BY createdAt, id")
    suspend fun getAll(): List<ActionLogEntity>

    @Insert
    suspend fun insertAll(entries: List<ActionLogEntity>)

    @Query("DELETE FROM action_log")
    suspend fun deleteAll()

    /** Keeps the newest [keep] rows that are newer than [olderThan]; the log is for debugging, not history. */
    @Query(
        """
        DELETE FROM action_log
        WHERE createdAt < :olderThan
            OR id NOT IN (SELECT id FROM action_log ORDER BY createdAt DESC, id DESC LIMIT :keep)
        """,
    )
    suspend fun prune(olderThan: Long, keep: Int)
}
