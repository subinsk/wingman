package com.wingman.app.ui.chat

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.TaskChanges
import com.wingman.app.domain.Category
import com.wingman.app.domain.DraftWarning
import com.wingman.app.domain.Importance
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskDraft
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.defaultLeadMinutes
import com.wingman.app.domain.describeLead
import com.wingman.app.domain.dueLabel
import com.wingman.app.domain.firstOccurrenceOnOrAfter
import com.wingman.app.domain.formatClock
import com.wingman.app.domain.formatDay
import com.wingman.app.domain.validateDraft
import com.wingman.app.ui.tasks.TaskForm
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

// The words on the confirmation cards (Chat.html). Pure, so the wording is unit tested.

/** One "label · value" line on a card. [warn] paints the value red (a due date in the past). */
data class CardRow(val label: String, val value: String, val warn: Boolean = false)

/** The create card: a title and the rows under it. */
data class CreateCard(val title: String, val rows: List<CardRow>, val pastDue: Boolean)

/** A card for a change to an existing task: "Mark “Pay rent” done?" with optional detail rows. */
data class ChangeCard(
    val question: String,
    val rows: List<CardRow> = emptyList(),
    /** A plain line under the question ("It was due Mon 5 Oct."), red when [warn]. */
    val detail: String? = null,
    val warn: Boolean = false,
    /** The confirm button: "Mark done", "Snooze", "Save change", "Delete". */
    val confirm: String,
    val destructive: Boolean = false,
)

const val CREATE_INTRO = "Consider it handled. Here's what I'll save, tap anything to change it."
const val CHANGE_INTRO = "Here's what I'll do. Just say the word."
const val FALLBACK_TEXT = "I couldn't quite get that. Here's the form with what you said."
const val TOO_LONG_TEXT = "That's a lot for one message. Keep it under 500 characters, one or two things at a time."
const val MEMORY_FALLBACK_TEXT = "I can't find that in what you've ticked off so far. Once it's done through me, I'll remember."
const val TIMEOUT_TEXT = "That took too long. Try again?"
const val BACKGROUND_STOP_TEXT = "I stopped when you left the app. Send it again when you're back, or use the form."

// General chat
const val TRIMMED_TEXT = "Older messages trimmed"
const val STOPPED_NOTE = "Stopped."
const val TIME_CAP_NOTE = "I ran out of time there. Ask me to carry on?"
const val BACKGROUND_CHAT_NOTE = "I stopped when you left the app."
const val LOST_THREAD_NOTE = "I lost my train of thought there. Try asking again?"
const val STOPPED_EMPTY_TEXT = "Okay, stopped."
const val EMPTY_REPLY_TEXT = "I've got nothing on that one. Try asking another way?"
const val BACKGROUND_CHAT_TEXT = "I stopped when you left the app. Ask me again when you're back."
const val CHAT_INTRO = "Tell me what's coming up, like \"pay rent on the 5th every month\", or ask me anything."

private val DAY_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val DAY_MONTH_YEAR: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val WEEKDAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)

fun Category.label(): String = name.lowercase().replaceFirstChar { it.uppercase() }

fun TaskKind.label(): String = when (this) {
    TaskKind.TASK -> "Task"
    TaskKind.EXPIRY -> "Expiry"
    TaskKind.BILL -> "Bill"
}

fun importanceLabel(level: Int): String = when (level) {
    Importance.LOW -> "Low"
    Importance.HIGH -> "High"
    else -> "Normal"
}

/** “Pay rent” with curly quotes. */
fun quoted(title: String) = "“$title”"

/**
 * A repeating task needs a date; the pipeline fills the first occurrence, but don't trust that blindly.
 * Leaves everything else as the model said it.
 */
fun AiAction.CreateTask.effectiveDue(today: LocalDate): LocalDate? =
    due ?: recurrence?.let(Recurrence::parse)?.firstOccurrenceOnOrAfter(today)

fun AiAction.CreateTask.leadMinutes(): Int = leadDays?.let { it * MINUTES_PER_DAY } ?: defaultLeadMinutes(kind, category)

fun AiAction.CreateTask.toDraft(today: LocalDate): TaskDraft {
    val date = effectiveDue(today)
    return TaskDraft(
        title = title,
        notes = notes,
        kind = kind,
        category = category,
        importance = importance,
        dueDate = date,
        dueTime = date?.let { time },
        recurrence = recurrence,
        leadMinutes = leadMinutes(),
    )
}

/** The M1 form with every field filled in, for the card's Edit. */
fun AiAction.CreateTask.toForm(today: LocalDate): TaskForm {
    val date = effectiveDue(today)
    return TaskForm(
        title = title,
        kind = kind,
        category = category,
        importance = importance,
        dueDate = date,
        dueTime = date?.let { time },
        recurrence = recurrence?.let(Recurrence::parse),
        leadMinutes = leadMinutes(),
        leadOverridden = leadDays != null,
        notes = notes.orEmpty(),
    )
}

object CardText {

