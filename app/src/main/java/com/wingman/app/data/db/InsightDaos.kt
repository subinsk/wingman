package com.wingman.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface SuggestionDao {
    /** The inbox: new suggestions, soonest due first (undated last), then newest. */
    @Query("SELECT * FROM suggestions WHERE status = 'NEW' ORDER BY dueAt IS NULL, dueAt, createdAt DESC, id DESC")
    fun observeNew(): Flow<List<SuggestionEntity>>

    @Query("SELECT COUNT(*) FROM suggestions WHERE status = 'NEW'")
    fun observeNewCount(): Flow<Int>

    @Query("SELECT * FROM suggestions WHERE id = :id")
    suspend fun get(id: Long): SuggestionEntity?

    /** -1 when [SuggestionEntity.sourceKey] is already there (seen before, whatever its status). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: SuggestionEntity): Long

    @Query("SELECT EXISTS(SELECT 1 FROM suggestions WHERE sourceKey = :key)")
    suspend fun hasKey(key: String): Boolean

    /** Any suggestion (new, added or dismissed) for the same thing since [since]. */
    @Query("SELECT EXISTS(SELECT 1 FROM suggestions WHERE fingerprint = :fingerprint AND createdAt >= :since)")
    suspend fun hasFingerprint(fingerprint: String, since: Long): Boolean

    /** Claims a NEW row for an Add (status ADDED, no task yet). 0 if it isn't NEW any more (a double tap). */
    @Query("UPDATE suggestions SET status = 'ADDED', taskId = NULL WHERE id = :id AND status = 'NEW'")
    suspend fun claim(id: Long): Int

    /**
     * Backup *replace*: the restored tasks reuse ids for other tasks, so every link from a suggestion to a task is
     * dropped (the suggestion keeps its status; it just no longer points at a task). No foreign key does this.
     */
    @Query("UPDATE suggestions SET taskId = NULL WHERE taskId IS NOT NULL")
    suspend fun unlinkAllTasks(): Int

    @Query("UPDATE suggestions SET taskId = :taskId WHERE id = :id")
    suspend fun setTask(id: Long, taskId: Long)

    /** The form path's claim: ADDED with [taskId], only if still NEW. 0 if it was already added or dismissed. */
    @Query("UPDATE suggestions SET status = 'ADDED', taskId = :taskId WHERE id = :id AND status = 'NEW'")
    suspend fun claimForTask(id: Long, taskId: Long): Int

    /** Dismiss, only if it's still NEW. */
    @Query("UPDATE suggestions SET status = 'DISMISSED' WHERE id = :id AND status = 'NEW'")
    suspend fun dismiss(id: Long): Int

    /** Back to NEW (Undo of a dismiss, or an Add whose save failed). */
    @Query("UPDATE suggestions SET status = 'NEW', taskId = NULL WHERE id = :id")
    suspend fun reopen(id: Long)

    /** New suggestions whose due time fell before [before]: the moment has passed, they go quietly. */
    @Query("DELETE FROM suggestions WHERE status = 'NEW' AND dueAt IS NOT NULL AND dueAt < :before")
    suspend fun deleteExpired(before: Long): Int

    /** Undated NEW suggestions first seen before [before] ("LIC premium due"): stale, and they'd block next month's. */
    @Query("DELETE FROM suggestions WHERE status = 'NEW' AND dueAt IS NULL AND createdAt < :before")
    suspend fun deleteStaleUndated(before: Long): Int

    /**
     * Calendar rescans: NEW calendar suggestions due in [from, to) whose event instance wasn't seen this time (moved
     * or deleted in the calendar).
     */
    @Query(
        """
        DELETE FROM suggestions
        WHERE status = 'NEW' AND source = 'CALENDAR' AND dueAt >= :from AND dueAt < :to AND sourceKey NOT IN (:seen)
        """,
    )
    suspend fun deleteUnseenCalendar(from: Long, to: Long, seen: List<String>): Int

    @Query("DELETE FROM suggestions WHERE status = 'NEW' AND source = 'CALENDAR' AND dueAt >= :from AND dueAt < :to")
    suspend fun deleteAllCalendarIn(from: Long, to: Long): Int

    /** Old history (kept long enough that a 30-day SMS rescan can't bring a dismissed item back). */
    @Query("DELETE FROM suggestions WHERE status != 'NEW' AND createdAt < :before")
    suspend fun pruneHistory(before: Long): Int

    @Query("SELECT * FROM suggestions ORDER BY createdAt DESC, id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<SuggestionEntity>

    @Query("DELETE FROM suggestions")
    suspend fun deleteAll()
}

@Dao
interface EmbeddingDao {
    @Query("SELECT * FROM embeddings WHERE model = :model")
    suspend fun all(model: String): List<EmbeddingEntity>

    @Query("SELECT taskId, textHash FROM embeddings WHERE model = :model")
    suspend fun hashes(model: String): List<EmbeddingHash>

    @Upsert
    suspend fun upsert(row: EmbeddingEntity)

    @Query("DELETE FROM embeddings WHERE taskId = :taskId")
    suspend fun delete(taskId: Long)

    /** Vectors made by another model or prefix scheme (they can't be compared with the current ones). */
    @Query("DELETE FROM embeddings WHERE model != :model")
    suspend fun deleteOtherModels(model: String): Int

    @Query("SELECT COUNT(*) FROM embeddings WHERE model = :model")
    fun observeCount(model: String): Flow<Int>
}

data class EmbeddingHash(val taskId: Long, val textHash: String)

data class LastCompletion(val taskId: Long, val doneAt: Long)

/** Reads for memory answers and indexing: every task (done ones too) and a task's history. */
@Dao
interface MemoryDao {
    @Query("SELECT * FROM tasks ORDER BY id")
    suspend fun allTasks(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id IN (:ids)")
    suspend fun tasks(ids: List<Long>): List<TaskEntity>

    @Query("SELECT * FROM completions WHERE taskId = :taskId ORDER BY completedAt DESC, id DESC")
    suspend fun completions(taskId: Long): List<CompletionEntity>

    /** Each task's latest completion time. */
    @Query("SELECT taskId, MAX(completedAt) AS doneAt FROM completions GROUP BY taskId")
    suspend fun lastCompletions(): List<LastCompletion>

    /** Open tasks with a complete location reminder (geofencing). */
    @Query(
        """
        SELECT * FROM tasks WHERE status IN ('ACTIVE', 'SNOOZED')
            AND lat IS NOT NULL AND lng IS NOT NULL AND radiusMeters IS NOT NULL AND locationTrigger IS NOT NULL
        """,
    )
    suspend fun openWithLocation(): List<TaskEntity>
}
