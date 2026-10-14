package com.wingman.app.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * The daily brief notification (v2): "Morning! 3 things today" / "Pay rent (2 days late), Curd expires, Call
 * the plumber at 6 PM."
 *
 * @property count how many things need the user today (overdue + due today), all of them, not only those named.
 */
data class MorningBrief(val title: String, val body: String, val count: Int) {
    val allClear: Boolean get() = count == 0
}

/** At most this many tasks are named; the rest are "and N more". */
const val BRIEF_MAX_ITEMS = 4

/** Longer titles are shortened in the brief, so one long title can't push the others out of the shade. */
const val BRIEF_TITLE_CHARS = 40

/** The default brief time. */
val DEFAULT_BRIEF_TIME: LocalTime = LocalTime.of(8, 0)

/**
 * Builds the brief from the open tasks (ACTIVE and SNOOZED) at [now]: everything overdue or due today in [zone],
 * in priority order (overdue first, [Priority.sort]); a pending snooze counts at its snooze time, as everywhere.
 *
 * - Overdue from an earlier day: "Pay rent (2 days late)". A timed task earlier today: "Call Sam (was 7 AM)".
 * - Due later today: "Call the plumber at 6 PM"; all-day: just the title.
 * - Nothing today: "All clear today", and the body mentions tomorrow's first thing if there is one.
 * - The greeting follows the hour: "Morning!" before noon, "Afternoon!" until 5 PM, then "Evening!".
 */
fun morningBrief(openTasks: List<Task>, now: Instant, zone: ZoneId): MorningBrief {
    val greeting = briefGreeting(now.atZone(zone).toLocalTime())
    val today = Priority.sort(openTasks, now, zone).filter { task ->
        val due = task.effectiveDueAt(now) ?: return@filter false
        Priority.urgency(due, task.effectiveAllDay(now), now, zone) >= Priority.TODAY
    }
    if (today.isEmpty()) return allClear(openTasks, greeting, now, zone)

    val named = today.take(BRIEF_MAX_ITEMS).map { briefItem(it, now, zone) }
    val more = today.size - named.size
    val things = if (today.size == 1) "1 thing today" else "${today.size} things today"
    val list = when {
        more > 0 -> named.joinToString(", ") + ", and $more more"
        named.size == 1 -> named.single()
        else -> named.joinToString(", ")
    }
    return MorningBrief(title = "$greeting $things", body = "$list.", count = today.size)
}

private fun allClear(openTasks: List<Task>, greeting: String, now: Instant, zone: ZoneId): MorningBrief {
    val tomorrow = now.atZone(zone).toLocalDate().plusDays(1)
    val next = Priority.sort(openTasks, now, zone).firstOrNull { task ->
        val due = task.effectiveDueAt(now) ?: return@firstOrNull false
        Instant.ofEpochMilli(due).atZone(zone).toLocalDate() == tomorrow
    }
    val body = if (next != null) {
        "Nothing due today. Tomorrow: ${briefItem(next, now, zone)}."
    } else {
        "Nothing due today. Enjoy it, I've got your back."
    }
    return MorningBrief(title = "$greeting All clear today", body = body, count = 0)
}

/** One task as the brief names it. */
internal fun briefItem(task: Task, now: Instant, zone: ZoneId): String {
    val title = shorten(task.title.trim())
    val due = task.effectiveDueAt(now) ?: return title
    val allDay = task.effectiveAllDay(now)
    val dueAt = Instant.ofEpochMilli(due).atZone(zone)
    val days = ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), dueAt.toLocalDate())
    return when {
        isPastDue(due, allDay, now, zone) && days < 0 -> "$title (${if (days == -1L) "1 day" else "${-days} days"} late)"
        isPastDue(due, allDay, now, zone) -> "$title (was ${formatClock(dueAt.toLocalTime())})"
        allDay -> title
        else -> "$title at ${formatClock(dueAt.toLocalTime())}"
    }
}

/** "Morning!", "Afternoon!", "Evening!" by the local time the brief goes out. */
fun briefGreeting(time: LocalTime): String = when {
    time.hour < 12 -> "Morning!"
    time.hour < 17 -> "Afternoon!"
    else -> "Evening!"
}