    fun create(action: AiAction.CreateTask, now: Instant, zone: ZoneId): CreateCard {
        val today = now.atZone(zone).toLocalDate()
        val draft = action.toDraft(today)
        val pastDue = DraftWarning.DUE_IN_PAST in validateDraft(draft, now, zone).warnings
        val rows = buildList {
            val rule = action.recurrence?.let(Recurrence::parse)
            if (rule != null) add(CardRow("Repeats", rule.describe()))
            val date = draft.dueDate
            val dueLabel = if (rule != null) "Next due" else "Due"
            if (date == null) {
                add(CardRow(dueLabel, "No date"))
            } else {
                val value = formatDay(date, today) + (draft.dueTime?.let { ", " + formatClock(it) } ?: "")
                add(CardRow(dueLabel, if (pastDue) "$value (already passed)" else value, warn = pastDue))
                add(CardRow("Remind me", remindText(draft.leadMinutes, allDay = draft.dueTime == null)))
            }
            add(CardRow("Category", action.category.label()))
            if (action.kind != TaskKind.TASK) add(CardRow("Type", action.kind.label()))
            if (action.importance != Importance.NORMAL) add(CardRow("Importance", importanceLabel(action.importance)))
            action.notes?.trim()?.takeIf { it.isNotEmpty() }?.let { add(CardRow("Notes", it)) }
        }
        return CreateCard(title = action.title.trim(), rows = rows, pastDue = pastDue)
    }

    /** "1 day before, 9 AM" for all-day tasks (their reminders anchor at 9 AM), "At due time" otherwise. */
    fun remindText(leadMinutes: Int, allDay: Boolean): String = when {
        leadMinutes <= 0 && allDay -> "On the day, 9 AM"
        leadMinutes <= 0 -> "At due time"
        allDay && leadMinutes % MINUTES_PER_DAY == 0 -> describeLead(leadMinutes) + ", 9 AM"
        else -> describeLead(leadMinutes)
    }

    fun complete(task: Task, now: Instant, zone: ZoneId): ChangeCard {
        val detail = task.dueAt?.let {
            val state = duePhrase(task.dueLabel(now, zone).phrase)
            if (task.recurrence?.let(Recurrence::parse) != null) {
                "This one's $state; I'll line up the next."
            } else {
                "It's $state."
            }
        }
        return ChangeCard(question = "Mark ${quoted(task.title)} done?", detail = detail, confirm = "Mark done")
    }

    /** "due today", "due in 3 days", "due Fri 16 Oct", "2 days late", "overdue". */
    private fun duePhrase(phrase: String): String =
        if (phrase.startsWith("due") || phrase.endsWith("late") || phrase == "overdue") phrase else "due $phrase"

    fun snooze(task: Task, until: LocalDateTime, now: Instant, zone: ZoneId): ChangeCard {
        val past = !until.atZone(zone).toInstant().isAfter(now)
        return ChangeCard(
            question = "Snooze ${quoted(task.title)} until ${whenPhrase(until.toLocalDate(), until.toLocalTime(), now, zone)}?",
            detail = if (past) "That time has already passed." else null,
            warn = past,
            confirm = "Snooze",
        )
    }

    /** "Move “X” to 3 Nov?" when only the date or time moves; otherwise "Update “X”?" with a row per change. */
    fun update(task: Task, changes: TaskChanges, now: Instant, zone: ZoneId): ChangeCard {
        val today = now.atZone(zone).toLocalDate()
        val current = task.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone) }
        val newDate = changes.due ?: current?.toLocalDate()
        val newTime = changes.time ?: current?.takeIf { !task.allDay }?.toLocalTime()
        val moves = changes.due != null || changes.time != null
        val target = newDate?.let { date ->
            shortDay(date, today) + (newTime?.let { ", " + formatClock(it) } ?: "")
        } ?: changes.time?.let(::formatClock)
        val past = newDate != null && moves &&
            !newDate.atTime(newTime ?: LocalTime.MAX).atZone(zone).toInstant().isAfter(now)
        val others = otherChanges(changes)
        if (others.isEmpty() && target != null) {
            return ChangeCard(
                question = "Move ${quoted(task.title)} to $target?",
                detail = if (past) "That's already in the past." else null,
                warn = past,
                confirm = "Move it",
            )
        }
        val rows = buildList {
            if (moves && target != null) add(CardRow("Due", target, warn = past))
            addAll(others)
        }
        return ChangeCard(question = "Update ${quoted(task.title)}?", rows = rows, confirm = "Save change")
    }

    fun delete(task: Task): ChangeCard = ChangeCard(
        question = "Delete ${quoted(task.title)}?",
        detail = "This can't be undone.",
        confirm = "Delete",
        destructive = true,
    )

    private fun otherChanges(changes: TaskChanges): List<CardRow> = buildList {
        changes.title?.let { add(CardRow("Title", it.trim())) }
        changes.recurrence?.let { rule ->
            add(CardRow("Repeats", Recurrence.parse(rule)?.describe() ?: rule))
        }
        changes.leadDays?.let { add(CardRow("Remind me", remindText(it * MINUTES_PER_DAY, allDay = false))) }
        changes.category?.let { add(CardRow("Category", it.label())) }
        changes.kind?.let { add(CardRow("Type", it.label())) }
        changes.importance?.let { add(CardRow("Importance", importanceLabel(it))) }
        changes.notes?.let { add(CardRow("Notes", it.trim())) }
    }

    /** "3 Nov", or "3 Nov 2027" in another year. */
    fun shortDay(date: LocalDate, today: LocalDate): String =
        (if (date.year == today.year) DAY_MONTH else DAY_MONTH_YEAR).format(date)

    /** "today 6 PM", "tomorrow 9 AM", "Fri 9 AM" (within the week), else "Fri 16 Oct, 9 AM". */
    fun whenPhrase(date: LocalDate, time: LocalTime, now: Instant, zone: ZoneId): String {
        val today = now.atZone(zone).toLocalDate()
        val clock = formatClock(time)
        return when (ChronoUnit.DAYS.between(today, date)) {
            0L -> "today $clock"
            1L -> "tomorrow $clock"
            in 2L..6L -> WEEKDAY.format(date) + " " + clock
            else -> formatDay(date, today) + ", " + clock
        }
    }
}

private const val MINUTES_PER_DAY = 24 * 60
