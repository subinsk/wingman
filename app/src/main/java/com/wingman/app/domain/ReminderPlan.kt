package com.wingman.app.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Which reminder of a task an alarm is for. Each task has at most one alarm per slot.
 * - [FIRST]: `dueAt − leadMinutes`, or the snooze time while snoozed.
 * - [DUE]: a second alarm at `dueAt` for importance-3 tasks.
 * - [NAG]: once a day at 09:00 local while the task is overdue, starting the day after it was due.
 */
enum class ReminderSlot { FIRST, DUE, NAG }

/**
 * One alarm to arm: [at] is UTC epoch millis. [catchUp] marks a missed reminder being caught up, whose time
 * the scheduler remembers so a later re-plan doesn't push it further away.
 */
data class PlannedReminder(val slot: ReminderSlot, val at: Long, val catchUp: Boolean = false)

/** Overdue tasks are nagged once a day at this local time (the all-day anchor too). */
val NAG_TIME: LocalTime = ALL_DAY_TIME

/** A missed reminder is caught up this long after the plan is made. */
const val CATCH_UP_DELAY_MS: Long = 60_000L

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS
private const val DAY_MS = 24 * HOUR_MS

/**
 * The alarms a task needs from [now] on, earliest first. Pure: the scheduler arms the earliest of them (every
 * firing re-plans the task, so the rest follow).
 *
 * Nothing for DONE/ARCHIVED or undated tasks, except an undated task that's **snoozed** (v3: a location reminder's
 * "Tomorrow 9 AM", or a chat snooze): one FIRST at the snooze time (or a catch-up if that passed unhandled), so the
 * snooze ends and the user hears about it. Every instant is after [now].
 *
 * **Snoozed** (status SNOOZED with a `snoozedUntil`): FIRST at the snooze time (or a catch-up, if the snooze
 * time passed without the alarm being handled), DUE at `dueAt` if importance 3 and it's still later, and the
 * NAG after that.
 *
 * **Not snoozed:** the future ones of FIRST (`dueAt − lead`), DUE (importance 3, unless it equals FIRST) and
 * the next NAG. Then, for the reminder that should have fired most recently ([lastExpectedReminder]):
 * - if the user hasn't seen the task since (no reminder shown and no edit after it), it was **missed** (phone
 *   off, alarm lost, app force-stopped): catch it up [CATCH_UP_DELAY_MS] from now, never later than `dueAt`.
 * - if it's the lead reminder and the user created or edited the task inside the lead window, see
 *   [leadWindowReminder]: never a ping straight after typing it, never silence until the due day for a long
 *   lead.
 *
 * [pendingCatchUp] is the catch-up time armed by an earlier plan, if any. While it's still ahead (and no more
 * than [CATCH_UP_DELAY_MS] away) it's kept, so repeated re-plans can't keep pushing a catch-up forward.
 */
fun reminderPlan(task: Task, now: Instant, zone: ZoneId, pendingCatchUp: Long? = null): List<PlannedReminder> {
    if (task.status != TaskStatus.ACTIVE && task.status != TaskStatus.SNOOZED) return emptyList()
    val nowMs = now.toEpochMilli()
    val catchUp = pendingCatchUp?.takeIf { it > nowMs && it <= nowMs + CATCH_UP_DELAY_MS } ?: (nowMs + CATCH_UP_DELAY_MS)
    val due = task.dueAt ?: run {
        val snooze = task.snoozedUntil?.takeIf { task.status == TaskStatus.SNOOZED } ?: return emptyList()
        return listOf(
            if (snooze > nowMs) PlannedReminder(ReminderSlot.FIRST, snooze)
            else PlannedReminder(ReminderSlot.FIRST, catchUp, catchUp = true),
        )
    }
    val nagStart = firstNagAt(due, zone)
    val important = task.importance >= Importance.HIGH
    val plan = mutableListOf<PlannedReminder>()

    val snooze = task.snoozedUntil?.takeIf { task.status == TaskStatus.SNOOZED }
    if (snooze != null) {
        val first = if (snooze > nowMs) PlannedReminder(ReminderSlot.FIRST, snooze)
        else PlannedReminder(ReminderSlot.FIRST, catchUp, catchUp = true)
        plan += first
        if (important && due > first.at) plan += PlannedReminder(ReminderSlot.DUE, due)
        plan += PlannedReminder(ReminderSlot.NAG, nextNagAfter(first.at, nagStart, zone))
        return plan.normalized()
    }

    val firstAt = due - task.leadMinutes.coerceAtLeast(0) * MINUTE_MS
    val lastExpected = lastExpectedReminder(task, firstAt, nagStart, now, zone)
    val seen = maxOf(task.updatedAt, task.lastRemindedAt ?: Long.MIN_VALUE)
    val remindedSinceEdit = task.lastRemindedAt?.let { it >= firstAt && it >= task.updatedAt } == true
    val cappedCatchUp = if (due > nowMs) minOf(catchUp, due) else catchUp

    when {
        lastExpected != null && seen < lastExpected.at ->
            plan += PlannedReminder(lastExpected.slot, cappedCatchUp, catchUp = true)
        firstAt <= nowMs && nowMs < due && !remindedSinceEdit -> {
            val at = leadWindowReminder(task.updatedAt, due, zone)
            // Past already (the phone was off at that 09:00): it was missed, so catch it up.
            plan += if (at > nowMs) PlannedReminder(ReminderSlot.FIRST, at)
            else PlannedReminder(ReminderSlot.FIRST, cappedCatchUp, catchUp = true)
        }
    }
    if (firstAt > nowMs) plan += PlannedReminder(ReminderSlot.FIRST, firstAt)
    if (important && due > nowMs && due != firstAt) plan += PlannedReminder(ReminderSlot.DUE, due)
    plan += PlannedReminder(ReminderSlot.NAG, nextNagAfter(nowMs, nagStart, zone))
    return plan.normalized()
}

