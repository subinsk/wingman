package com.wingman.app.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** How a widget row is colored: the ring and the label (Widget.html). */
enum class DueTone {
    /** Red ring, red label. */
    OVERDUE,

    /** Due today or tomorrow: violet ring, dark violet label. */
    SOON,

    /** Later or undated: muted ring, muted label. */
    LATER,
}

/**
 * One widget row. [dueAt] is the occurrence the row shows; tap-to-complete passes it back and is refused
 * once the task has moved to another occurrence (see [canCompleteFromWidget]).
 */
data class WidgetRow(
    val taskId: Long,
    val title: String,
    /** "Overdue 2d", "Today 6 PM", "In 3 days", "Fri 10 Oct"; empty for an undated task. */
    val label: String,
    val tone: DueTone,
    val dueAt: Long?,
)

/**
 * What the home screen widget shows at one moment.
 *
 * @property status the header line: "2 things need you", or "All clear today".
 * @property rows the top [WIDGET_MAX_ROWS] open tasks by priority score.
 * @property nextChangeAt when a label next changes during the day with no task write (see [nextLabelChange]);
 *   null if nothing will. The nightly change is [nextMidnightRun].
 */
data class WidgetSummary(
    val status: String,
    val rows: List<WidgetRow>,
    val nextChangeAt: Instant?,
)

const val WIDGET_MAX_ROWS = 5

/** The widget refreshes at this local time each night, just after the date (and so every label) changes. */
val WIDGET_MIDNIGHT_RUN: LocalTime = LocalTime.of(0, 1)

/** A due time counts as passed a moment after it ([isPastDue] is strict), so refresh slightly later. */
private val PAST_DUE_MARGIN: Duration = Duration.ofSeconds(5)

/** [openTasks] are the ACTIVE and SNOOZED tasks; the widget shows them sorted by [Priority]. */
fun widgetSummary(
    openTasks: List<Task>,
    now: Instant,
    zone: ZoneId,
    maxRows: Int = WIDGET_MAX_ROWS,
): WidgetSummary = WidgetSummary(
    status = widgetStatus(needsYouCount(openTasks, now, zone)),
    rows = Priority.sort(openTasks, now, zone).take(maxRows).map { it.toWidgetRow(now, zone) },
    nextChangeAt = nextLabelChange(openTasks, now),
)

/** Open tasks that are overdue or due today (a pending snooze counts at its snooze time), across all tasks. */
fun needsYouCount(openTasks: List<Task>, now: Instant, zone: ZoneId): Int =
    openTasks.count { task ->
        val due = task.effectiveDueAt(now) ?: return@count false
        Priority.urgency(due, task.effectiveAllDay(now), now, zone) >= Priority.TODAY
    }

/** "All clear today", "1 thing needs you", "2 things need you". */
fun widgetStatus(needsYou: Int): String = when {
    needsYou <= 0 -> "All clear today"
    needsYou == 1 -> "1 thing needs you"
    else -> "$needsYou things need you"
}

/** Overdue (red), due today or tomorrow (violet), anything later or undated (muted). */
fun Task.dueTone(now: Instant, zone: ZoneId): DueTone {
    val due = effectiveDueAt(now) ?: return DueTone.LATER
    if (isPastDue(due, effectiveAllDay(now), now, zone)) return DueTone.OVERDUE
    val days = ChronoUnit.DAYS.between(
        now.atZone(zone).toLocalDate(),
        Instant.ofEpochMilli(due).atZone(zone).toLocalDate(),
    )
    return if (days <= 1) DueTone.SOON else DueTone.LATER
}

fun Task.toWidgetRow(now: Instant, zone: ZoneId) = WidgetRow(
    taskId = id,
    title = title,
    label = if (effectiveDueAt(now) == null) "" else dueLabel(now, zone).text,
    tone = dueTone(now, zone),
    dueAt = dueAt,
)

/**
 * Whether a ring tap on a row that showed the occurrence due [shownDueAt] still applies: the task is open and
 * still on that occurrence. Deliberately not an `updatedAt` check, so bookkeeping that doesn't move the task
 * (a reminder firing and ending a snooze, a title edit) doesn't make the row's tap fail; once the task is
 * completed (a recurring one moves to its next due) the tap is refused, so a double tap or a stale row can't
 * complete the next occurrence too. Same rule as M2's notification Done ([matchesShownReminder]).
 */
fun Task.canCompleteFromWidget(shownDueAt: Long?): Boolean = matchesShownReminder(shownDueAt)

/**
 * The next moment a label changes during the day with time alone: a timed task's due time passing (it turns
 * overdue) or a snooze ending (the task goes back to its due time). +5 s, since "overdue" starts just after the
 * due time. Day-based changes happen at midnight ([nextMidnightRun]). Null if neither is ahead.
 */
fun nextLabelChange(openTasks: List<Task>, now: Instant): Instant? {
    val nowMs = now.toEpochMilli()
    val changes = openTasks.flatMap { task ->
        listOfNotNull(
            task.effectiveDueAt(now)?.takeIf { !task.effectiveAllDay(now) && it >= nowMs },
            task.snoozedUntil?.takeIf { task.status == TaskStatus.SNOOZED && it > nowMs },
        )
    }
    return changes.minOrNull()?.let { Instant.ofEpochMilli(it).plus(PAST_DUE_MARGIN) }
}

/** Today's [WIDGET_MIDNIGHT_RUN] if it's still ahead, otherwise tomorrow's. */
fun nextMidnightRun(now: Instant, zone: ZoneId): Instant {
    val local = now.atZone(zone)
    val today = local.toLocalDate().atTime(WIDGET_MIDNIGHT_RUN).atZone(zone)
    if (today.isAfter(local)) return today.toInstant()
    return local.toLocalDate().plusDays(1).atTime(WIDGET_MIDNIGHT_RUN).atZone(zone).toInstant()
}
