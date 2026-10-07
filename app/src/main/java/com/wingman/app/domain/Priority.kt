package com.wingman.app.domain

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Priority score = importance (1–3) × urgency. Buckets compare local calendar days in [ZoneId]:
 *
 * | Due status                 | Urgency |
 * |----------------------------|---------|
 * | overdue (see [isPastDue])  | 10      |
 * | today                      | 6       |
 * | 1–3 days ahead             | 4       |
 * | 4–7 days ahead             | 2       |
 * | later                      | 1       |
 * | no date                    | 0.5     |
 *
 * A SNOOZED task whose snooze is still in the future is scored at its snooze time instead of its due time
 * (as a timed task), so snoozing an overdue bill takes it out of the overdue group until the snooze ends.
 */
object Priority {

    const val OVERDUE = 10.0
    const val TODAY = 6.0
    const val WITHIN_3_DAYS = 4.0
    const val WITHIN_7_DAYS = 2.0
    const val LATER = 1.0
    const val NO_DATE = 0.5

    fun urgency(effectiveDueAt: Long?, allDay: Boolean, now: Instant, zone: ZoneId): Double {
        if (effectiveDueAt == null) return NO_DATE
        if (isPastDue(effectiveDueAt, allDay, now, zone)) return OVERDUE
        val days = ChronoUnit.DAYS.between(
            now.atZone(zone).toLocalDate(),
            Instant.ofEpochMilli(effectiveDueAt).atZone(zone).toLocalDate(),
        )
        return when {
            days <= 0 -> TODAY
            days <= 3 -> WITHIN_3_DAYS
            days <= 7 -> WITHIN_7_DAYS
            else -> LATER
        }
    }

    fun isOverdue(task: Task, now: Instant, zone: ZoneId): Boolean {
        val due = task.effectiveDueAt(now) ?: return false
        return isPastDue(due, task.effectiveAllDay(now), now, zone)
    }

    fun score(task: Task, now: Instant, zone: ZoneId): Double =
        task.importance * urgency(task.effectiveDueAt(now), task.effectiveAllDay(now), now, zone)

    /** Overdue first, then score high→low, then earlier due (undated last), then id. */
    fun comparator(now: Instant, zone: ZoneId): Comparator<Task> =
        compareByDescending<Task> { isOverdue(it, now, zone) }
            .thenByDescending { score(it, now, zone) }
            .thenBy(nullsLast()) { it.effectiveDueAt(now) }
            .thenBy { it.id }

    fun sort(tasks: List<Task>, now: Instant, zone: ZoneId): List<Task> = tasks.sortedWith(comparator(now, zone))
}

/**
 * Overdue means: a timed task's due time has passed; an all-day task's local due date is before today.
 * An all-day task stays "today" for its whole day; its 09:00 time is only the reminder anchor.
 */
fun isPastDue(dueAt: Long, allDay: Boolean, now: Instant, zone: ZoneId): Boolean {
    if (!allDay) return dueAt < now.toEpochMilli()
    val dueDate = Instant.ofEpochMilli(dueAt).atZone(zone).toLocalDate()
    return dueDate.isBefore(now.atZone(zone).toLocalDate())
}

/**
 * The time that counts for ordering and labels: `snoozedUntil` while a snooze is pending, otherwise `dueAt`.
 */
fun Task.effectiveDueAt(now: Instant): Long? {
    val snooze = snoozedUntil
    return if (status == TaskStatus.SNOOZED && snooze != null && snooze > now.toEpochMilli()) snooze else dueAt
}

/** A pending snooze is a real clock time, so it's never all-day. */
fun Task.effectiveAllDay(now: Instant): Boolean = allDay && effectiveDueAt(now) == dueAt
