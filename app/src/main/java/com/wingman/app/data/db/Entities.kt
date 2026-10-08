package com.wingman.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.wingman.app.domain.Category
import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.TaskSource
import com.wingman.app.domain.TaskStatus

// Enums are stored as their names (Room's built-in enum converter). Times are UTC epoch millis.

@Entity(
    tableName = "tasks",
    indices = [Index("status"), Index("dueAt")],
)
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val notes: String?,
    val kind: TaskKind,
    val category: Category,
    val importance: Int,
    val dueAt: Long?,
    val allDay: Boolean,
    val recurrence: String?,
    val leadMinutes: Int,
    val status: TaskStatus,
    val snoozedUntil: Long?,
    val createdAt: Long,
    val updatedAt: Long,
    val source: TaskSource,
    val sourceText: String?,
    /** Added in version 2 (M2): when a reminder for this task was last shown. */
    val lastRemindedAt: Long? = null,
    // Added in version 3 (v3 location reminders), all nullable: a place to be reminded at.
    val locationLabel: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    val radiusMeters: Int? = null,
    /** ARRIVE or LEAVE. Not called `trigger`, which is an SQL keyword. */
    val locationTrigger: LocationTrigger? = null,
)

/** One row per finished occurrence, so recurring tasks keep their history. */
@Entity(
    tableName = "completions",
    foreignKeys = [
        ForeignKey(
            entity = TaskEntity::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("taskId")],
)
data class CompletionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: Long,
    val completedAt: Long,
    val dueAtThen: Long?,
)

/** Every sentence sent to the AI layer, for debugging and for building the test set. */
@Entity(tableName = "action_log")
data class ActionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long,
    val inputText: String,
    val modelOutputJson: String?,
    val parsedOk: Boolean,
    val finalAction: String?,
)