/**
 * The lead reminder for a task created or edited at [editedAt], after its lead time had already started.
 * - Due more than a day after the edit (a passport with a 30-day lead added 25 days before expiry, a bill
 *   added two days before it's due): the first 09:00 at least an hour after the edit, so it's never an
 *   instant ping, and the user hears about it long before the due day. Never later than [dueAt].
 * - Due within a day of the edit: at [dueAt]; a reminder a minute after typing it would be silly.
 * Measured from the edit, not from now, so the answer doesn't change as time passes.
 */
fun leadWindowReminder(editedAt: Long, dueAt: Long, zone: ZoneId): Long {
    if (dueAt - editedAt <= DAY_MS) return dueAt
    return minOf(nextNagAfter(editedAt + HOUR_MS, Long.MIN_VALUE, zone), dueAt)
}

/**
 * The alarms to arm: each task's earliest planned reminder (the rest are re-planned when it fires), soonest
 * first, at most [limit] of them so the app stays under Android's 500-alarm cap. Tasks left out get armed by
 * a later sweep, once the soonest have fired.
 */
fun <K> earliestAlarms(plans: List<Pair<K, List<PlannedReminder>>>, limit: Int): List<Pair<K, PlannedReminder>> =
    plans.mapNotNull { (key, plan) -> plan.minByOrNull { it.at }?.let { key to it } }
        .sortedBy { (_, reminder) -> reminder.at }
        .take(limit)

/**
 * Whether a notification button (Done, Snooze) still applies to the task: it's open, and it's still on the
 * occurrence the notification was about ([shownDueAt]). A second tap on Done, or a stale notification after a
 * recurring task moved on, mustn't complete next month's occurrence too.
 */
fun Task.matchesShownReminder(shownDueAt: Long?): Boolean =
    (status == TaskStatus.ACTIVE || status == TaskStatus.SNOOZED) && dueAt == shownDueAt

/**
 * The reminder that should have fired most recently at [now] (ignoring snoozes), or null if none is due
 * yet: today's (or the latest) 09:00 nag once nagging has started, else DUE once an important task's due
 * time has passed, else FIRST once the lead time has passed.
 */
fun lastExpectedReminder(task: Task, firstAt: Long, nagStart: Long, now: Instant, zone: ZoneId): PlannedReminder? {
    val due = task.dueAt ?: return null
    val nowMs = now.toEpochMilli()
    return when {
        nowMs >= nagStart -> PlannedReminder(ReminderSlot.NAG, latestNagAtOrBefore(nowMs, zone))
        task.importance >= Importance.HIGH && due <= nowMs -> PlannedReminder(ReminderSlot.DUE, due)
        firstAt <= nowMs -> PlannedReminder(ReminderSlot.FIRST, firstAt)
        else -> null
    }
}

/** 09:00 on the day after the due date: the first daily nag. */
fun firstNagAt(dueAt: Long, zone: ZoneId): Long {
    val dueDate = Instant.ofEpochMilli(dueAt).atZone(zone).toLocalDate()
    return nagOn(dueDate.plusDays(1), zone)
}

