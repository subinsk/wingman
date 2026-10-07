package com.wingman.app.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** All-day tasks are due at 09:00 local. */
val ALL_DAY_TIME: LocalTime = LocalTime.of(9, 0)

/** UTC millis for a local [date] and optional [time]; no time means all-day at [ALL_DAY_TIME]. */
fun dueAtMillis(date: LocalDate, time: LocalTime?, zone: ZoneId): Long =
    ZonedDateTime.of(date, time ?: ALL_DAY_TIME, zone).toInstant().toEpochMilli()

/**
 * A relative due label, shared by Home, the task list, notifications and the widget.
 *
 * @property text short form for rows and the widget: "Overdue 2d", "Today 6 PM", "In 3 days", "Fri 10 Oct".
 * @property phrase lower-case words for sentences like "Pay rent · 2 days late".
 * @property isOverdue color it red (#C4281C).
 */
data class DueLabel(val text: String, val phrase: String, val isOverdue: Boolean)

// Fixed English locale so "PM" and month names match the rest of the copy.
private val DAY_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val DAY_MONTH_YEAR: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
private val HOUR: DateTimeFormatter = DateTimeFormatter.ofPattern("h a", Locale.ENGLISH)
private val HOUR_MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

/** Evening cut-off for "tonight" in phrases. */
private val TONIGHT_FROM: LocalTime = LocalTime.of(19, 0)

/** "6 PM", or "6:30 PM" when the minutes matter. */
fun formatClock(time: LocalTime): String = (if (time.minute == 0) HOUR else HOUR_MINUTE).format(time)

/** "Fri 10 Oct", adding the year when it isn't [today]'s year. */
fun formatDay(date: LocalDate, today: LocalDate): String =
    (if (date.year == today.year) DAY_MONTH else DAY_MONTH_YEAR).format(date)

/**
 * - overdue: "Overdue 2d" (an earlier day) or "Overdue" (a timed task earlier today)
 * - today: "Today 6 PM", or "Today" for all-day (all day long; see [isPastDue])
 * - tomorrow: "Tomorrow 9 AM", or "Tomorrow"
 * - 2–6 days ahead: "In 3 days"
 * - later: "Fri 10 Oct" ("Fri 8 Jan 2027" in another year)
 */
fun dueLabel(dueAt: Long?, allDay: Boolean, now: Instant, zone: ZoneId): DueLabel {
    if (dueAt == null) return DueLabel("No date", "no date", isOverdue = false)
    val due = Instant.ofEpochMilli(dueAt).atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(today, due.toLocalDate())
    val clock = formatClock(due.toLocalTime())

    if (isPastDue(dueAt, allDay, now, zone)) {
        val late = -days
        return when {
            late >= 1 -> DueLabel("Overdue ${late}d", if (late == 1L) "1 day late" else "$late days late", true)
            else -> DueLabel("Overdue", "overdue", true)
        }
    }
    return when {
        days == 0L && allDay -> DueLabel("Today", "today", false)
        days == 0L -> {
            val phrase = if (due.toLocalTime() >= TONIGHT_FROM) "tonight at $clock" else "today at $clock"
            DueLabel("Today $clock", phrase, false)
        }
        days == 1L && allDay -> DueLabel("Tomorrow", "tomorrow", false)
        days == 1L -> DueLabel("Tomorrow $clock", "tomorrow at $clock", false)
        days <= 6L -> DueLabel("In $days days", "in $days days", false)
        else -> formatDay(due.toLocalDate(), today).let { DueLabel(it, "due $it", false) }
    }
}

/** [dueLabel] at the task's effective time (a pending snooze counts as a timed due). */
fun Task.dueLabel(now: Instant, zone: ZoneId): DueLabel = dueLabel(effectiveDueAt(now), effectiveAllDay(now), now, zone)
