package com.wingman.app.ui.chat

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.BACKGROUNDED_MESSAGE
import com.wingman.app.ai.STUCK_MESSAGE
import com.wingman.app.ai.ParseContext
import com.wingman.app.ai.TaskChanges
import com.wingman.app.ai.TaskRef
import com.wingman.app.domain.Priority
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskStatus
import com.wingman.app.domain.firstOccurrenceOnOrAfter
import com.wingman.app.domain.matches
import com.wingman.app.domain.validateDraft
import com.wingman.app.domain.withDraft
import com.wingman.app.ui.tasks.TaskForm
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** The model sees at most this many open tasks (about 12 prompt tokens each). */
const val CONTEXT_TASK_LIMIT = 40

/**
 * The prompt context for one message: "now" in the device zone and the open tasks, the [limit] most pressing
 * first (the same priority order as Home), so the prompt stays bounded however long the list gets.
 */
fun buildParseContext(tasks: List<Task>, now: ZonedDateTime, limit: Int = CONTEXT_TASK_LIMIT): ParseContext {
    val open = tasks.filter { it.status == TaskStatus.ACTIVE || it.status == TaskStatus.SNOOZED }
    val refs = Priority.sort(open, now.toInstant(), now.zone)
        .take(limit)
        .map { TaskRef(id = it.id, title = it.title, dueAt = it.dueAt, allDay = it.allDay) }
    return ParseContext(now = now, activeTasks = refs)
}

/**
 * The user's reply to a clarify question goes to the parser with the context attached: the message that raised
 * the question and the question itself. On the emulator, "the rent one" with only the question attached came
 * back as a query; with the earlier message in front ("bill paid - the rent one") it was understood.
 */
fun clarifiedInput(text: String, question: String?, previous: String? = null): String = when {
    question.isNullOrBlank() -> text
    previous.isNullOrBlank() -> "$text (you asked: $question)"
    else -> "$previous - $text (you asked: $question)"
}

/** The action's wire name, for the action log: "create_task", "snooze_task"… */
fun AiAction.wireType(): String = when (this) {
    is AiAction.CreateTask -> "create_task"
    is AiAction.CompleteTask -> "complete_task"
    is AiAction.SnoozeTask -> "snooze_task"
    is AiAction.UpdateTask -> "update_task"
    is AiAction.DeleteTask -> "delete_task"
    is AiAction.Query -> "query"
    is AiAction.Clarify -> "clarify"
}

/** The task an action changes, if any. */
fun AiAction.targetId(): Long? = when (this) {
    is AiAction.CompleteTask -> taskId
    is AiAction.SnoozeTask -> taskId
    is AiAction.UpdateTask -> taskId
    is AiAction.DeleteTask -> taskId
    else -> null
}

/** "saved:create_task#12", "cancelled:delete_task#4", "clarify". */
fun logEntry(outcome: String, action: AiAction, id: Long? = action.targetId()): String =
    "$outcome:${action.wireType()}" + (id?.let { "#$it" } ?: "")

/**
 * [this] task with the AI's [changes] applied through the M1 form rules (lead time follows kind/category unless
 * set, a moved date carries a single-day rule with it). A new repeat rule keeps the due date if it fits and
 * otherwise moves to the rule's first date on or after it (or today); a date given alongside a new rule wins.
 * Null if the result doesn't validate.
 */
fun Task.withAiChanges(changes: TaskChanges, now: Instant, zone: ZoneId): Task? {
    val today = now.atZone(zone).toLocalDate()
    var form = TaskForm.from(this, zone)
    changes.title?.let { form = form.copy(title = it) }
    changes.kind?.let { form = form.withKind(it) }
    changes.category?.let { form = form.withCategory(it) }
    changes.importance?.let { form = form.copy(importance = it) }
    changes.leadDays?.let { form = form.withLead(it * MINUTES_PER_DAY) }
    changes.notes?.let { form = form.copy(notes = it) }
    val rule = changes.recurrence?.let { Recurrence.parse(it) ?: return null }
    if (rule != null) {
        val date = form.dueDate
        val fitted = if (date != null && rule.matches(date)) date else rule.firstOccurrenceOnOrAfter(maxOf(date ?: today, today))
        form = form.copy(recurrence = rule, dueDate = fitted)
    }
    changes.due?.let { form = if (rule != null) form.copy(dueDate = it) else form.withDueDate(it) }
    changes.time?.let { time ->
        if (form.dueDate == null) form = form.copy(dueDate = today)
        form = form.withDueTime(time)
    }
    val draft = form.toDraft()
    val validation = validateDraft(draft, now, zone)
    if (!validation.isValid) return null
    return withDraft(draft, validation, now)
}

private const val MINUTES_PER_DAY = 24 * 60

/** Why the model gave no usable answer, for picking what Chat says and offers. */
enum class ChatFailure {
    /** It took too long (a per-call timeout): "Try again?" with Retry. */
    TIMEOUT,

    /** Native code never returned; nothing works until the app restarts. */
    STUCK,

    /** Stopped because the app went to the background. */
    BACKGROUND,

    /** Anything else: no model, a load failure, an answer that didn't parse. */
    OTHER,
}

/** [noOutput]: the model never answered; [errors]: what the engine and parser reported, in order. */
fun failureKind(noOutput: Boolean, errors: List<String>): ChatFailure = when {
    errors.any { it == BACKGROUNDED_MESSAGE } -> ChatFailure.BACKGROUND
    errors.any { it.contains(STUCK_MESSAGE) } -> ChatFailure.STUCK
    noOutput && errors.any { it.contains("took too long") } -> ChatFailure.TIMEOUT
    else -> ChatFailure.OTHER
}