/** The first 09:00 strictly after [after], but not before [nagStart]. */
fun nextNagAfter(after: Long, nagStart: Long, zone: ZoneId): Long {
    val date = Instant.ofEpochMilli(after).atZone(zone).toLocalDate()
    val sameDay = nagOn(date, zone)
    val next = if (sameDay > after) sameDay else nagOn(date.plusDays(1), zone)
    return maxOf(next, nagStart)
}

private fun latestNagAtOrBefore(at: Long, zone: ZoneId): Long {
    val date = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val sameDay = nagOn(date, zone)
    return if (sameDay <= at) sameDay else nagOn(date.minusDays(1), zone)
}

private fun nagOn(date: LocalDate, zone: ZoneId): Long = date.atTime(NAG_TIME).atZone(zone).toInstant().toEpochMilli()

/** One alarm per slot (the earliest wins) and per instant (FIRST before DUE before NAG), sorted by time. */
private fun List<PlannedReminder>.normalized(): List<PlannedReminder> =
    groupBy { it.slot }.values.map { same -> same.minBy { it.at } }
        .sortedWith(compareBy<PlannedReminder> { it.at }.thenBy { it.slot.ordinal })
        .distinctBy { it.at }

/** What to do with an alarm when it fires. */
enum class AlarmDecision {
    /** Show the reminder. */
    FIRE,

    /** The task is gone, finished, still snoozed, or changed since the alarm was armed: drop it. */
    STALE,

    /** A reminder for this task was shown moments ago (a race between reschedules): drop it. */
    DUPLICATE,
}

/** Two reminders for one task closer together than this are treated as one. */
const val DUPLICATE_WINDOW_MS: Long = 60_000L

/** Alarms can be delivered a little early or late; a snooze ending within this counts as ended. */
const val SNOOZE_TOLERANCE_MS: Long = 60_000L

/**
 * Whether an alarm armed when the task had [armedUpdatedAt] and [armedDueAt] should still fire at [now].
 * Any write to a task (edit, complete, undo, snooze) changes `updatedAt` and re-arms its alarms, so a
 * mismatch means the alarm is from an older version of the task.
 */
fun alarmDecision(task: Task?, armedUpdatedAt: Long, armedDueAt: Long?, now: Instant): AlarmDecision {
    if (task == null) return AlarmDecision.STALE
    if (task.status != TaskStatus.ACTIVE && task.status != TaskStatus.SNOOZED) return AlarmDecision.STALE
    if (task.updatedAt != armedUpdatedAt || task.dueAt != armedDueAt) return AlarmDecision.STALE
    val nowMs = now.toEpochMilli()
    val snooze = task.snoozedUntil
    if (task.status == TaskStatus.SNOOZED && snooze != null && snooze > nowMs + SNOOZE_TOLERANCE_MS) {
        return AlarmDecision.STALE
    }
    val last = task.lastRemindedAt
    if (last != null && nowMs - last in 0 until DUPLICATE_WINDOW_MS) return AlarmDecision.DUPLICATE
    return AlarmDecision.FIRE
}

/**
 * The task after a reminder was shown at [at]. A snooze that has ended goes back to ACTIVE with the snooze
 * cleared (a real change, so `updatedAt` moves too); otherwise only [Task.lastRemindedAt] is set, so screens
 * holding this task's `updatedAt` (the double-tap guard) aren't affected.
 */
fun Task.reminded(at: Instant): Task {
    val ms = at.toEpochMilli()
    val snooze = snoozedUntil
    val snoozeOver = status == TaskStatus.SNOOZED && (snooze == null || snooze <= ms + SNOOZE_TOLERANCE_MS)
    return if (snoozeOver) {
        copy(status = TaskStatus.ACTIVE, snoozedUntil = null, updatedAt = ms, lastRemindedAt = ms)
    } else {
        copy(lastRemindedAt = ms)
    }
}

/** The task snoozed until [until], or null if it can't be (finished, or [until] isn't in the future). */
fun Task.snoozed(until: Instant, now: Instant): Task? {
    if (status != TaskStatus.ACTIVE && status != TaskStatus.SNOOZED) return null
    if (!until.isAfter(now)) return null
    return copy(status = TaskStatus.SNOOZED, snoozedUntil = until.toEpochMilli(), updatedAt = now.toEpochMilli())
}
