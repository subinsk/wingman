package com.wingman.app.domain.suggest

import com.wingman.app.domain.Category
import com.wingman.app.domain.Importance
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.TaskSource
import com.wingman.app.domain.defaultLeadMinutes
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

// "Wingman noticed": things found in notifications, SMS, the calendar (v3) and Gmail (v4), waiting for the user's
// Add. Plain Kotlin, unit tested. Nothing here ever creates a task by itself.

enum class SuggestionSource { NOTIFICATION, SMS, CALENDAR, GMAIL }

enum class SuggestionStatus { NEW, ADDED, DISMISSED }

/**
 * What an extractor found in one message or event: a task the user may want. [dueAt] is UTC millis; an all-day
 * candidate is due at 09:00 local ([com.wingman.app.domain.ALL_DAY_TIME]), like an all-day task. [amount] is the money
 * involved as written for display ("₹1,240"), when the text says it.
 */
data class Candidate(
    val title: String,
    val kind: TaskKind,
    val category: Category,
    val dueAt: Long?,
    val allDay: Boolean,
    val amount: String? = null,
)

/** One row of the suggestions inbox. [snippet] is the source text, at most [MAX_SNIPPET] characters. */
data class Suggestion(
    val id: Long = 0,
    val source: SuggestionSource,
    /** Unique per source item ("sms:…", "n:<package>:…", "cal:<event>:<start>"), so a rescan never adds it twice. */
    val sourceKey: String,
    val title: String,
    val kind: TaskKind,
    val category: Category,
    val dueAt: Long?,
    val allDay: Boolean,
    val amount: String?,
    val snippet: String,
    val createdAt: Long,
    val status: SuggestionStatus = SuggestionStatus.NEW,
    /** The task made from it, once added. */
    val taskId: Long? = null,
    /** Same thing seen through another source (the SMS and the bank app's notification): see [fingerprint]. */
    val fingerprint: String,
    /** Where it came from, for the card: the app's name, the SMS sender, the calendar's name. */
    val origin: String? = null,
)

const val MAX_SNIPPET = 200

/** The source text for the card: whitespace collapsed, cut to [MAX_SNIPPET] characters with an ellipsis. */
fun snippetOf(text: String): String {
    val flat = text.replace(Regex("\\s+"), " ").trim()
    return if (flat.length <= MAX_SNIPPET) flat else flat.take(MAX_SNIPPET - 1).trimEnd() + "…"
}

/**
 * The same bill or event, whichever source saw it, so the bank's SMS and its app's notification give one suggestion.
 * With an amount it's kind + local due day + the amount's digits ("BILL|2026-10-18|499"), since one source may name
 * the provider and the other not ("Pay bill" vs "Pay Airtel bill"). Otherwise the title's letters and digits plus the
 * day ("pay airtel bill|2026-10-18", "…|undated").
 */
fun Candidate.fingerprint(zone: ZoneId): String {
    val day = dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() } ?: "undated"
    val digits = amount?.substringBefore('.')?.filter { it.isDigit() }?.trimStart('0')
    if (!digits.isNullOrEmpty()) return "${kind.name}|$day|$digits"
    val words = title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()
    return "$words|$day"
}

/**
 * Whether a candidate is worth showing at [now]: due today or later (local days), or undated. A bill that fell due
 * before today is most likely paid already, and a past event is over.
 */
fun Candidate.isCurrent(now: Instant, zone: ZoneId): Boolean {
    val due = dueAt ?: return true
    val today = now.atZone(zone).toLocalDate()
    return !Instant.ofEpochMilli(due).atZone(zone).toLocalDate().isBefore(today)
}

/** A label for where it came from, for the task's notes ("an SMS from AX-AIRTEL"). */
private fun Suggestion.whereFrom(): String = when (source) {
    SuggestionSource.SMS -> origin?.let { "an SMS from $it" } ?: "an SMS"
    SuggestionSource.NOTIFICATION -> origin?.let { "a notification from $it" } ?: "a notification"
    SuggestionSource.CALENDAR -> origin?.let { "your calendar ($it)" } ?: "your calendar"
    SuggestionSource.GMAIL -> "Gmail"
}

/**
 * The task the user's Add makes: the suggestion's title, kind, category and due date, the default lead time for
 * that kind, normal importance, and the amount and source text in the notes. Timestamps are set by the repository.
 */
fun Suggestion.toTask(now: Instant): Task {
    val millis = now.toEpochMilli()
    val notes = listOfNotNull(
        amount?.let { "Amount: $it" },
        "Noticed in ${whereFrom()}: $snippet",
    ).joinToString("\n")
    return Task(
        title = title,
        notes = notes,
        kind = kind,
        category = category,
        importance = Importance.NORMAL,
        dueAt = dueAt,
        allDay = dueAt != null && allDay,
        leadMinutes = defaultLeadMinutes(kind, category),
        createdAt = millis,
        updatedAt = millis,
        source = TaskSource.SUGGESTION,
        sourceText = snippet,
    )
}
