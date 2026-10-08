package com.wingman.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.suggest.SuggestionSource
import com.wingman.app.domain.suggest.SuggestionStatus

// Version 3 (v3) tables. Enums are stored by name, times are UTC epoch millis, as everywhere else.

/**
 * "Wingman noticed": a task found in a notification, an SMS, the calendar or (v4) Gmail, waiting for the user's Add.
 * [sourceKey] is unique, so a rescan or a repost never adds the same item twice; [fingerprint] catches the same bill
 * seen through two sources. Not a foreign key to tasks: deleting the task later keeps the row (ADDED), so the item
 * isn't suggested again.
 */
@Entity(
    tableName = "suggestions",
    indices = [
        Index(value = ["sourceKey"], unique = true),
        Index("status"),
        Index("fingerprint"),
    ],
)
data class SuggestionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: SuggestionSource,
    val sourceKey: String,
    val title: String,
    val kind: TaskKind,
    val category: Category,
    val dueAt: Long?,
    val allDay: Boolean,
    /** As written for display ("₹1,240"). */
    val amount: String?,
    /** The source text, at most 200 characters. */
    val snippet: String,
    val createdAt: Long,
    val status: SuggestionStatus,
    val taskId: Long?,
    val fingerprint: String,
    /** The app's name, the SMS sender or the calendar's name. */
    val origin: String?,
)

/**
 * One EmbeddingGemma vector per task, for semantic search: little-endian float32, [dim] of them, L2-normalised.
 * [textHash] is the hash of the exact text that was embedded (prefix included), so an edit that changes the title,
 * notes or category is re-embedded and anything else isn't. Goes with its task (cascade).
 */
@Entity(
    tableName = "embeddings",
    foreignKeys = [
        ForeignKey(
            entity = TaskEntity::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class EmbeddingEntity(
    @PrimaryKey val taskId: Long,
    /** Which model and prefix scheme made it ([com.wingman.app.ai.embed.EmbeddingManager.MODEL_TAG]). */
    val model: String,
    val textHash: String,
    val dim: Int,
    val vector: ByteArray,
    val updatedAt: Long,
) {
    // A ByteArray field: compare by content, so Room's diffing and tests behave.
    override fun equals(other: Any?): Boolean =
        other is EmbeddingEntity && taskId == other.taskId && model == other.model && textHash == other.textHash &&
            dim == other.dim && vector.contentEquals(other.vector) && updatedAt == other.updatedAt

    override fun hashCode(): Int = (taskId.hashCode() * 31 + textHash.hashCode()) * 31 + vector.contentHashCode()
}
