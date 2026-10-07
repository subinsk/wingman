package com.wingman.app.ui.format

import com.wingman.app.domain.Completion
import com.wingman.app.domain.formatDay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// Relative due labels ("Overdue 2d", "Today 6 PM") live in domain/DueLabel.kt; these are the screen-only bits.

/** "Done Tue 7 Oct, was due Mon 5 Oct", or "Done Tue 7 Oct" for an undated task. */
fun historyLine(completion: Completion, today: LocalDate, zone: ZoneId): String {
    val done = "Done " + formatDay(Instant.ofEpochMilli(completion.completedAt).atZone(zone).toLocalDate(), today)
    val due = completion.dueAtThen ?: return done
    return "$done, was due " + formatDay(Instant.ofEpochMilli(due).atZone(zone).toLocalDate(), today)
}

/** "Done Tue 7 Oct" for a finished one-off task, from when it was finished. */
fun doneLabel(doneAt: Long, today: LocalDate, zone: ZoneId): String =
    "Done " + formatDay(Instant.ofEpochMilli(doneAt).atZone(zone).toLocalDate(), today)
