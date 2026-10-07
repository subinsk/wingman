package com.wingman.app.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** What the add/edit form (and later the AI confirmation card) wants to save. */
data class TaskDraft(
    val title: String,
    val notes: String? = null,
    val kind: TaskKind = TaskKind.TASK,
    val category: Category = Category.OTHER,
    val importance: Int = Importance.NORMAL,
    val dueDate: LocalDate? = null,
    /** Null means all-day (due at [ALL_DAY_TIME]). */
    val dueTime: LocalTime? = null,
    val recurrence: String? = null,
    val leadMinutes: Int = 0,
)

enum class DraftError { TITLE_REQUIRED, IMPORTANCE_OUT_OF_RANGE, INVALID_RECURRENCE, RECURRING_NEEDS_DUE_DATE }

enum class DraftWarning { DUE_IN_PAST }

/**
 * Errors block saving; warnings are shown but allowed. On success, [title] is trimmed and [dueAt] is the
 * resolved UTC time.
 */
data class DraftValidation(
    val errors: Set<DraftError>,
    val warnings: Set<DraftWarning>,
    val title: String,
    val dueAt: Long?,
) {
    val isValid: Boolean get() = errors.isEmpty()
}

fun validateDraft(draft: TaskDraft, now: Instant, zone: ZoneId): DraftValidation {
    val errors = mutableSetOf<DraftError>()
    val warnings = mutableSetOf<DraftWarning>()

    val title = draft.title.trim()
    if (title.isEmpty()) errors += DraftError.TITLE_REQUIRED
    if (draft.importance !in Importance.LOW..Importance.HIGH) errors += DraftError.IMPORTANCE_OUT_OF_RANGE

    val recurrence = draft.recurrence
    if (recurrence != null) {
        if (!Recurrence.isValid(recurrence)) errors += DraftError.INVALID_RECURRENCE
        if (draft.dueDate == null) errors += DraftError.RECURRING_NEEDS_DUE_DATE
    }

    val dueAt = draft.dueDate?.let { dueAtMillis(it, draft.dueTime, zone) }
    // A past date is allowed (logging something already late), but the user should know. All-day counts
    // as past only from the next day, the same rule as overdue.
    if (dueAt != null && isPastDue(dueAt, allDay = draft.dueTime == null, now, zone)) {
        warnings += DraftWarning.DUE_IN_PAST
    }

    return DraftValidation(errors, warnings, title, dueAt)
}
