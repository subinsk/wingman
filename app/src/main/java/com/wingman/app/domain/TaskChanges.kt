package com.wingman.app.domain

import java.time.Instant
import java.time.ZoneId

/**
 * The task after one occurrence is marked done at [completedAt].
 * A recurring task with a due date moves to its next due time (see [nextDueAfterCompletion]), stays
 * ACTIVE and loses any snooze; anything else becomes DONE.
 */
fun Task.afterCompletion(completedAt: Instant, zone: ZoneId): Task {
    val now = completedAt.toEpochMilli()
    val rule = recurrence?.let(Recurrence::parse)
    val due = dueAt
    if (rule == null || due == null) {
        return copy(status = TaskStatus.DONE, snoozedUntil = null, updatedAt = now)
    }
    val next = rule.nextDueAfterCompletion(
        previousDue = Instant.ofEpochMilli(due).atZone(zone),
        completedAt = completedAt.atZone(zone),
    )
    return copy(
        dueAt = next.toInstant().toEpochMilli(),
        status = TaskStatus.ACTIVE,
        snoozedUntil = null,
        updatedAt = now,
    )
}

/**
 * A new task from a validated draft. Call only when [validation] is valid. Timestamps are set by the
 * repository when it's saved.
 */
fun TaskDraft.toNewTask(validation: DraftValidation, now: Instant): Task {
    val millis = now.toEpochMilli()
    return Task(
        title = validation.title,
        notes = notes?.trim()?.takeIf { it.isNotEmpty() },
        kind = kind,
        category = category,
        importance = importance,
        dueAt = validation.dueAt,
        allDay = dueDate != null && dueTime == null,
        recurrence = recurrence,
        leadMinutes = leadMinutes,
        createdAt = millis,
        updatedAt = millis,
    )
}

/**
 * [this] task edited to match a validated draft. Status is kept (editing a done task doesn't reopen it),
 * except that moving the due time of a snoozed task clears the snooze, since the snooze was for the old time.
 */
fun Task.withDraft(draft: TaskDraft, validation: DraftValidation, now: Instant): Task {
    val dueChanged = validation.dueAt != dueAt
    val clearSnooze = dueChanged && status == TaskStatus.SNOOZED
    return copy(
        title = validation.title,
        notes = draft.notes?.trim()?.takeIf { it.isNotEmpty() },
        kind = draft.kind,
        category = draft.category,
        importance = draft.importance,
        dueAt = validation.dueAt,
        allDay = draft.dueDate != null && draft.dueTime == null,
        recurrence = draft.recurrence,
        leadMinutes = draft.leadMinutes,
        status = if (clearSnooze) TaskStatus.ACTIVE else status,
        snoozedUntil = if (clearSnooze) null else snoozedUntil,
        updatedAt = now.toEpochMilli(),
    )
}

/**
 * Whether a tap-to-complete still applies: the task is open, and (when the caller says what it saw) the
 * stored row hasn't changed since. Stops a double tap from completing a recurring task twice and
 * skipping an occurrence.
 */
fun Task.canComplete(expectedUpdatedAt: Long?): Boolean =
    (status == TaskStatus.ACTIVE || status == TaskStatus.SNOOZED) &&
        (expectedUpdatedAt == null || updatedAt == expectedUpdatedAt)

/**
 * Undoing a completion: [current] (the stored row) gets back only the fields completing changed (due time,
 * status, snooze), and only if nothing else has touched it since ([after] is what completing saved).
 * Null means leave the task alone; the completion row is still removed.
 */
fun Task.undoCompletion(before: Task, after: Task, now: Instant): Task? {
    if (updatedAt != after.updatedAt) return null
    return copy(
        dueAt = before.dueAt,
        status = before.status,
        snoozedUntil = before.snoozedUntil,
        updatedAt = now.toEpochMilli(),
    )
}

/** A finished task back to open. Its completion history stays. */
fun Task.reopened(now: Instant): Task =
    copy(status = TaskStatus.ACTIVE, snoozedUntil = null, updatedAt = now.toEpochMilli())

/**
 * Undoing an edit, a snooze or a reopen: [this] (the stored row) goes back to [before], but only if nothing has
 * touched it since the change being undone saved [after]. The id, creation time and reminder bookkeeping stay
 * the stored row's. Null means leave the task alone (a later change wins).
 */
fun Task.revertTo(before: Task, after: Task, now: Instant): Task? {
    if (id != before.id || updatedAt != after.updatedAt) return null
    return before.copy(
        id = id,
        createdAt = createdAt,
        lastRemindedAt = lastRemindedAt,
        updatedAt = now.toEpochMilli(),
    )
}

/**
 * Whether a task added a moment ago can be taken back by Undo: nothing has changed it since it was saved
 * (reminders being shown don't count; they don't touch `updatedAt`).
 */
fun Task.untouchedSinceAdded(): Boolean = updatedAt == createdAt && status != TaskStatus.DONE

/**
 * Saving a form edit onto [this] stored row: only if the row is still the one the form loaded (its `updatedAt` is
 * [expectedUpdatedAt]), so a completion, snooze or reminder that happened meanwhile is never overwritten by a stale
 * copy. [edit] is applied to the stored row; id, creation time and reminder bookkeeping always stay the stored
 * ones. Null means refused.
 */
fun Task.editedIfUnchanged(expectedUpdatedAt: Long, nowMillis: Long, edit: (Task) -> Task): Task? {
    if (updatedAt != expectedUpdatedAt) return null
    return edit(this).copy(id = id, createdAt = createdAt, lastRemindedAt = lastRemindedAt, updatedAt = nowMillis)
}
