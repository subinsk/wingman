package com.wingman.app.domain

/** A task as the rest of the app sees it. All times are UTC epoch millis. */
data class Task(
    val id: Long = 0,
    val title: String,
    val notes: String? = null,
    val kind: TaskKind = TaskKind.TASK,
    val category: Category = Category.OTHER,
    val importance: Int = Importance.NORMAL,
    /** Next due time; null for undated tasks. For all-day tasks this is 09:00 local. */
    val dueAt: Long? = null,
    val allDay: Boolean = false,
    /** `DAILY`, `WEEKLY:MON,THU`, `MONTHLY:5`, `MONTHLY:LAST`, `YEARLY:03-15`, or null. */
    val recurrence: String? = null,
    val leadMinutes: Int = 0,
    val status: TaskStatus = TaskStatus.ACTIVE,
    val snoozedUntil: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val source: TaskSource = TaskSource.MANUAL,
    /** The original sentence, when the task came from the AI. */
    val sourceText: String? = null,
)

/** One finished occurrence of a task. [dueAtThen] is the due time it was completed against. */
data class Completion(
    val id: Long = 0,
    val taskId: Long,
    val completedAt: Long,
    val dueAtThen: Long?,
)

/** A finished one-off task and when it was finished (its latest completion). */
data class DoneTask(val task: Task, val doneAt: Long)
