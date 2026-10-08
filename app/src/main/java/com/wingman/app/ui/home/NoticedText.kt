package com.wingman.app.ui.home

import com.wingman.app.domain.formatClock
import com.wingman.app.domain.formatDay
import com.wingman.app.domain.suggest.Suggestion
import com.wingman.app.domain.suggest.SuggestionSource
import java.time.Instant
import java.time.ZoneId

/**
 * One "Wingman noticed" card (Home.html), from a v3/v4 suggestion. Plain Kotlin, unit tested. Wired into Home with
 * the v3 checklist; until then the section stays hidden.
 */
data class NoticedRowUi(
    val id: Long,
    val source: SuggestionSource,
    val title: String,
    /** "From Gmail · Airtel · Due Sat 18 Oct · ₹499". */
    val meta: String,
    /** The source text, for a second line (subject · preview). */
    val snippet: String,
)

private fun SuggestionSource.label() = when (this) {
    SuggestionSource.GMAIL -> "From Gmail"
    SuggestionSource.SMS -> "From an SMS"
    SuggestionSource.NOTIFICATION -> "From a notification"
    SuggestionSource.CALENDAR -> "From your calendar"
}

fun Suggestion.toNoticedRow(now: Instant, zone: ZoneId): NoticedRowUi {
    val today = now.atZone(zone).toLocalDate()
    val due = dueAt?.let {
        val at = Instant.ofEpochMilli(it).atZone(zone)
        val day = formatDay(at.toLocalDate(), today)
        if (allDay) "Due $day" else "Due $day, ${formatClock(at.toLocalTime())}"
    }
    val from = listOfNotNull(source.label(), origin?.trim()?.takeIf { it.isNotEmpty() }).joinToString(" · ")
    return NoticedRowUi(
        id = id,
        source = source,
        title = title,
        meta = listOfNotNull(from, due, amount).joinToString(" · "),
        snippet = snippet,
    )
}