private fun shorten(title: String): String =
    if (title.length <= BRIEF_TITLE_CHARS) title else title.take(BRIEF_TITLE_CHARS - 1).trimEnd() + "…"

/** A brief that was due but couldn't go out on time (phone off, alarms wiped) still goes out within this window. */
val BRIEF_CATCH_UP: Duration = Duration.ofHours(3)

/**
 * When the next brief should go out, for a brief set at [time] in [zone]:
 * - today at [time] if that's still ahead;
 * - **now** if today's time passed less than [BRIEF_CATCH_UP] ago and today's brief hasn't gone out
 *   ([lastPostedOn] isn't today) and wasn't skipped by a settings change ([skippedOn], see
 *   [briefHandledDayOnChange]), so a reboot or force-stop around 08:00 doesn't lose the day's brief;
 * - otherwise tomorrow at [time]. A time that doesn't exist that day (a DST gap) moves forward, as
 *   [ZonedDateTime.of] does.
 */
fun nextBriefAt(
    now: Instant,
    zone: ZoneId,
    time: LocalTime,
    lastPostedOn: LocalDate?,
    skippedOn: LocalDate? = null,
): Instant {
    val local = now.atZone(zone)
    val todayAt = ZonedDateTime.of(local.toLocalDate(), time, zone).toInstant()
    if (todayAt.isAfter(now)) return todayAt
    val postedToday = lastPostedOn == local.toLocalDate() || skippedOn == local.toLocalDate()
    if (!postedToday && Duration.between(todayAt, now) < BRIEF_CATCH_UP) return now
    return ZonedDateTime.of(local.toLocalDate().plusDays(1), time, zone).toInstant()
}

/** A brief delivered later than this after its time (the phone slept through it) is dropped, not posted. */
val BRIEF_STALE_AFTER: Duration = Duration.ofHours(12)

/** What to do with one alarm delivery: [day] is the day it was for; [post] whether to show it. */
data class BriefDelivery(val day: LocalDate, val post: Boolean)

/**
 * The brief's alarm was set for [scheduledAt] and is being handled at [now]. The day it counts for is the day it
 * was **scheduled** for, not the day it arrived: a 22:00 brief that the phone's sleep held back until 07:00 mustn't
 * use up tonight's. It's posted unless that day's already went out or it's more than [BRIEF_STALE_AFTER] late
 * (an evening brief at breakfast helps nobody), or that day was skipped by a settings change ([skippedOn]). A
 * missing or future [scheduledAt] (the clock moved back) means now.
 */
fun briefDelivery(
    scheduledAt: Instant?,
    now: Instant,
    zone: ZoneId,
    lastPostedOn: LocalDate?,
    skippedOn: LocalDate? = null,
): BriefDelivery {
    val due = scheduledAt?.takeIf { !it.isAfter(now) } ?: now
    val day = due.atZone(zone).toLocalDate()
    val fresh = Duration.between(due, now) <= BRIEF_STALE_AFTER
    return BriefDelivery(day, post = fresh && lastPostedOn != day && skippedOn != day)
}

/**
 * When the brief is switched on or its time is changed at [now]: the day to record as already handled, or null.
 * If [time] has already passed today, today counts as handled (the brief starts tomorrow), and that has to be
 * *stored*, or the next re-arm with catch-up (app start, boot, the daily sweep) would see "not sent today" within
 * [BRIEF_CATCH_UP] and post it at once. A time still ahead today needs nothing.
 *
 * Stored apart from the day a brief was really posted (it's `skippedOn` for [nextBriefAt] and [briefDelivery]) and
 * replaced on every change: switching on at 09:00 with an 08:00 brief skips today, and then moving it to 10:00
 * (still ahead) clears the skip, so today's brief goes out at 10:00. A brief that really went out today is never
 * sent twice, whatever the time is moved to.
 */
fun briefHandledDayOnChange(now: Instant, zone: ZoneId, time: LocalTime): LocalDate? {
    val local = now.atZone(zone)
    val todayAt = ZonedDateTime.of(local.toLocalDate(), time, zone).toInstant()
    return if (todayAt.isAfter(now)) null else local.toLocalDate()
}
