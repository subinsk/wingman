package com.wingman.app.ai

import com.wingman.app.domain.Category
import com.wingman.app.domain.Importance
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.firstOccurrenceOnOrAfter
import com.wingman.app.ui.chat.TitleMatch
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import javax.inject.Inject

/**
 * Debug builds only (Debug → "Use fake AI"): a keyword parser standing in for the model, so the chat flow
 * (cards, clarify, query, fallback) can be checked without the 2.6 GB model. Not smart, never shipped as AI.
 *
 * - "what's due this week?" → query; "snooze <task>" → snooze to tomorrow 9 AM; "move <task> to the 3rd" →
 *   update; "delete <task>" → delete; "paid <task>" / "<task> done" → complete (clarify if two tasks match,
 *   or none); "asdf" → fallback; anything else → create (bill/recharge → Bills, "every month", "on the 20th",
 *   "tomorrow", "at 6 pm"). "… and add …" makes two actions.
 */
class FakeAiParser @Inject constructor() : AiParser {

    override suspend fun parse(input: String, context: ParseContext): ParseOutcome {
        delay(THINKING_MS)
        // A reply to a clarify question arrives as "<earlier message> - <reply> (you asked: …)": use the reply.
        val body = input.substringBefore(" (you asked:").trim()
        val replying = body != input.trim()
        val message = if (replying) body.substringAfterLast(" - ") else body
        val parts = message.split(Regex("\\s+and\\s+(?=(add|remind|also)\\b)", RegexOption.IGNORE_CASE))
        val actions = parts.mapNotNull { one(it, context, replying) }
        if (actions.isEmpty()) return ParseOutcome.Fallback(input, "fake parser: no idea")
        return ParseOutcome.Actions(actions, notes = listOf("fake parser"))
    }

    private fun one(text: String, context: ParseContext, replying: Boolean): AiAction? {
        val t = text.lowercase(Locale.ROOT)
        if (t.count { it.isLetter() } < 3 || "asdf" in t || "qwer" in t) return null
        val today = context.now.toLocalDate()
        val matches = context.activeTasks.filter { TitleMatch.mentions(t, it.title) }
        val match = matches.singleOrNull()
        fun pick(): AiAction? = when {
            matches.size > 1 -> AiAction.Clarify("Which one do you mean: ${matches.joinToString(" or ") { it.title }}?")
            matches.isEmpty() -> AiAction.Clarify("Which task do you mean?")
            else -> null
        }
        return when {
            (t.endsWith("?") || t.startsWith("what") || t.startsWith("show")) && matches.isEmpty() ->
                AiAction.Query(queryFilter(t))
            t.has("snooze", "later", "postpone") ->
                pick() ?: AiAction.SnoozeTask(match!!.id, (dayIn(t, today) ?: today.plusDays(1)).atTime(9, 0))
            t.has("move", "shift", "reschedule", "change") ->
                pick() ?: AiAction.UpdateTask(match!!.id, TaskChanges(due = dayIn(t, today) ?: today.plusDays(7)))
            t.has("delete", "remove") -> pick() ?: AiAction.DeleteTask(match!!.id)
            replying || t.has("done", "paid", "finished", "completed", "bought", "ho gaya") ->
                pick() ?: AiAction.CompleteTask(match!!.id)
            else -> create(text, t, today)
        }
    }

    private fun create(text: String, t: String, today: LocalDate): AiAction {
        val bill = t.has("bill", "recharge", "rent", "emi", "premium", "fee")
        val expiry = t.has("expire", "expires", "expiry")
        val monthDay = Regex("\\b(\\d{1,2})(st|nd|rd|th)\\b").find(t)?.groupValues?.get(1)?.toInt()?.takeIf { it in 1..31 }
        val recurrence = when {
            t.has("every day", "daily", "roz") -> "DAILY"
            t.has("every month", "monthly", "har mahine") && monthDay != null -> "MONTHLY:$monthDay"
            else -> null
        }
        val due = recurrence?.let { Recurrence.parse(it)?.firstOccurrenceOnOrAfter(today) } ?: dayIn(t, today)
        val time = Regex("\\b(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)\\b").find(t)?.let { m ->
            val hour = m.groupValues[1].toInt() % 12 + if (m.groupValues[3] == "pm") 12 else 0
            LocalTime.of(hour.coerceIn(0, 23), m.groupValues[2].ifEmpty { "0" }.toInt().coerceIn(0, 59))
        } ?: if (t.has("tonight")) LocalTime.of(21, 0) else null
        val title = text
            .replace(Regex("(?i)^(please\\s+)?(remind me to|remind me|add|i need to)\\s+"), "")
            .replace(Regex("(?i)\\s+(on the \\d{1,2}(st|nd|rd|th)|every month|every day|daily|tomorrow|today|tonight|at \\d.*)$"), "")
            .replace(Regex("(?i)\\s+(on the \\d{1,2}(st|nd|rd|th)|every month|tomorrow|today)"), "")
            .trim()
            .replaceFirstChar { it.uppercase() }
            .ifEmpty { "New task" }
        return AiAction.CreateTask(
            title = title,
            kind = when {
                bill -> TaskKind.BILL
                expiry -> TaskKind.EXPIRY
                else -> TaskKind.TASK
            },
            category = when {
                bill -> Category.BILLS
                expiry -> Category.GROCERY
                t.has("doctor", "dentist", "medicine") -> Category.HEALTH
                else -> Category.PERSONAL
            },
            importance = if (t.has("urgent", "important")) Importance.HIGH else Importance.NORMAL,
            due = due,
            time = time,
            recurrence = recurrence,
            leadDays = Regex("(\\d+) days? before").find(t)?.groupValues?.get(1)?.toInt(),
            notes = null,
        )
    }

    private fun queryFilter(t: String): QueryFilter = when {
        t.has("today") -> QueryFilter.DUE_TODAY
        t.has("tomorrow") -> QueryFilter.DUE_TOMORROW
        t.has("next week") -> QueryFilter.DUE_NEXT_WEEK
        t.has("month") -> QueryFilter.DUE_THIS_MONTH
        t.has("overdue", "late") -> QueryFilter.OVERDUE
        t.has("everything", "all") -> QueryFilter.ALL
        else -> QueryFilter.DUE_THIS_WEEK
    }

    /** "tomorrow", "today", a weekday name (the next one), or "the 3rd" (the next 3rd). */
    private fun dayIn(t: String, today: LocalDate): LocalDate? {
        if (t.has("tomorrow", "kal")) return today.plusDays(1)
        if (t.has("today", "tonight", "aaj")) return today
        DayOfWeek.entries.firstOrNull { t.has(it.name.lowercase(Locale.ROOT)) }?.let {
            return today.with(TemporalAdjusters.next(it))
        }
        val day = Regex("\\b(\\d{1,2})(st|nd|rd|th)\\b").find(t)?.groupValues?.get(1)?.toInt() ?: return null
        if (day !in 1..31) return null
        return Recurrence.Monthly(day).firstOccurrenceOnOrAfter(today)
    }

    private fun String.has(vararg words: String) = words.any { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(this) }

    private companion object {
        const val THINKING_MS = 700L
    }
}
