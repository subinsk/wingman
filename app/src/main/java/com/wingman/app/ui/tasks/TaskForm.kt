package com.wingman.app.ui.tasks

import com.wingman.app.domain.Category
import com.wingman.app.domain.Importance
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskDraft
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.defaultLeadMinutes
import com.wingman.app.domain.firstOccurrenceOnOrAfter
import com.wingman.app.domain.matches
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId

/** The "Repeats" chips. */
enum class RepeatKind(val label: String) {
    NONE("None"),
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly"),
    YEARLY("Yearly"),
}

/**
 * The add/edit form's state. Plain Kotlin so the rules are unit tested:
 *
 * - The lead time follows `defaultLeadMinutes(kind, category)` until the user picks one.
 * - Picking a repeat rule suggests a due date: the current one if it already fits the rule, otherwise
 *   the rule's first date on or after the current date (or today).
 * - When the due date changes, a rule that already fits the new date is kept as it is (MONTHLY:31 fits
 *   30 Nov, YEARLY:02-29 fits 28 Feb 2027). Otherwise monthly-on-day-N, yearly and single-day weekly
 *   rules follow the new date, so the rule and the date can't disagree.
 * - [encode]/[decode] save the form as a string for SavedStateHandle, so it survives process death.
 */
data class TaskForm(
    val title: String = "",
    val kind: TaskKind = TaskKind.TASK,
    val category: Category = Category.OTHER,
    val importance: Int = Importance.NORMAL,
    val dueDate: LocalDate? = null,
    /** Null means all-day. */
    val dueTime: LocalTime? = null,
    val recurrence: Recurrence? = null,
    val leadMinutes: Int = defaultLeadMinutes(kind, category),
    val leadOverridden: Boolean = false,
    val notes: String = "",
) {
    val repeatKind: RepeatKind
        get() = when (recurrence) {
            null -> RepeatKind.NONE
            Recurrence.Daily -> RepeatKind.DAILY
            is Recurrence.Weekly -> RepeatKind.WEEKLY
            is Recurrence.Monthly, Recurrence.MonthlyLast -> RepeatKind.MONTHLY
            is Recurrence.Yearly -> RepeatKind.YEARLY
        }

    fun toDraft() = TaskDraft(
        title = title,
        notes = notes,
        kind = kind,
        category = category,
        importance = importance,
        dueDate = dueDate,
        dueTime = dueDate?.let { dueTime },
        recurrence = recurrence?.format(),
        leadMinutes = leadMinutes,
    )

    /**
     * A three-way merge for a save that met a newer copy of the task ([theirs], e.g. Done tapped on a reminder moved
     * it to next month): every field the user changed since [base] (the form as loaded) keeps the user's value,
     * everything else takes the newer one. The schedule (due date, time, repeat rule) moves as one, so a rule never
     * lands on a date it doesn't fit; so do the lead time and whether it was picked by hand.
     */
    fun mergedOnto(base: TaskForm, theirs: TaskForm): TaskForm {
        fun <T> pick(mine: T, loaded: T, newer: T): T = if (mine != loaded) mine else newer
        val schedule = pick(
            Triple(dueDate, dueTime, recurrence),
            Triple(base.dueDate, base.dueTime, base.recurrence),
            Triple(theirs.dueDate, theirs.dueTime, theirs.recurrence),
        )
        val lead = pick(leadMinutes to leadOverridden, base.leadMinutes to base.leadOverridden, theirs.leadMinutes to theirs.leadOverridden)
        return TaskForm(
            title = pick(title, base.title, theirs.title),
            kind = pick(kind, base.kind, theirs.kind),
            category = pick(category, base.category, theirs.category),
            importance = pick(importance, base.importance, theirs.importance),
            dueDate = schedule.first,
            dueTime = schedule.second,
            recurrence = schedule.third,
            leadMinutes = lead.first,
            leadOverridden = lead.second,
            notes = pick(notes, base.notes, theirs.notes),
        )
    }

    /** A bill filed under "Other" moves to "Bills"; the lead time follows unless it was overridden. */
    fun withKind(kind: TaskKind): TaskForm {
        val category = if (kind == TaskKind.BILL && category == Category.OTHER) Category.BILLS else category
        return copy(kind = kind, category = category).withDefaultLead()
    }

    fun withCategory(category: Category) = copy(category = category).withDefaultLead()

    fun withLead(minutes: Int) = copy(leadMinutes = minutes, leadOverridden = true)

    private fun withDefaultLead() = if (leadOverridden) this else copy(leadMinutes = defaultLeadMinutes(kind, category))

    /** Clearing the date clears the time too. A repeat rule that doesn't fit the new date follows it. */
    fun withDueDate(date: LocalDate?): TaskForm {
        if (date == null) return copy(dueDate = null, dueTime = null)
        val current = recurrence
        if (current == null || current.matches(date)) return copy(dueDate = date)
        val rule = when (val r = current) {
            is Recurrence.Monthly -> Recurrence.Monthly(date.dayOfMonth)
            is Recurrence.Yearly -> Recurrence.Yearly(MonthDay.from(date))
            is Recurrence.Weekly -> if (r.days.size == 1) Recurrence.Weekly(setOf(date.dayOfWeek)) else r
            else -> r
        }
        return copy(dueDate = date, recurrence = rule)
    }

    fun withDueTime(time: LocalTime?) = copy(dueTime = time)

    fun withRepeat(kind: RepeatKind, today: LocalDate): TaskForm {
        val anchor = dueDate ?: today
        val rule = when (kind) {
            RepeatKind.NONE -> null
            RepeatKind.DAILY -> Recurrence.Daily
            RepeatKind.WEEKLY -> (recurrence as? Recurrence.Weekly) ?: Recurrence.Weekly(setOf(anchor.dayOfWeek))
            RepeatKind.MONTHLY -> recurrence.takeIf { it is Recurrence.Monthly || it == Recurrence.MonthlyLast }
                ?: Recurrence.Monthly(anchor.dayOfMonth)
            RepeatKind.YEARLY -> Recurrence.Yearly(MonthDay.from(anchor))
        }
        return withRule(rule, today)
    }

    /** Weekday chips. The last selected day can't be turned off. */
    fun withWeekdayToggled(day: DayOfWeek, today: LocalDate): TaskForm {
        val days = (recurrence as? Recurrence.Weekly)?.days ?: return this
        val updated = if (day in days) days - day else days + day
        if (updated.isEmpty()) return this
        return withRule(Recurrence.Weekly(updated), today)
    }

    /** Monthly "on the Nth" (N from the due date) or "last day". */
    fun withMonthlyLast(last: Boolean, today: LocalDate): TaskForm {
        if (repeatKind != RepeatKind.MONTHLY) return this
        val rule = if (last) Recurrence.MonthlyLast else Recurrence.Monthly((dueDate ?: today).dayOfMonth)
        return withRule(rule, today)
    }

    private fun withRule(rule: Recurrence?, today: LocalDate): TaskForm {
        if (rule == null) return copy(recurrence = null)
        val due = dueDate
        val suggested = if (due != null && rule.matches(due)) due else rule.firstOccurrenceOnOrAfter(maxOf(due ?: today, today))
        return copy(recurrence = rule, dueDate = suggested)
    }

    fun encode(): String = JSON.encodeToString(
        SavedForm.serializer(),
        SavedForm(
            title = title,
            kind = kind,
            category = category,
            importance = importance,
            dueDate = dueDate?.toString(),
            dueTime = dueTime?.toString(),
            recurrence = recurrence?.format(),
            leadMinutes = leadMinutes,
            leadOverridden = leadOverridden,
            notes = notes,
        ),
    )

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        /** The form saved by [encode], or null if [text] can't be read. */
        fun decode(text: String): TaskForm? = runCatching {
            val saved = JSON.decodeFromString(SavedForm.serializer(), text)
            TaskForm(
                title = saved.title,
                kind = saved.kind,
                category = saved.category,
                importance = saved.importance,
                dueDate = saved.dueDate?.let(LocalDate::parse),
                dueTime = saved.dueTime?.let(LocalTime::parse),
                recurrence = saved.recurrence?.let(Recurrence::parse),
                leadMinutes = saved.leadMinutes,
                leadOverridden = saved.leadOverridden,
                notes = saved.notes,
            )
        }.getOrNull()

        /** A blank form, optionally with a title (M4 opens it with the raw sentence). */
        fun new(title: String? = null) = TaskForm(title = title.orEmpty())

        fun from(task: Task, zone: ZoneId): TaskForm {
            val due = task.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone) }
            return TaskForm(
                title = task.title,
                kind = task.kind,
                category = task.category,
                importance = task.importance,
                dueDate = due?.toLocalDate(),
                dueTime = if (due == null || task.allDay) null else due.toLocalTime(),
                recurrence = task.recurrence?.let(Recurrence::parse),
                leadMinutes = task.leadMinutes,
                leadOverridden = task.leadMinutes != defaultLeadMinutes(task.kind, task.category),
                notes = task.notes.orEmpty(),
            )
        }
    }
}

/** [TaskForm] as plain values, for SavedStateHandle. Dates are ISO strings, the rule is its stored form. */
@Serializable
private data class SavedForm(
    val title: String,
    val kind: TaskKind,
    val category: Category,
    val importance: Int,
    val dueDate: String?,
    val dueTime: String?,
    val recurrence: String?,
    val leadMinutes: Int,
    val leadOverridden: Boolean,
    val notes: String,
)
