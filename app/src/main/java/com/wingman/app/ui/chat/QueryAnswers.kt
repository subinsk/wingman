package com.wingman.app.ui.chat

import com.wingman.app.ai.QueryFilter
import com.wingman.app.domain.Priority
import com.wingman.app.domain.Task
import com.wingman.app.domain.dueLabel
import com.wingman.app.domain.effectiveDueAt
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** One line of a query answer: "Electricity bill · In 3 days". */
data class AnswerRow(val title: String, val label: String, val overdue: Boolean)

/** An answer computed in code, never by the model: a heading, up to [MAX_ROWS] rows, and an optional footer. */
data class QueryAnswer(val heading: String, val rows: List<AnswerRow>, val footer: String? = null)

/**
 * Answers a `query` action from the open tasks. Ranges are local calendar days of each task's effective due (a
 * pending snooze counts): this week runs to Sunday, next week is Monday to Sunday, this month to its last day.
 * Tasks that were already overdue before today only show under [QueryFilter.OVERDUE] and [QueryFilter.ALL];
 * the other answers mention them in the footer, so nothing late hides behind a narrow question.
 */
object QueryAnswers {

    const val MAX_ROWS = 10

    fun answer(filter: QueryFilter, tasks: List<Task>, now: Instant, zone: ZoneId): QueryAnswer {
        val today = now.atZone(zone).toLocalDate()
        val overdue = tasks
            .filter { Priority.isOverdue(it, now, zone) && dateOf(it, now, zone)?.isBefore(today) == true }
            .sortedBy { it.effectiveDueAt(now) }
        val picked = when (filter) {
            QueryFilter.OVERDUE -> tasks.filter { Priority.isOverdue(it, now, zone) }
            QueryFilter.ALL -> tasks
            else -> {
                val range = range(filter, today)
                tasks.filter { task -> dateOf(task, now, zone)?.let { it in range } == true }
            }
        }
        val sorted = picked.sortedWith(
            compareBy<Task, Long?>(nullsLast<Long>()) { it.effectiveDueAt(now) }.thenBy { it.id },
        )
        val rows = sorted.take(MAX_ROWS).map { task ->
            val label = task.dueLabel(now, zone)
            AnswerRow(task.title, label.text, label.isOverdue)
        }
        val more = (sorted.size - MAX_ROWS).takeIf { it > 0 }?.let { "And $it more. See all for the full list." }
        val lateNote = if (filter == QueryFilter.OVERDUE || filter == QueryFilter.ALL || overdue.isEmpty()) {
            null
        } else {
            lateFooter(overdue)
        }
        return QueryAnswer(
            heading = if (rows.isEmpty()) emptyHeading(filter) else heading(filter),
            rows = rows,
            footer = listOfNotNull(more, lateNote).joinToString(" ").ifEmpty { null },
        )
    }

    private fun dateOf(task: Task, now: Instant, zone: ZoneId): LocalDate? =
        task.effectiveDueAt(now)?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }

    private fun range(filter: QueryFilter, today: LocalDate): ClosedRange<LocalDate> = when (filter) {
        QueryFilter.DUE_TODAY -> today..today
        QueryFilter.DUE_TOMORROW -> today.plusDays(1)..today.plusDays(1)
        QueryFilter.DUE_THIS_WEEK -> today..today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        QueryFilter.DUE_NEXT_WEEK -> {
            val monday = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
            monday..monday.plusDays(6)
        }
        QueryFilter.DUE_THIS_MONTH -> today..today.with(TemporalAdjusters.lastDayOfMonth())
        QueryFilter.OVERDUE, QueryFilter.ALL -> LocalDate.MIN..LocalDate.MAX
    }

    private fun heading(filter: QueryFilter) = when (filter) {
        QueryFilter.DUE_TODAY -> "Here's what's due today:"
        QueryFilter.DUE_TOMORROW -> "Here's what's due tomorrow:"
        QueryFilter.DUE_THIS_WEEK -> "Here's what's due this week:"
        QueryFilter.DUE_NEXT_WEEK -> "Here's what's due next week:"
        QueryFilter.DUE_THIS_MONTH -> "Here's what's due this month:"
        QueryFilter.OVERDUE -> "These are running late:"
        QueryFilter.ALL -> "Everything on your list:"
    }

    private fun emptyHeading(filter: QueryFilter) = when (filter) {
        QueryFilter.DUE_TODAY -> "Nothing due today."
        QueryFilter.DUE_TOMORROW -> "Nothing due tomorrow."
        QueryFilter.DUE_THIS_WEEK -> "Nothing due this week."
        QueryFilter.DUE_NEXT_WEEK -> "Nothing due next week yet."
        QueryFilter.DUE_THIS_MONTH -> "Nothing due this month."
        QueryFilter.OVERDUE -> "Nothing's overdue. Nice work."
        QueryFilter.ALL -> "Your list is empty. Tell me what's coming up."
    }

    /** "Also overdue: Pay rent." / "Also overdue: Pay rent, Water bill and 2 more." */
    private fun lateFooter(overdue: List<Task>): String {
        val names = overdue.take(2).map { it.title }
        val rest = overdue.size - names.size
        val list = when {
            rest > 0 -> names.joinToString(", ") + " and $rest more"
            names.size == 2 -> names.joinToString(" and ")
            else -> names.single()
        }
        return "Also overdue: $list."
    }
}
